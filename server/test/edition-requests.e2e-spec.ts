// The audio extractor reads FFPROBE_PATH as it loads, so this has to run ahead of every import below.
vi.hoisted(() => {
  const requireFromHere = process.getBuiltinModule('node:module').createRequire(__filename);
  process.env.FFPROBE_PATH ??= (requireFromHere('@ffprobe-installer/ffprobe') as { path: string }).path;
});

import { createHash, randomUUID } from 'crypto';
import { createServer, type Server } from 'http';
import type { AddressInfo } from 'net';
import { mkdir } from 'fs/promises';
import { dirname, join } from 'path';

import { and, eq, inArray, sql } from 'drizzle-orm';
import { Permission, type EditionOrder, type PushPayload } from '@bookorbit/types';

import * as schema from '../src/db/schema';
import { QbittorrentAdapter } from '../src/modules/book-request/download-clients/adapters/qbittorrent.adapter';
import type { DownloadClientFile, DownloadStatus } from '../src/modules/book-request/download-clients/download-client-adapter';
import { RequestConfirmationService } from '../src/modules/book-request/fulfillment/request-confirmation.service';
import { RequestWatchdogService } from '../src/modules/book-request/fulfillment/request-watchdog.service';
import { EditionOrderEngine } from '../src/modules/edition-request/edition-order-engine.service';
import { edition } from '../src/modules/edition-request/testing/edition';
import { PushService } from '../src/modules/push/push.service';
import { waitForCondition } from './e2e/app-harness';
import {
  authHeader,
  closeBookDockE2EContext,
  createBookDockE2EContext,
  createLibraryWithFolder,
  createUserAndLogin,
  grantLibraryAccess,
  type BookDockE2EContext,
  type CreatedLibrary,
  type TestUserSession,
} from './e2e/book-dock/book-dock-harness';
import { createM4bFixture } from './e2e/metadata-write/metadata-write-fixture-builder';

/**
 * An order from the first tap to the book on the shelf, against a real database, a source that
 * speaks torznab over HTTP and a real import. Only the download client is a stand-in: it takes the
 * magnet and says where the files are.
 */

const SCENARIO_TIMEOUT_MS = 90_000;

interface FeedItem {
  title: string;
  sizeBytes?: number;
  posted?: string;
  narrator?: string;
  runtimeMinutes?: number;
}

const hashOf = (item: FeedItem): string => createHash('sha1').update(item.title).update(JSON.stringify(item)).digest('hex');

function feedXml(items: FeedItem[]): string {
  const entries = items.map((item) => {
    const hash = hashOf(item);
    const attribute = (name: string, value: string | number | undefined) =>
      value === undefined ? '' : `<torznab:attr name="${name}" value="${value}" />`;
    return `<item><title>${item.title}</title><guid>https://audio.example/${hash}</guid>
      <link>magnet:?xt=urn:btih:${hash}</link><comments>https://audio.example/page/${hash}</comments>
      <pubDate>${new Date(item.posted ?? '2020-01-01').toUTCString()}</pubDate><size>${item.sizeBytes ?? 0}</size>
      ${attribute('seeders', 1)}${attribute('infohash', hash)}${attribute('narrator', item.narrator)}${attribute('runtime', item.runtimeMinutes)}</item>`;
  });
  return `<?xml version="1.0"?><rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>${entries.join('')}</channel></rss>`;
}

