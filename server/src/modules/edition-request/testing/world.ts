import { BadRequestException } from '@nestjs/common';
import { Permission, WORKER_WRITABLE_BOOK_REQUEST_STATUSES } from '@bookorbit/types';
import type { BookRequestStatus, EditionOrder, PushPayload } from '@bookorbit/types';

import type { RequestUser } from '../../../common/types/request-user';
import type { BookRequestDownloadRow, BookRequestRow } from '../../../db/schema';
import { RequestConfirmationService } from '../../book-request/fulfillment/request-confirmation.service';
import type { ReleaseCandidate } from '../../book-request/indexers/indexer-adapter';
import { EditionOrderEngine } from '../edition-order-engine.service';
import { EditionOrderNotifier } from '../edition-order-notifier.service';
import { EditionRequestService } from '../edition-request.service';
import { edition } from './edition';
import { MemoryOrders } from './memory-orders';

export const REQUEST = 7;
export const VANCE = edition({
  key: 'audible:VANCE',
  providerId: 'VANCE',
  narrators: ['Simon Vance'],
  durationSeconds: 1977 * 60,
  publishedYear: 2000,
});
export const FRY = edition({
  key: 'audible:FRY',
  providerId: 'FRY',
  narrators: ['Stephen Fry'],
  durationSeconds: 2100 * 60,
  publishedYear: 2019,
});

export const reader = (id: number, permissions: Permission[] = [Permission.BookRequestAccess]): RequestUser =>
  ({ id, username: `user${id}`, name: `User ${id}`, isSuperuser: false, permissions, contentFilters: {} }) as unknown as RequestUser;
export const ALICE = reader(1);
export const BOB = reader(2);

/** `good` names the wanted narrator, `plain` states nothing, `other` is another book. */
export function release(guid: string, kind: 'good' | 'plain' | 'other' = 'good', overrides: Partial<ReleaseCandidate> = {}): ReleaseCandidate {
  return {
    indexerId: 3,
    guid,
    title: kind === 'other' ? 'Hard Times - Charles Dickens' : 'Bleak House - Charles Dickens [MP3]',
    ...(kind === 'good' ? { narrators: ['Simon Vance'] } : {}),
    magnet: `magnet:?xt=urn:btih:${guid}`,
    sizeBytes: null,
    seeders: 1,
    leechers: 0,
    ...overrides,
  };
}

type Search = (
  request: BookRequestRow,
  how: { overrides: { title: string; authors: string[] } },
) => Promise<{ releases: Array<{ indexerId: number; guid: string; indexerName: string }>; indexers: object[] }>;

interface SentPush extends PushPayload {
  userId: number;
  topic?: string;
  urgency?: string;
  ttlSeconds?: number;
}

/**
 * The engine, the service and the notifier as they are, over a request pipeline that only keeps
 * statuses. `state.found` is what the sources return, `state.grab` what happens when a release is
 * handed over, and `pass` moves the clock. Needs fake timers.
 */