describe('Edition requests (e2e)', () => {
  let ctx: BookDockE2EContext;
  let library: CreatedLibrary;
  let reader: TestUserSession;
  let other: TestUserSession;
  let source: Server;
  let feed: FeedItem[] = [];
  let sourceStatus = 200;
  let searches = 0;
  const added: string[] = [];
  /** What the download client reports, by info hash. */
  const inClient = new Map<string, Partial<DownloadStatus>>();
  const pushes: Array<PushPayload & { userId: number }> = [];

  beforeAll(async () => {
    source = createServer((_request, response) => {
      searches++;
      response.writeHead(sourceStatus, { 'content-type': 'application/xml' });
      response.end(feedXml(feed));
    });
    await new Promise<void>((resolve) => source.listen(0, '127.0.0.1', resolve));

    ctx = await createBookDockE2EContext();
    library = await createLibraryWithFolder(ctx, { name: `edition-requests-${randomUUID()}` });
    const permissions = [Permission.BookRequestAccess, Permission.BookRequestAutoApprove];
    reader = await createUserAndLogin(ctx, { permissions });
    other = await createUserAndLogin(ctx, { permissions });
    await grantLibraryAccess(ctx, reader.userId, library.libraryId, 'viewer');
    await grantLibraryAccess(ctx, other.userId, library.libraryId, 'viewer');

    await forgetSources();
    const push = ctx.app.get(PushService, { strict: false });
    vi.spyOn(push, 'hasDevices').mockResolvedValue(true);
    vi.spyOn(push, 'send').mockImplementation((userId, payload) => {
      pushes.push({ ...payload, userId });
      return Promise.resolve({ sent: 1, failed: 0 });
    });

    const client = ctx.app.get(QbittorrentAdapter, { strict: false });
    vi.spyOn(client, 'add').mockImplementation(({ clientKey }) => {
      added.push(clientKey);
      inClient.set(clientKey, { state: 'downloading', progressPercent: 10 });
      return Promise.resolve({ clientKey });
    });
    vi.spyOn(client, 'status').mockImplementation((keys) =>
      Promise.resolve(
        keys
          .filter((key) => inClient.has(key))
          .map((clientKey) => ({
            clientKey,
            state: 'downloading' as const,
            progressPercent: 0,
            downloadedBytes: 0,
            totalBytes: 100,
            contentPath: null,
            ...inClient.get(clientKey),
          })),
      ),
    );

    const indexer = await call(
      'POST',
      '/admin/request-indexers',
      { accessToken: ctx.adminToken },
      {
        name: 'Audio Site',
        adapterType: 'torznab',
        baseUrl: `http://127.0.0.1:${(source.address() as AddressInfo).port}/api`,
        allowPrivateAddress: true,
        enabled: true,
      },
    );
    expect(indexer.statusCode, indexer.body).toBe(201);
    const downloads = join(ctx.fixture.rootPath, 'downloads');
    await mkdir(downloads, { recursive: true });
    const downloadClient = await call(
      'POST',
      '/admin/download-clients',
      { accessToken: ctx.adminToken },
      {
        name: 'client',
        adapterType: 'qbittorrent',
        baseUrl: 'http://127.0.0.1:1',
        allowPrivateAddress: true,
        enabled: true,
        pathMappings: [{ remotePath: downloads, localPath: downloads }],
      },
    );
    expect(downloadClient.statusCode, downloadClient.body).toBe(201);
  }, 240_000);

  afterAll(async () => {
    await forgetSources();
    await closeBookDockE2EContext(ctx);
    await new Promise((resolve) => source.close(resolve));
  });

  /** The other suites share the database, and must neither find these two nor leave theirs here. */
  async function forgetSources(): Promise<void> {
    await ctx.db.delete(schema.requestIndexers);
    await ctx.db.delete(schema.downloadClients);
  }

  function call(method: 'GET' | 'POST', url: string, session: Pick<TestUserSession, 'accessToken'>, payload?: unknown) {
    return ctx.app.inject({
      method,
      url: `/api/v1${url}`,
      headers: authHeader(session.accessToken),
      ...(payload === undefined ? {} : { payload: payload as object }),
    });
  }

  async function get(requestId: number, session = reader): Promise<EditionOrder> {
    const response = await call('GET', `/edition-requests/${requestId}`, session);
    expect(response.statusCode, response.body).toBe(200);
    return response.json();
  }

  async function reaches(requestId: number, state: EditionOrder['state'], session = reader, timeoutMs = 30_000): Promise<EditionOrder> {
    let last!: EditionOrder;
    await waitForCondition(async () => {
      last = await get(requestId, session);
      if (last.state !== state) throw new Error(`order ${requestId} is ${last.state} (${last.note}) instead of ${state}`);
    }, timeoutMs);
    return last;
  }

  async function order(title: string, overrides: Parameters<typeof edition>[0] = {}, session = reader): Promise<EditionOrder> {
    const wanted = edition({
      key: `audible:${title}`,
      providerId: title.slice(0, 60),
      title,
      authors: ['Ada Quill'],
      narrators: ['Simon Vance'],
      durationSeconds: 1000 * 60,
      publisher: 'Quill Audio',
      publishedDate: '2015-03-04',
      publishedYear: 2015,
      description: 'A story that was written to be found, ordered, fetched and shelved by a test.',
      asin: 'B000TEST01',
      ...overrides,
    });
    // An app that knows more than this server sends more than it reads.
    const response = await call('POST', '/edition-requests', session, { edition: { ...wanted, addedNextYear: true } });
    expect(response.statusCode, response.body).toBe(201);
    return response.json();
  }

  /** What `CREATE TABLE IF NOT EXISTS` made, without the migrations knowing of it. */
  it('keeps its tables beside the migrated ones', async () => {
    const tables = await ctx.db.execute(sql`select tablename from pg_tables where tablename like 'edition_order%' order by tablename`);
    expect(tables.rows.map((row) => row.tablename)).toEqual(['edition_order_releases', 'edition_orders']);
    expect(Object.keys(schema)).not.toContain('editionOrders');
  });

  it(
    'searches, offers, takes a no, offers the next one, fetches it after one yes and shelves it as the chosen edition',
    async () => {
      const title = `The Lantern Ledger ${randomUUID().slice(0, 8)}`;
      feed = [
        { title: `${title} - Ada Quill [MP3]`, narrator: 'Simon Vance', runtimeMinutes: 1003 },
        { title: `${title} - Ada Quill [M4B]`, runtimeMinutes: 995 },
        { title: `${title} - Ada Quill [MP3]`, narrator: 'Somebody Else', runtimeMinutes: 1500 },
        { title: 'Another Book - Another Writer [MP3]' },
      ];

      const created = await order(title);
      expect(['searching', 'offered']).toContain(created.state);
      const first = await reaches(created.requestId, 'offered');
      expect(first.offer).toMatchObject({
        source: 'Audio Site',
        narrators: ['Simon Vance'],
        durationSeconds: 1003 * 60,
        others: 1,
        infoUrl: `https://audio.example/page/${hashOf(feed[0]!)}`,
      });
      expect(first.offer!.match).toBe(100);
      expect(JSON.stringify(first)).not.toContain('magnet:');
      expect(added).toEqual([]);

      const offers = (await call('GET', '/edition-requests/offers', reader)).json() as { items: EditionOrder[] };
      expect(offers.items.map((item) => item.requestId)).toContain(created.requestId);
      const [request] = await ctx.db.select().from(schema.bookRequests).where(eq(schema.bookRequests.id, created.requestId));
      expect(request).toMatchObject({ status: 'approved', statusReason: 'Found one, waiting for a yes', targetLibraryId: library.libraryId });

      const refused = await call('POST', `/edition-requests/${created.requestId}/refuse`, reader, { offerId: first.offer!.id });
      expect(refused.statusCode, refused.body).toBe(200);
      const second = refused.json() as EditionOrder;
      expect(second).toMatchObject({ state: 'offered', offer: { format: 'm4b', others: 0 } });

      const gone = await call('POST', `/edition-requests/${created.requestId}/accept`, reader, { offerId: first.offer!.id });
      expect(gone.statusCode).toBe(409);
      expect(gone.json()).toMatchObject({ statusCode: 409, errorCode: 'OFFER_GONE' });

      // Two phones, several taps.
      const answers = await Promise.all(
        Array.from({ length: 5 }, () => call('POST', `/edition-requests/${created.requestId}/accept`, reader, { offerId: second.offer!.id })),
      );
      expect(answers.map((answer) => answer.statusCode)).toEqual([200, 200, 200, 200, 200]);
      await reaches(created.requestId, 'downloading');
      const hash = hashOf(feed[1]!);
      expect(added).toEqual([hash]);

      const audio = await createM4bFixture(join(ctx.fixture.rootPath, 'downloads'), `${randomUUID()}/disc.m4b`, { title: 'Track 01' });
      inClient.set(hash, { state: 'completed', progressPercent: 100, contentPath: dirname(audio) });
      const done = await reaches(created.requestId, 'available', reader, 60_000);
      expect(done.bookId).toEqual(expect.any(Number));
      expect(done.note).toBeNull();

      const [book] = await ctx.db.select().from(schema.bookMetadata).where(eq(schema.bookMetadata.bookId, done.bookId!));
      expect(book).toMatchObject({ title, publisher: 'Quill Audio', publishedYear: 2015, language: 'en', audibleId: 'B000TEST01', abridged: false });
      expect(book!.description).toContain('shelved by a test');
      const narrators = await ctx.db
        .select({ name: schema.narrators.name })
        .from(schema.bookNarrators)
        .innerJoin(schema.narrators, eq(schema.narrators.id, schema.bookNarrators.narratorId))
        .where(eq(schema.bookNarrators.bookId, done.bookId!));
      expect(narrators).toEqual([{ name: 'Simon Vance' }]);

      // The request is filed a moment before the order hears of it.
      await waitForCondition(() => {
        const told = pushes.filter((push) => push.requestId === created.requestId).map((push) => push.type);
        expect(told).toEqual(['offer', 'offer', 'answered', 'available']);
        return Promise.resolve();
      });
      const inApp = await ctx.db.select().from(schema.notifications).where(eq(schema.notifications.userId, reader.userId));
      const about = inApp.filter((entry) => (entry.meta as { requestId?: number }).requestId === created.requestId).map((entry) => entry.type);
      expect(about.sort()).toEqual(['book_request_available', 'book_request_needs_confirmation', 'book_request_needs_confirmation']);
    },
    SCENARIO_TIMEOUT_MS,
  );

  it(
    'waits when nothing fits, survives a restart, and goes on when asked to look again',
    async () => {
      const title = `The Quiet Harbour ${randomUUID().slice(0, 8)}`;
      feed = [{ title: `${title} - Ada Quill [MP3]`, narrator: 'Somebody Else', runtimeMinutes: 1500 }];
      const { requestId } = await order(title);
      const waiting = await reaches(requestId, 'waiting');
      expect(waiting).toMatchObject({ note: 'Found other recordings of this book, but none that fits.', offer: null });
      expect(Date.parse(waiting.nextSearchAt!)).toBeGreaterThan(Date.now() + 55 * 60_000);
      expect((await call('GET', '/edition-requests?open=true', reader)).json().items.map((item: EditionOrder) => item.requestId)).toContain(
        requestId,
      );
      expect((await call('GET', '/edition-requests?open=false', reader)).json().items.map((item: EditionOrder) => item.requestId)).not.toContain(
        requestId,
      );

      const engine = ctx.app.get(EditionOrderEngine, { strict: false });
      const before = searches;
      await engine.onApplicationBootstrap();
      await engine.tick();
      expect(searches).toBe(before);

      feed = [{ title: `${title} - Ada Quill [MP3]`, narrator: 'Simon Vance' }];
      expect((await call('POST', `/edition-requests/${requestId}/search`, reader)).statusCode).toBe(200);
      const { offer } = await reaches(requestId, 'offered');

      // A day without an answer brings one reminder.
      await ctx.db.execute(sql`update edition_orders set offered_at = now() - interval '25 hours' where request_id = ${requestId}`);
      await engine.tick();
      await engine.tick();
      expect(pushes.filter((push) => push.requestId === requestId && push.type === 'offer').map((push) => push.offerId)).toEqual([
        offer!.id,
        offer!.id,
      ]);

      const cancelled = await call('POST', `/edition-requests/${requestId}/cancel`, reader);
      expect(cancelled.json()).toMatchObject({ state: 'cancelled', offer: null });
      expect(pushes.at(-1)).toMatchObject({ type: 'answered', offerId: offer!.id });
    },
    SCENARIO_TIMEOUT_MS,
  );

  it(
    'comes back in ten minutes when the source is down, and goes on when it is due',
    async () => {
      const title = `The Paper Compass ${randomUUID().slice(0, 8)}`;
      feed = [{ title: `${title} - Ada Quill [MP3]` }];
      sourceStatus = 503;
      const { requestId } = await order(title);
      const waiting = await reaches(requestId, 'waiting');
      sourceStatus = 200;
      expect(waiting.note).toBe('Audio Site did not answer.');
      expect(Date.parse(waiting.nextSearchAt!)).toBeLessThan(Date.now() + 11 * 60_000);

      await ctx.db.execute(sql`update edition_orders set next_action_at = now() - interval '1 second' where request_id = ${requestId}`);
      await ctx.app.get(EditionOrderEngine, { strict: false }).tick();
      expect((await reaches(requestId, 'offered')).offer).toMatchObject({ narrators: [] });
      await call('POST', `/edition-requests/${requestId}/cancel`, reader);
    },
    SCENARIO_TIMEOUT_MS,
  );

  it(
    'settles two editions and two people the way the agreement says',
    async () => {
      const title = `The Winter Orchard ${randomUUID().slice(0, 8)}`;
      feed = [{ title: `${title} - Ada Quill [MP3]` }];
      const { requestId } = await order(title);
      await reaches(requestId, 'offered');

      const another = edition({
        key: 'audible:other',
        providerId: `other-${title.slice(-8)}`,
        title: `${title} (Unabridged)`,
        authors: ['Ada Quill'],
        narrators: ['Stephen Fry'],
      });
      const conflict = await call('POST', '/edition-requests', reader, { edition: another });
      expect(conflict.statusCode).toBe(409);
      expect(conflict.json()).toMatchObject({ errorCode: 'ALREADY_ORDERED', errorMeta: { requestId } });
      const joined = await call('POST', '/edition-requests', other, { edition: another });
      expect(joined.json()).toMatchObject({ requestId, joined: true, state: 'offered', offer: null });
      expect((await call('GET', '/edition-requests/offers', other)).json()).toEqual({ items: [] });

      const replaced = await call('POST', '/edition-requests', reader, { edition: another, replace: true });
      expect(replaced.statusCode, replaced.body).toBe(201);
      expect((await reaches(requestId, 'offered')).edition.narrators).toEqual(['Stephen Fry']);

      const stranger = await createUserAndLogin(ctx, { permissions: [Permission.BookRequestAccess] });
      expect((await call('GET', `/edition-requests/${requestId}`, stranger)).statusCode).toBe(404);
      const outsider = await createUserAndLogin(ctx, { permissions: [] });
      expect((await call('GET', '/edition-requests', outsider)).statusCode).toBe(403);

      expect((await call('POST', `/edition-requests/${requestId}/cancel`, other)).json()).toMatchObject({ state: 'cancelled' });
      expect((await get(requestId)).state).toBe('offered');
      await call('POST', `/edition-requests/${requestId}/cancel`, reader);
    },
    SCENARIO_TIMEOUT_MS,
  );

  it(
    'waits for an administrator where one has to approve, and asks the requester afterwards',
    async () => {
      const title = `The Amber Station ${randomUUID().slice(0, 8)}`;
      feed = [{ title: `${title} - Ada Quill [MP3]` }];
      const guest = await createUserAndLogin(ctx, { permissions: [Permission.BookRequestAccess] });
      const { requestId, state } = await order(title, {}, guest);
      expect(state).toBe('pending');

      const approved = await call(
        'POST',
        `/admin/book-requests/${requestId}/approve`,
        { accessToken: ctx.adminToken },
        { targetLibraryId: library.libraryId },
      );
      expect(approved.statusCode, approved.body).toBe(200);
      expect((await reaches(requestId, 'offered', guest)).offer).not.toBeNull();
      expect(pushes.filter((push) => push.requestId === requestId).map((push) => push.userId)).toEqual([guest.userId]);
      await call('POST', `/edition-requests/${requestId}/cancel`, guest);
    },
    SCENARIO_TIMEOUT_MS,
  );

  it(
    'asks the owner of a request from the website where automation would have grabbed',
    async () => {
      const admin = { accessToken: ctx.adminToken };
      const automation = async (autoGrabEnabled: boolean) => {
        const saved = await ctx.app.inject({
          method: 'PUT',
          url: '/api/v1/admin/book-request-automation',
          headers: authHeader(admin.accessToken),
          payload: { autoGrabEnabled },
        });
        expect(saved.statusCode, saved.body).toBe(200);
      };
      const title = `The Hollow Meridian ${randomUUID().slice(0, 8)}`;
      feed = [{ title: `${title} - Ada Quill [MP3]` }];
      const fetchedBefore = added.length;
      await automation(true);
      try {
        const submitted = await call('POST', '/book-requests', reader, {
          title,
          authors: ['Ada Quill'],
          mediaKind: 'audiobook',
          targetLibraryId: library.libraryId,
        });
        expect(submitted.statusCode, submitted.body).toBe(201);
        const requestId = (submitted.json() as { request: { id: number } }).request.id;
        // Automation reaches the request a moment after it was made.
        await waitForCondition(async () => {
          expect((await call('GET', `/edition-requests/${requestId}`, reader)).statusCode).toBe(200);
        });
        expect(await reaches(requestId, 'offered')).toMatchObject({ joined: false, edition: { title, narrators: [] } });
        expect(added).toHaveLength(fetchedBefore);
        await call('POST', `/edition-requests/${requestId}/cancel`, reader);
      } finally {
        await automation(false);
      }
    },
    SCENARIO_TIMEOUT_MS,
  );

  it(
    'offers the next release when a download fails, and keeps orders out of the hourly sweep',
    async () => {
      const title = `The Copper Almanac ${randomUUID().slice(0, 8)}`;
      feed = [{ title: `${title} - Ada Quill [MP3]`, narrator: 'Simon Vance' }, { title: `${title} - Ada Quill [M4B]` }];
      const { requestId } = await order(title);
      const { offer } = await reaches(requestId, 'offered');
      expect(await ctx.app.get(RequestConfirmationService, { strict: false }).requestIdsInCare()).toContain(requestId);

      await call('POST', `/edition-requests/${requestId}/accept`, reader, { offerId: offer!.id });
      await reaches(requestId, 'downloading');
      inClient.set(hashOf(feed[0]!), { state: 'failed', errorMessage: 'No space left' });
      const next = await reaches(requestId, 'offered');
      expect(next).toMatchObject({ note: 'The download failed: No space left.', offer: { format: 'm4b', others: 0 } });

      // Deleting the request takes the order and what was found for it along.
      await call('POST', `/edition-requests/${requestId}/cancel`, reader);
      await ctx.db.delete(schema.bookRequests).where(eq(schema.bookRequests.id, requestId));
      const left = await ctx.db.execute(sql`select count(*)::int as n from edition_order_releases where request_id = ${requestId}`);
      expect(left.rows[0]!.n).toBe(0);
    },
    SCENARIO_TIMEOUT_MS,
  );

  describe('a torrent that stands still', () => {
    /** What the client says has arrived of each file, by info hash. */
    const files = new Map<string, DownloadClientFile[]>();
    const leftOut: Array<[string, readonly number[]]> = [];
    const removed: Array<[string, boolean]> = [];
    const arrived = (...entries: Array<[string, boolean]>): DownloadClientFile[] =>
      entries.map(([path, complete], index) => ({ index, path, sizeBytes: 100, wanted: true, complete }));

    beforeAll(() => {
      const client = ctx.app.get(QbittorrentAdapter, { strict: false });
      vi.spyOn(client, 'files').mockImplementation((key) => Promise.resolve(files.get(key) ?? null));
      vi.spyOn(client, 'leaveOut').mockImplementation((key, indexes) => Promise.resolve(void leftOut.push([key, indexes])));
      vi.spyOn(client, 'remove').mockImplementation((key, _config, { deleteFiles }) => Promise.resolve(void removed.push([key, deleteFiles])));
    });

    /** Accepts what is offered and leaves it standing for as long as given. */
    async function stuck(requestId: number, hours: number): Promise<void> {
      const { offer } = await reaches(requestId, 'offered');
      await call('POST', `/edition-requests/${requestId}/accept`, reader, { offerId: offer!.id });
      await reaches(requestId, 'downloading');
      inClient.set(added.at(-1)!, { state: 'downloading', progressPercent: 50, downloadedBytes: 50 });
      await waitForCondition(async () => expect((await get(requestId)).progressPercent).toBe(50));
      const since = new Date(Date.now() - hours * 60 * 60 * 1000);
      await ctx.db
        .update(schema.bookRequestDownloads)
        .set({ lastProgressAt: since })
        .where(and(eq(schema.bookRequestDownloads.requestId, requestId), inArray(schema.bookRequestDownloads.status, ['queued', 'downloading'])));
    }
    const sweep = () => ctx.app.get(RequestWatchdogService, { strict: false }).sweep();
    const finished = async (name: string) =>
      dirname(await createM4bFixture(join(ctx.fixture.rootPath, 'downloads'), `${randomUUID()}/${name}`, { title: name }));

    it(
      'is shown as stalled after an hour, and finished without the extras after a day',
      async () => {
        const title = `The Paper Harbour ${randomUUID().slice(0, 8)}`;
        feed = [{ title: `${title} - Ada Quill [M4B]` }];
        const hash = hashOf(feed[0]!);
        files.set(hash, arrived(['Book/disc.m4b', true], ['Book/cover.jpg', false]));
        const { requestId } = await order(title);

        await stuck(requestId, 2);
        expect((await get(requestId)).stalledSince).toEqual(expect.any(String));
        const website = (await call('GET', `/book-requests/${requestId}`, reader)).json() as { download: { stalledSince: string | null } };
        expect(website.download.stalledSince).toEqual(expect.any(String));
        await sweep();
        expect(leftOut).toEqual([]);

        await ctx.db
          .update(schema.bookRequestDownloads)
          .set({ lastProgressAt: new Date(Date.now() - 25 * 60 * 60 * 1000) })
          .where(eq(schema.bookRequestDownloads.requestId, requestId));
        await sweep();
        expect(leftOut).toEqual([[hash, [1]]]);
        const note = 'The download stalled, but the book itself had arrived. Left out: cover.jpg.';
        expect(await get(requestId)).toMatchObject({ state: 'downloading', stalledSince: null, note });

        inClient.set(hash, { state: 'completed', progressPercent: 100, contentPath: await finished('disc.m4b') });
        expect(await reaches(requestId, 'available', reader, 60_000)).toMatchObject({ note, bookId: expect.any(Number) });
      },
      SCENARIO_TIMEOUT_MS,
    );

    it(
      'is replaced when part of the book is missing, used after all when it is finished first, and removed when it is not',
      async () => {
        const incomplete = arrived(['Book/01.mp3', true], ['Book/02.mp3', false]);
        const giveUp = async (title: string) => {
          feed = [{ title: `${title} - Ada Quill [MP3]`, narrator: 'Simon Vance' }, { title: `${title} - Ada Quill [M4B]` }];
          const [first, second] = feed.map(hashOf) as [string, string];
          files.set(first, incomplete);
          const { requestId } = await order(title);
          await stuck(requestId, 25);
          await sweep();
          const next = await reaches(requestId, 'offered');
          expect(next.note).toBe('The download failed: Nothing new arrived for 24 hours, and 1 of the 2 files of the book is incomplete.');
          expect(next.offer).toMatchObject({ format: 'm4b', others: 0 });
          return { requestId, first, second, offerId: next.offer!.id };
        };

        const back = await giveUp(`The Tin Meadow ${randomUUID().slice(0, 8)}`);
        inClient.set(back.first, { state: 'completed', progressPercent: 100, contentPath: await finished('disc.m4b') });
        files.set(back.first, arrived(['Book/disc.m4b', true]));
        await sweep();
        const late = await call('POST', `/edition-requests/${back.requestId}/accept`, reader, { offerId: back.offerId });
        expect(late.statusCode).toBe(409);
        await reaches(back.requestId, 'available', reader, 60_000);
        const states = await ctx.db.execute(sql`select guid, state from edition_order_releases where request_id = ${back.requestId} order by id`);
        expect(states.rows.map((row) => row.state)).toEqual(['accepted', 'candidate']);

        const replaced = await giveUp(`The Glass Orchard ${randomUUID().slice(0, 8)}`);
        await call('POST', `/edition-requests/${replaced.requestId}/accept`, reader, { offerId: replaced.offerId });
        await reaches(replaced.requestId, 'downloading');
        await sweep();
        expect(removed).toEqual([]);
        inClient.set(replaced.second, { state: 'completed', progressPercent: 100, contentPath: await finished('disc.m4b') });
        await reaches(replaced.requestId, 'available', reader, 60_000);
        await sweep();
        expect(removed).toEqual([[replaced.first, true]]);
        await sweep();
        expect(removed).toHaveLength(1);
      },
      2 * SCENARIO_TIMEOUT_MS,
    );
  });
});