export function world(options: { status?: BookRequestStatus; phones?: number[]; managers?: number[] } = {}) {
  const requests = new Map<number, BookRequestRow>();
  const downloads: Array<Partial<BookRequestDownloadRow>> = [];
  const pushes: SentPush[] = [];
  const inApp: Array<{ type: string; userId: number; message?: string }> = [];
  const subscribers = new Set<string>();
  const state = {
    found: [] as ReleaseCandidate[],
    silent: false,
    grab: vi.fn<(guid: string) => void>(),
    maxAgeDays: 60,
  };

  const listeners: Array<() => void> = [];
  const changed = (): void => listeners.forEach((listener) => listener());
  const setStatus = (id: number, status: BookRequestStatus, reason: string | null = null): void => {
    requests.set(id, { ...requests.get(id)!, status, statusReason: reason, updatedAt: new Date() });
    changed();
  };
  const newRequest = (id: number, userId: number, overrides: Partial<BookRequestRow> = {}): BookRequestRow => {
    const row = {
      id,
      userId,
      status: options.status ?? 'approved',
      mediaKind: 'audiobook',
      title: 'Bleak House',
      authors: ['Charles Dickens'],
      preferredFormats: [],
      selfServe: false,
      matchedBookId: null,
      updatedAt: new Date(),
      ...overrides,
    } as BookRequestRow;
    requests.set(id, row);
    return row;
  };
  const joined = (ids: number[]) => ids.flatMap((id) => (requests.has(id) ? [{ request: requests.get(id)! }] : []));

  const orders = new MemoryOrders((id) => requests.get(id)?.status as BookRequestStatus | undefined);
  const requestRepo = {
    findById: vi.fn((id: number) => Promise.resolve(joined([id])[0])),
    findByIds: vi.fn((ids: number[]) => Promise.resolve(joined(ids))),
    updateIf: vi.fn((id: number, from: readonly string[], patch: Partial<BookRequestRow>) => {
      const row = requests.get(id);
      if (!row || !from.includes(row.status)) return Promise.resolve(undefined);
      requests.set(id, { ...row, ...patch });
      return Promise.resolve(requests.get(id));
    }),
    findInterestedUserIds: vi.fn((id: number) =>
      Promise.resolve([
        ...(requests.has(id) ? [requests.get(id)!.userId] : []),
        ...[...subscribers].filter((entry) => entry.startsWith(`${id}:`)).map((entry) => Number(entry.split(':')[1])),
      ]),
    ),
  };
  const downloadsOf = (id: number) => downloads.filter((download) => download.requestId === id);
  const downloadRepo = {
    findTriedReleaseKeys: vi.fn((id: number) => Promise.resolve(new Set(downloadsOf(id).map((d) => `${d.indexerId}:${d.releaseGuid}`)))),
    hasStuckTorrent: vi.fn((id: number) => Promise.resolve(downloadsOf(id).some((d) => d.status === 'failed' && d.failureCode === 'stalled'))),
    findTriedHashes: vi.fn((id: number) => Promise.resolve(new Set(downloadsOf(id).flatMap((d) => (d.clientKey ? [d.clientKey] : []))))),
    findLatestForRequests: vi.fn((ids: number[]) =>
      Promise.resolve(new Map(ids.flatMap((id) => downloadsOf(id).map((download) => [id, { download }] as const)))),
    ),
  };
  const search = {
    search: vi.fn<Search>(() =>
      Promise.resolve({
        releases: state.found.map((candidate) => ({ indexerId: candidate.indexerId, guid: candidate.guid, indexerName: 'Audio Site' })),
        indexers: [{ indexerId: 3, indexerName: 'Audio Site', ok: !state.silent }],
      }),
    ),
    findWithQuery: vi.fn((_request: number, _indexer: number, guid: string) => ({
      candidate: state.found.find((candidate) => candidate.guid === guid)!,
      query: { title: 'Bleak House' },
    })),
    remember: vi.fn(),
  };
  const fulfillment = {
    setRequestStatus: vi.fn(
      (id: number, status: BookRequestStatus, reason: string | null, _failure: unknown, from = WORKER_WRITABLE_BOOK_REQUEST_STATUSES) => {
        if (!from.includes(requests.get(id)?.status as BookRequestStatus)) return Promise.resolve(false);
        setStatus(id, status, reason ?? null);
        return Promise.resolve(true);
      },
    ),
    grab: vi.fn((id: number, dto: { indexerId: number; releaseGuid: string }) => {
      const before = requests.get(id)!.status as BookRequestStatus;
      if (!['approved', 'searching', 'failed'].includes(before)) {
        return Promise.reject(new BadRequestException(`A request that is ${before} cannot be sent to a download client`));
      }
      setStatus(id, 'grabbed');
      try {
        state.grab(dto.releaseGuid);
      } catch (error) {
        setStatus(id, before);
        return Promise.reject(error as Error);
      }
      downloads.push({ id: downloads.length + 1, requestId: id, ...dto, status: 'queued', progressPercent: 0 });
      return Promise.resolve();
    }),
  };
  const gateway = { onChanged: (listener: () => void) => listeners.push(listener), emitChanged: vi.fn(changed) };
  const push = {
    send: vi.fn((userId: number, payload: PushPayload, how: object) => {
      pushes.push({ userId, ...payload, ...how });
      return Promise.resolve({ sent: 1, failed: 0 });
    }),
    hasDevices: vi.fn((userId: number) => Promise.resolve((options.phones ?? [1, 2]).includes(userId))),
  };
  const notifications = {
    notify: vi.fn((payload: { type: string; message?: string; scope: { userId: number } }) => {
      inApp.push({ type: payload.type, userId: payload.scope.userId, message: payload.message });
      return Promise.resolve();
    }),
  };
  const auth = {
    findActingUser: vi.fn((id: number) => Promise.resolve(reader(id, options.managers?.includes(id) ? [Permission.ManageBookRequests] : []))),
  };
  const confirmation = new RequestConfirmationService();
  const notifier = new EditionOrderNotifier(notifications as never, push as never, auth as never);

  const engine = new EditionOrderEngine(
    orders as never,
    requestRepo as never,
    downloadRepo as never,
    search as never,
    fulfillment as never,
    { get: vi.fn(() => Promise.resolve({ autoSearchMaxAgeDays: state.maxAgeDays })) } as never,
    { wait: vi.fn().mockResolvedValue(undefined) } as never,
    confirmation,
    gateway as never,
    notifier,
  );
  engine.onModuleInit();

  const bookRequests = {
    submit: vi.fn((dto: { targetLibraryId?: number }, user: RequestUser) => {
      const live = [...requests.values()].find((row) => !['cancelled', 'rejected', 'available', 'failed'].includes(row.status));
      if (!live) return Promise.resolve({ request: newRequest(REQUEST + requests.size, user.id, dto as Partial<BookRequestRow>), subscribed: false });
      if (live.userId !== user.id) subscribers.add(`${live.id}:${user.id}`);
      return Promise.resolve({ request: live, subscribed: true });
    }),
    getDefaultDestinations: vi.fn(() => Promise.resolve({ audiobook: { libraryId: 4 as number | null }, ebook: { libraryId: null } })),
    canDrive: vi.fn((row: BookRequestRow, user: RequestUser) => row.userId === user.id),
    cancel: vi.fn((id: number) => {
      setStatus(id, 'cancelled');
      return Promise.resolve();
    }),
    unsubscribe: vi.fn((id: number, user: RequestUser) => Promise.resolve(void subscribers.delete(`${id}:${user.id}`))),
  };
  const libraries = { findAll: vi.fn().mockResolvedValue([]) };
  const service = new EditionRequestService(
    orders as never,
    engine,
    bookRequests as never,
    requestRepo as never,
    downloadRepo as never,
    gateway as never,
    libraries as never,
    notifier,
  );

  /** Lets everything that was started finish, including the look after a burst of changes. */
  const settle = async (): Promise<void> => {
    for (let round = 0; round < 4; round++) await vi.advanceTimersByTimeAsync(200);
  };
  /** Moves the clock and lets the minute's work run, as the schedule would. */
  const pass = async (ms: number): Promise<void> => {
    vi.setSystemTime(Date.now() + ms);
    await engine.tick();
    await settle();
  };
  /** An order as a phone sees it. */
  const get = (user = ALICE, id = REQUEST): Promise<EditionOrder> => service.getOne(id, user);
  const order = async (wanted = VANCE, user = ALICE): Promise<EditionOrder> => {
    await service.create({ edition: { ...wanted } }, user);
    await settle();
    return get(user);
  };
  const yes = async (offerId: string): Promise<void> => {
    await service.accept(REQUEST, { offerId }, ALICE);
    await settle();
  };
  /** A download that ends badly, the way the pipeline reports it. */
  const fail = async (reason: string): Promise<void> => {
    const download = downloads.at(-1)!;
    download.status = 'failed';
    setStatus(REQUEST, 'failed', reason);
    await confirmation.downloadFailed(download as BookRequestDownloadRow);
    await settle();
  };

  return {
    state,
    orders,
    requests,
    downloads,
    pushes,
    inApp,
    search,
    fulfillment,
    confirmation,
    engine,
    service,
    bookRequests,
    libraries,
    setStatus,
    newRequest,
    settle,
    pass,
    get,
    order,
    yes,
    fail,
    told: (type: string) => pushes.filter((sent) => sent.type === type),
    notedInApp: (type: string) => inApp.filter((entry) => entry.type === type),
  };
}
