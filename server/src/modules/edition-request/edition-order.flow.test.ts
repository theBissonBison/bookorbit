import { ArgumentsHost, BadRequestException, ConflictException, NotFoundException, ServiceUnavailableException } from '@nestjs/common';
import { NotificationType, Permission } from '@bookorbit/types';

import { GlobalExceptionFilter } from '../../common/filters/http-exception.filter';
import type { BookRequestDownloadRow } from '../../db/schema';
import type { ReleaseCandidate } from '../book-request/indexers/indexer-adapter';
import type { ReleaseUnit } from '../scanner/lib/release-plan';
import { chooseWantedUnit } from './edition-order-engine.service';
import { edition } from './testing/edition';
import { ALICE, BOB, FRY, reader, release, REQUEST, VANCE, world } from './testing/world';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

beforeEach(() => {
  vi.useFakeTimers({ now: new Date('2026-06-01T12:00:00Z') });
});

afterEach(() => {
  vi.useRealTimers();
});

describe('an order from the search to the shelf', () => {
  it('offers the best release and downloads nothing before the yes', async () => {
    const w = world();
    w.state.found = [release('b', 'plain'), release('a'), release('c', 'other')];

    const offered = await w.order();

    expect(offered).toMatchObject({ requestId: REQUEST, joined: false, state: 'offered', edition: { key: 'audible:VANCE', requestId: REQUEST } });
    expect(offered.offer).toMatchObject({ source: 'Audio Site', narrators: ['Simon Vance'], others: 1 });
    expect(w.fulfillment.grab).not.toHaveBeenCalled();
    // Between the two the request is one the official release knows, with a reason anybody can read.
    expect(w.requests.get(REQUEST)).toMatchObject({ status: 'approved', statusReason: 'Found one, waiting for a yes' });

    const [question] = w.told('offer');
    expect(question).toMatchObject({ userId: 1, requestId: REQUEST, offerId: offered.offer!.id, urgency: 'high', ttlSeconds: 3 * 24 * 3600 });
    expect(question!.compare).toContainEqual(expect.objectContaining({ field: 'narrator', verdict: 'same' }));
    expect(w.inApp).toEqual([expect.objectContaining({ type: NotificationType.BookRequestNeedsConfirmation, userId: 1 })]);
    expect(JSON.stringify([offered, question])).not.toContain('magnet:');
  });

  it('fetches after the yes and follows the download to the shelf', async () => {
    const w = world();
    w.state.found = [release('a')];
    const { offer } = await w.order();

    expect(await w.service.accept(REQUEST, { offerId: offer!.id }, ALICE)).toMatchObject({ state: 'fetching', offer: null });
    await w.settle();

    // What the source said at the time, put back where a grab looks for it.
    expect(w.search.remember).toHaveBeenCalledWith(REQUEST, {
      candidate: expect.objectContaining({ guid: 'a', magnet: 'magnet:?xt=urn:btih:a' }),
      query: { title: 'Bleak House' },
    });
    expect(w.fulfillment.grab).toHaveBeenCalledWith(REQUEST, { indexerId: 3, releaseGuid: 'a' }, null);

    w.downloads[0]!.progressPercent = 42;
    w.setStatus(REQUEST, 'downloading');
    await w.settle();
    expect(await w.get()).toMatchObject({ state: 'downloading', progressPercent: 42 });

    w.requests.get(REQUEST)!.matchedBookId = 55;
    w.setStatus(REQUEST, 'available');
    await w.settle();
    expect(await w.get()).toMatchObject({ state: 'available', bookId: 55 });
    expect(w.told('available')).toHaveLength(1);
    // The pipeline has announced the book in the app already.
    expect(w.notedInApp(NotificationType.BookRequestAvailable)).toEqual([]);
  });

  it('starts one download however often and from wherever the yes comes', async () => {
    const w = world();
    w.state.found = [release('a'), release('b')];
    const { offer } = await w.order();
    const yes = () => w.service.accept(REQUEST, { offerId: offer!.id }, ALICE);

    const answers = await Promise.all([yes(), yes(), yes()]);
    await w.settle();
    await yes();
    await w.pass(MINUTE);

    expect(answers.map((answer) => answer.state)).toEqual(['fetching', 'fetching', 'fetching']);
    expect(w.fulfillment.grab).toHaveBeenCalledTimes(1);
    await expect(w.service.refuse(REQUEST, { offerId: offer!.id }, ALICE)).rejects.toBeInstanceOf(ConflictException);
  });

  it('shows the next one after a no, and never the same one again', async () => {
    const w = world();
    w.state.found = [release('a'), release('b'), release('c')];
    const first = await w.order();

    const second = await w.service.refuse(REQUEST, { offerId: first.offer!.id }, ALICE);
    await w.settle();
    expect(second).toMatchObject({ state: 'offered', offer: { others: 1 } });
    expect(second.offer!.id).not.toBe(first.offer!.id);
    // A no that comes twice is one no.
    expect((await w.service.refuse(REQUEST, { offerId: first.offer!.id }, ALICE)).offer!.id).toBe(second.offer!.id);
    await expect(w.service.accept(REQUEST, { offerId: first.offer!.id }, ALICE)).rejects.toBeInstanceOf(ConflictException);

    const third = await w.service.refuse(REQUEST, { offerId: second.offer!.id }, ALICE);
    const none = await w.service.refuse(REQUEST, { offerId: third.offer!.id }, ALICE);
    expect(none).toMatchObject({ state: 'waiting', offer: null, note: 'You turned down everything that was found.' });

    await w.pass(HOUR + MINUTE);
    expect(w.search.search).toHaveBeenCalledTimes(2);
    expect(await w.get()).toMatchObject({ state: 'waiting', note: 'Everything that fits was turned down or failed already.' });

    w.state.found.push(release('d'));
    await w.service.searchNow(REQUEST, ALICE);
    await w.settle();
    expect((await w.get()).offer!.others).toBe(0);
  });

  it('does not offer one torrent twice because it is listed twice', async () => {
    const w = world();
    w.state.found = [release('a', 'good', { infoHash: 'ABC' }), release('a2', 'good', { infoHash: 'abc' })];

    const { offer } = await w.order();
    expect(offer!.others).toBe(0);
    expect((await w.service.refuse(REQUEST, { offerId: offer!.id }, ALICE)).state).toBe('waiting');
    await w.pass(HOUR + MINUTE);
    expect((await w.get()).state).toBe('waiting');
  });
});

describe('the other phones', () => {
  it('hear that a question was answered, on the topic of the question', async () => {
    const w = world();
    w.state.found = [release('a')];
    const { offer } = await w.order();
    await w.yes(offer!.id);

    const [answered] = w.told('answered');
    expect(answered).toMatchObject({
      requestId: REQUEST,
      offerId: offer!.id,
      title: '',
      text: '',
      kind: 'audiobook',
      compare: null,
      match: null,
      urgency: 'normal',
      ttlSeconds: 86_400,
    });
    expect(answered!.topic).toBe(w.told('offer')[0]!.topic);
  });

  it('get only the next question when a no brings one', async () => {
    const w = world();
    w.state.found = [release('a'), release('b')];
    const { offer } = await w.order();
    const next = await w.service.refuse(REQUEST, { offerId: offer!.id }, ALICE);
    await w.settle();

    expect(w.told('answered')).toEqual([]);
    expect(w.told('offer').map((push) => push.offerId)).toEqual([offer!.id, next.offer!.id]);

    await w.service.refuse(REQUEST, { offerId: next.offer!.id }, ALICE);
    expect(w.told('answered').map((push) => push.offerId)).toEqual([next.offer!.id]);
  });

  it('hear it too when the order is cancelled, here or on the website, and not when nothing was asked', async () => {
    const asked = world();
    asked.state.found = [release('a')];
    const { offer } = await asked.order();
    asked.setStatus(REQUEST, 'cancelled');
    await asked.settle();
    expect(asked.told('answered').map((push) => push.offerId)).toEqual([offer!.id]);

    const waiting = world();
    await waiting.order();
    expect((await waiting.service.cancel(REQUEST, ALICE)).state).toBe('cancelled');
    expect(waiting.told('answered')).toEqual([]);
  });
});

describe('searching', () => {
  it('waits longer each time and says once that nothing was found', async () => {
    const w = world();
    const waiting = await w.order();

    expect(waiting).toMatchObject({ state: 'waiting', offer: null, note: 'Nothing that fits yet.' });
    expect(Date.parse(waiting.nextSearchAt!) - Date.now()).toBeGreaterThan(59 * MINUTE);
    expect(w.told('waiting')).toEqual([expect.objectContaining({ text: 'Nothing that fits yet. I keep looking.' })]);

    await w.pass(30 * MINUTE);
    expect(w.search.search).toHaveBeenCalledTimes(1);
    await w.pass(31 * MINUTE);
    expect(w.search.search).toHaveBeenCalledTimes(2);
    await w.pass(2 * HOUR);
    expect(w.search.search).toHaveBeenCalledTimes(2);
    await w.pass(HOUR + MINUTE);
    expect(w.search.search).toHaveBeenCalledTimes(3);
    expect(w.told('waiting')).toHaveLength(1);
  });

  it('comes back soon when a source did not answer, and does not call that a result', async () => {
    const w = world();
    w.state.silent = true;
    const waiting = await w.order();

    expect(waiting).toMatchObject({ state: 'waiting', note: 'Audio Site did not answer.' });
    expect(Date.parse(waiting.nextSearchAt!) - Date.now()).toBeLessThanOrEqual(10 * MINUTE);
    expect(w.told('waiting')).toEqual([]);

    w.state.silent = false;
    w.state.found = [release('a')];
    await w.pass(10 * MINUTE);
    expect(await w.get()).toMatchObject({ state: 'offered' });
  });

  it('tells other recordings of the book from nothing at all', async () => {
    const w = world();
    w.state.found = [release('x', 'good', { narrators: ['Hugh Dickson'] })];

    expect((await w.order()).note).toBe('Found other recordings of this book, but none that fits.');
  });

  it('looks for the title without its subtitle when the full one finds nothing', async () => {
    const w = world();
    await w.order(edition({ title: 'Sapiens: A Brief History of Humankind (Unabridged)', authors: ['Yuval Noah Harari'] }));

    expect(w.search.search.mock.calls.map(([, how]) => how.overrides)).toEqual([
      { title: 'Sapiens: A Brief History of Humankind', authors: ['Yuval Noah Harari'] },
      { title: 'Sapiens', authors: ['Yuval Noah Harari'], isbn: null },
    ]);
  });

  it('does not search while somebody thinks, and reminds them once', async () => {
    const w = world();
    w.state.found = [release('a')];
    const { offer } = await w.order();

    await w.pass(23 * HOUR);
    expect(w.told('offer')).toHaveLength(1);
    await w.pass(2 * HOUR);
    await w.pass(3 * DAY);

    expect(w.told('offer')).toHaveLength(2);
    expect(w.told('offer')[1]).toMatchObject({ offerId: offer!.id, title: 'Still waiting for your answer: Bleak House' });
    expect(w.search.search).toHaveBeenCalledTimes(1);
    expect((await w.service.accept(REQUEST, { offerId: offer!.id }, ALICE)).state).toBe('fetching');
  });

  it('gives up after the time the operator allows, says so, and can be started again', async () => {
    const w = world();
    w.state.maxAgeDays = 2;
    await w.order();
    await w.pass(3 * DAY);

    expect(await w.get()).toMatchObject({ state: 'failed', note: 'Nothing that fits turned up in 2 days, so I stopped looking.' });
    expect(w.requests.get(REQUEST)!.status).toBe('failed');
    expect(w.told('failed')).toHaveLength(1);

    w.state.found = [release('a')];
    await w.service.searchNow(REQUEST, ALICE);
    await w.settle();
    expect(await w.get()).toMatchObject({ state: 'offered' });
  });

  it('goes on after a restart in the middle of a search', async () => {
    const w = world();
    w.search.search.mockImplementationOnce(() => new Promise(() => undefined));
    await w.order();
    expect(await w.get()).toMatchObject({ state: 'searching' });

    // Another process over the same database.
    const again = world();
    for (const [id, order] of w.orders.orders) again.orders.orders.set(id, { ...order });
    again.newRequest(REQUEST, ALICE.id);
    again.state.found = [release('a')];
    await again.engine.onApplicationBootstrap();
    await again.pass(0);

    expect(await again.get()).toMatchObject({ state: 'offered' });
  });

  it('gets over a release it can not read', async () => {
    const w = world();
    w.state.found = [release('broken', 'good', { title: undefined as unknown as string }), release('a')];

    expect(await w.order()).toMatchObject({ state: 'offered', offer: { others: 0 } });
  });

  it('searches for one order at a time', async () => {
    const w = world();
    let running = 0;
    let most = 0;
    w.search.search.mockImplementation(async () => {
      most = Math.max(most, ++running);
      await new Promise((resolve) => setTimeout(resolve, 50));
      running--;
      return { releases: [], indexers: [] };
    });
    for (const id of [20, 21, 22]) {
      w.newRequest(id, ALICE.id);
      await w.orders.create({ requestId: id, userId: ALICE.id, edition: VANCE, phase: 'search', nextActionAt: new Date() });
    }
    await w.pass(0);
    await w.settle();

    expect(w.search.search).toHaveBeenCalledTimes(3);
    expect(most).toBe(1);
  });
});

describe('when fetching goes wrong', () => {
  const answer = (status: 400 | 503, errorCode: string, message: string) =>
    status === 503
      ? new ServiceUnavailableException({ message, errorCode, statusCode: status })
      : new BadRequestException({ message, errorCode, statusCode: status });
  const busy = () => answer(503, 'GRAB_SOURCE_UNAVAILABLE', 'Audio Site answered 504 for that download link');
  const dead = () => answer(400, 'GRAB_SOURCE_REFUSED', 'The indexer answered 404 for that download link');
  const noClient = () => answer(503, 'GRAB_CLIENT_UNAVAILABLE', 'The download client is not reachable');

  async function accepted(found: ReleaseCandidate[], error: () => Error) {
    const w = world();
    w.state.found = found;
    w.state.grab.mockImplementation(() => {
      throw error();
    });
    await w.yes((await w.order()).offer!.id);
    return w;
  }

  it('tries a busy source again after 1, 5 and 15 minutes, with the same release', async () => {
    const w = await accepted([release('a'), release('b')], busy);
    expect(await w.get()).toMatchObject({
      state: 'fetching',
      note: 'Audio Site answered 504 for that download link. I try it again in a few minutes.',
    });

    await w.pass(MINUTE);
    expect(w.fulfillment.grab).toHaveBeenCalledTimes(2);
    await w.pass(4 * MINUTE);
    expect(w.fulfillment.grab).toHaveBeenCalledTimes(2);
    w.state.grab.mockReset();
    await w.pass(MINUTE);

    expect(w.fulfillment.grab.mock.calls.map(([, dto]) => dto.releaseGuid)).toEqual(['a', 'a', 'a']);
    expect(await w.get()).toMatchObject({ state: 'downloading', note: null });
  });

  it('goes on with the next one after the last try, and says why', async () => {
    const w = await accepted([release('a'), release('b')], busy);
    const first = w.told('offer')[0]!.offerId;
    for (const wait of [1, 5, 15]) await w.pass(wait * MINUTE + 1000);

    expect(w.fulfillment.grab).toHaveBeenCalledTimes(4);
    const next = await w.get();
    expect(next).toMatchObject({ state: 'offered', note: 'Audio Site answered 504 for that download link.' });
    expect(next.offer!.id).not.toBe(first);
    expect(w.told('offer').at(-1)!.text).toMatch(/^Audio Site answered 504 for that download link\. Here is another one: Read by/);
  });

  it('retries a timeout nobody has classified', async () => {
    const w = await accepted([release('a')], () => Object.assign(new Error('The operation was aborted due to timeout'), { name: 'TimeoutError' }));
    expect(await w.get()).toMatchObject({ state: 'fetching' });
  });

  it('does not try a dead link again, and searches when nothing is left', async () => {
    const w = await accepted([release('a')], dead);

    expect(w.fulfillment.grab).toHaveBeenCalledTimes(1);
    expect(w.search.search).toHaveBeenCalledTimes(2);
    expect(await w.get()).toMatchObject({ state: 'waiting' });
    expect(w.told('failed')[0]!.text).toBe('The indexer answered 404 for that download link. I keep looking.');
    expect(w.notedInApp(NotificationType.BookRequestFailed)).toHaveLength(1);
  });

  it('keeps the yes while the download client is away', async () => {
    const w = await accepted([release('a'), release('b')], noClient);
    for (const wait of [1, 5, 15, 60, 120]) await w.pass(wait * MINUTE + 1000);

    expect(w.fulfillment.grab).toHaveBeenCalledTimes(6);
    expect(w.fulfillment.grab.mock.calls.every(([, dto]) => dto.releaseGuid === 'a')).toBe(true);
    expect(await w.get()).toMatchObject({ state: 'fetching' });
    expect(w.told('failed')).toHaveLength(1);

    w.state.grab.mockReset();
    await w.pass(5 * HOUR);
    expect(await w.get()).toMatchObject({ state: 'downloading' });
  });

  it('offers the next one when a download fails, without repeating what the managers were told', async () => {
    const w = world({ managers: [ALICE.id] });
    w.state.found = [release('a'), release('b')];
    await w.yes((await w.order()).offer!.id);
    w.setStatus(REQUEST, 'downloading');
    await w.fail('The download made no progress for 12 hours');

    const next = await w.get();
    expect(next).toMatchObject({ state: 'offered', note: 'The download failed: The download made no progress for 12 hours.' });
    expect(w.requests.get(REQUEST)!.status).toBe('approved');
    expect(w.told('offer')).toHaveLength(2);

    await w.yes(next.offer!.id);
    await w.fail('The tracker rejected this download');
    expect(await w.get()).toMatchObject({ state: 'waiting' });
    expect(w.told('failed')).toHaveLength(1);
    // This person manages requests, so the pipeline has told them in the app already.
    expect(w.notedInApp(NotificationType.BookRequestFailed)).toEqual([]);
  });

  it('hands over again when the server stopped before the client had it', async () => {
    const w = world();
    w.state.found = [release('a')];
    const { offer } = await w.order();
    await w.orders.accept(REQUEST, Number(offer!.id), { nextActionAt: new Date(Date.now() + 10 * MINUTE) });
    w.setStatus(REQUEST, 'grabbed');

    await w.engine.onApplicationBootstrap();
    await w.pass(0);
    await w.pass(0);

    expect(w.fulfillment.grab).toHaveBeenCalledTimes(1);
    expect(await w.get()).toMatchObject({ state: 'downloading' });
  });
});

describe('what others do to a request', () => {
  it('waits for an approval and starts with it', async () => {
    const w = world({ status: 'pending' });
    w.state.found = [release('a')];
    expect(await w.order()).toMatchObject({ state: 'pending' });
    expect(w.search.search).not.toHaveBeenCalled();

    w.requests.get(REQUEST)!.status = 'approved';
    expect(await w.confirmation.pickUp(w.requests.get(REQUEST)!)).toBe(true);
    await w.settle();
    expect(await w.get()).toMatchObject({ state: 'offered' });
  });

  it('ends with a refusal and passes the reason on', async () => {
    const w = world({ status: 'pending' });
    await w.order();
    w.requests.get(REQUEST)!.decisionNote = 'We have it on paper';
    w.setStatus(REQUEST, 'rejected');
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'cancelled', note: 'An administrator turned it down: We have it on paper' });
    expect(w.told('failed')).toHaveLength(1);
  });

  it('follows a release an administrator picked by hand, and takes the question back', async () => {
    const w = world();
    w.state.found = [release('a'), release('b')];
    const { offer } = await w.order();
    w.downloads.push({ id: 50, requestId: REQUEST, indexerId: 3, releaseGuid: 'b', status: 'downloading' });
    w.setStatus(REQUEST, 'downloading');
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'downloading', offer: null });
    expect(w.told('answered')).toHaveLength(1);
    await expect(w.service.accept(REQUEST, { offerId: offer!.id }, ALICE)).rejects.toBeInstanceOf(ConflictException);

    // Their release failed. The one that was on offer still stands, and theirs is not offered.
    await w.fail('No seeders');
    expect((await w.get()).offer).toMatchObject({ others: 0 });
    expect(w.orders.releases.find((row) => row.guid === 'b')!.state).toBe('failed');
  });

  it('takes a stopped download for a no to that release', async () => {
    const w = world();
    w.state.found = [release('a'), release('b')];
    await w.yes((await w.order()).offer!.id);
    w.setStatus(REQUEST, 'approved');
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'offered', note: 'The download was stopped.' });
    expect(w.orders.releases.find((row) => row.guid === 'a')!.state).toBe('refused');
  });

  it('does not offer what a search finds after the order was cancelled', async () => {
    const w = world();
    let finish!: () => void;
    w.state.found = [release('a')];
    const result = { releases: [{ indexerId: 3, guid: 'a', indexerName: 'Audio Site' }], indexers: [] };
    w.search.search.mockImplementationOnce(() => new Promise((resolve) => (finish = () => resolve(result))));
    await w.order();
    await w.service.cancel(REQUEST, ALICE);
    finish();
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'cancelled', offer: null });
    expect(w.requests.get(REQUEST)!.status).toBe('cancelled');
    expect(w.told('offer')).toEqual([]);
  });

  it('tells the person that an import needs a look', async () => {
    const w = world();
    w.state.found = [release('a')];
    await w.yes((await w.order()).offer!.id);
    w.setStatus(REQUEST, 'needs_review', 'Held for review: this release contains 3 separate books, so one has to be chosen');
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'needs_review', note: 'This release contains 3 separate books, so one has to be chosen.' });
    expect(w.told('needs_review')).toHaveLength(1);
    expect(w.notedInApp(NotificationType.BookRequestNeedsReview)).toHaveLength(1);

    // Discarded by whoever looked: that release was not it.
    w.setStatus(REQUEST, 'failed', 'The imported file was discarded during review');
    await w.settle();
    expect(w.orders.releases[0]!.state).toBe('failed');
  });
});

describe('two editions and two people', () => {
  it('takes the same order twice for one, and asks before it changes the edition', async () => {
    const w = world();
    w.state.found = [release('a')];
    await w.order();
    expect(await w.order()).toMatchObject({ requestId: REQUEST, state: 'offered' });
    await expect(w.service.create({ edition: { ...FRY } }, ALICE)).rejects.toBeInstanceOf(ConflictException);

    w.state.found = [release('f', 'good', { narrators: ['Stephen Fry'] })];
    await w.service.create({ edition: { ...FRY }, replace: true }, ALICE);
    await w.settle();
    expect(await w.get()).toMatchObject({ state: 'offered', edition: { key: 'audible:FRY' }, offer: { narrators: ['Stephen Fry'] } });
    expect(w.requests.get(REQUEST)).toMatchObject({ providerId: 'FRY' });
  });

  it('does not change an order that is being downloaded', async () => {
    const w = world();
    w.state.found = [release('a')];
    await w.yes((await w.order()).offer!.id);

    await expect(w.service.create({ edition: { ...FRY }, replace: true }, ALICE)).rejects.toBeInstanceOf(ConflictException);
    expect(await w.get()).toMatchObject({ state: 'downloading', edition: { key: 'audible:VANCE' } });
  });

  it('drops what was found for the old edition when the order changed during the search', async () => {
    const w = world();
    let finish!: () => void;
    w.state.found = [release('a'), release('f', 'good', { narrators: ['Stephen Fry'] })];
    const everything = { releases: w.state.found.map(({ guid }) => ({ indexerId: 3, guid, indexerName: 'Audio Site' })), indexers: [] };
    w.search.search.mockImplementationOnce(() => new Promise((resolve) => (finish = () => resolve(everything))));
    await w.order();
    await w.service.create({ edition: { ...FRY }, replace: true }, ALICE);
    finish();
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'offered', offer: { narrators: ['Stephen Fry'] } });
    expect(w.told('offer')).toHaveLength(1);
  });

  it('lets a second person join, who sees the order and is not asked', async () => {
    const w = world();
    w.state.found = [release('a')];
    const { offer } = await w.order();
    const joined = await w.service.create({ edition: { ...FRY } }, BOB);

    expect(joined).toMatchObject({ joined: true, state: 'offered', offer: null, edition: { key: 'audible:VANCE', requestId: null } });
    expect(w.told('offer').every((push) => push.userId === ALICE.id)).toBe(true);
    await expect(w.service.accept(REQUEST, { offerId: offer!.id }, BOB)).rejects.toBeInstanceOf(NotFoundException);
    await expect(w.service.refuse(REQUEST, { offerId: offer!.id }, BOB)).rejects.toBeInstanceOf(NotFoundException);
    await expect(w.service.searchNow(REQUEST, BOB)).rejects.toBeInstanceOf(NotFoundException);

    // Leaving it does not touch the order of the first.
    expect(await w.service.cancel(REQUEST, BOB)).toMatchObject({ state: 'cancelled' });
    expect(await w.get()).toMatchObject({ state: 'offered' });
    await expect(w.get(BOB)).rejects.toBeInstanceOf(NotFoundException);
  });

  it('lets a manager who only joined leave, instead of cancelling for everybody', async () => {
    const w = world();
    w.state.found = [release('a')];
    await w.order();
    const manager = reader(3, [Permission.BookRequestAccess, Permission.ManageBookRequests]);
    await w.service.create({ edition: { ...VANCE } }, manager);

    expect(await w.service.cancel(REQUEST, manager)).toMatchObject({ state: 'cancelled' });
    expect(w.bookRequests.cancel).not.toHaveBeenCalled();
    expect(await w.get()).toMatchObject({ state: 'offered' });
  });

  it('shows nobody an order they have nothing to do with', async () => {
    const w = world();
    await w.order();
    await expect(w.get(BOB)).rejects.toBeInstanceOf(NotFoundException);
    expect(await w.service.listOffers(BOB)).toEqual({ items: [] });
  });

  it('asks whoever picked an edition for a request that somebody else made without one', async () => {
    const w = world();
    w.state.found = [release('a')];
    w.newRequest(REQUEST, ALICE.id);

    expect(await w.order(VANCE, BOB)).toMatchObject({ joined: false, state: 'offered', offer: { narrators: ['Simon Vance'] } });
    expect(w.told('offer').map((push) => push.userId)).toEqual([BOB.id]);
    // The request itself stays as its owner made it, also when the edition changes and when they leave.
    await w.service.create({ edition: { ...FRY }, replace: true }, BOB);
    await w.settle();
    expect(w.requests.get(REQUEST)!.providerId).toBeUndefined();
    await w.service.cancel(REQUEST, BOB);
    expect(w.requests.get(REQUEST)!.status).toBe('approved');
    expect(await w.confirmation.requestIdsInCare()).toEqual([]);
  });

  it('follows a download that somebody else started, for whoever ordered during it', async () => {
    const w = world();
    w.newRequest(REQUEST, ALICE.id, { status: 'downloading' });
    expect(await w.order(VANCE, BOB)).toMatchObject({ state: 'downloading' });
    await expect(w.service.create({ edition: { ...VANCE } }, ALICE)).resolves.toMatchObject({ joined: true });

    w.setStatus(REQUEST, 'available');
    await w.settle();
    expect(
      w
        .told('available')
        .map((push) => push.userId)
        .sort(),
    ).toEqual([ALICE.id, BOB.id]);
  });
});

describe('what a client gets to read about a refusal', () => {
  /** Through the filter every answer of the server passes, which drops whatever it does not know. */
  async function sent(run: Promise<unknown>): Promise<Record<string, unknown>> {
    const error: unknown = await run.then(
      () => undefined,
      (reason: unknown) => reason,
    );
    const send = vi.fn();
    const reply = { sent: false, status: () => ({ send }) };
    const http = { getResponse: () => reply, getRequest: () => ({ url: '/api/v1/edition-requests', id: 'req-1', raw: {} }) };
    new GlobalExceptionFilter().catch(error, { switchToHttp: () => http } as unknown as ArgumentsHost);
    return send.mock.calls[0]![0] as Record<string, unknown>;
  }

  it('names the order that is in the way', async () => {
    const w = world();
    await w.order();

    expect(await sent(w.service.create({ edition: { ...FRY } }, ALICE))).toMatchObject({
      statusCode: 409,
      errorCode: 'ALREADY_ORDERED',
      errorMeta: { requestId: REQUEST },
      message: 'You have ordered another edition of this book already: Audible: read by Simon Vance, unabridged, 32 h 57 min, 2000',
    });
  });

  it('says that an offer is gone', async () => {
    const w = world();
    await w.order();

    expect(await sent(w.service.accept(REQUEST, { offerId: '999' }, ALICE))).toMatchObject({ statusCode: 409, errorCode: 'OFFER_GONE' });
  });

  describe('without a default library', () => {
    function withoutDefault(libraries: Array<{ id: number; allowedFormats: string[]; readOnly?: boolean }>) {
      const w = world();
      w.bookRequests.getDefaultDestinations.mockResolvedValue({ audiobook: { libraryId: null }, ebook: { libraryId: null } });
      w.libraries.findAll.mockResolvedValue(libraries);
      return w;
    }

    it('uses the first one this person sees that takes the medium', async () => {
      const w = withoutDefault([
        { id: 1, allowedFormats: ['epub', 'pdf'] },
        { id: 2, allowedFormats: [], readOnly: true },
        { id: 3, allowedFormats: ['m4b', 'mp3'] },
        { id: 4, allowedFormats: [] },
      ]);
      await w.order();
      expect(w.bookRequests.submit.mock.calls[0]![0].targetLibraryId).toBe(3);
    });

    it('says that a library is missing only when there is none', async () => {
      const w = withoutDefault([{ id: 1, allowedFormats: ['epub'] }]);
      w.bookRequests.submit.mockRejectedValueOnce(
        new BadRequestException({ message: 'Pick a destination library', errorCode: 'SUBMIT_DESTINATION_REQUIRED', statusCode: 400 }),
      );
      expect(await sent(w.service.create({ edition: { ...VANCE } }, ALICE))).toMatchObject({ statusCode: 400, errorCode: 'NEEDS_LIBRARY' });
    });

    it('takes the library that was named without looking for one', async () => {
      const w = withoutDefault([{ id: 1, allowedFormats: [] }]);
      await w.service.create({ edition: { ...VANCE }, libraryId: 9 }, ALICE);
      expect(w.bookRequests.submit.mock.calls[0]![0].targetLibraryId).toBe(9);
      expect(w.libraries.findAll).not.toHaveBeenCalled();
    });
  });
});

describe('a request made on the website', () => {
  it('is offered to its owner when they have a phone', async () => {
    const w = world();
    w.state.found = [release('b', 'plain')];

    expect(await w.confirmation.adopt(w.newRequest(REQUEST, ALICE.id, { language: 'en' }))).toBe(true);
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'offered', edition: { title: 'Bleak House', narrators: [] } });
    expect(w.fulfillment.grab).not.toHaveBeenCalled();
    expect(await w.confirmation.requestIdsInCare()).toEqual([REQUEST]);
  });

  it('is left to automation without one, and when its owner fetches it by themselves', async () => {
    const w = world({ phones: [] });
    expect(await w.confirmation.adopt(w.newRequest(REQUEST, ALICE.id))).toBe(false);
    expect(await world().confirmation.adopt(w.newRequest(REQUEST, ALICE.id, { selfServe: true }))).toBe(false);
    expect(await w.confirmation.pickUp(w.newRequest(REQUEST, ALICE.id))).toBe(false);
    expect(await w.confirmation.requestIdsInCare()).toEqual([]);
  });
});

describe('the import of a confirmed release', () => {
  async function running() {
    const w = world();
    w.state.found = [release('a')];
    await w.yes((await w.order()).offer!.id);
    return { w, download: w.downloads[0] as BookRequestDownloadRow };
  }
  const file = {
    embeddedMetadata: { title: 'Great Expectations', authors: ['Charles Dickens'] },
    selectedMetadata: null,
    hasCover: true,
    folderTitle: null,
  };

  it('is filed with the chosen edition, and a file that says something else is noted', async () => {
    const { w, download } = await running();

    expect(await w.confirmation.prepareImport(download, { ...file, embeddedMetadata: null })).toEqual({
      metadata: expect.objectContaining({ title: 'Bleak House', narrators: ['Simon Vance'], publishedYear: 2000 }),
      titleIfTaken: 'Bleak House (Simon Vance)',
    });
    expect((await w.get()).note).toBeNull();

    await w.confirmation.prepareImport(download, file);
    w.setStatus(REQUEST, 'available');
    await w.settle();
    expect(await w.get()).toMatchObject({ state: 'available', note: 'The file calls itself "Great Expectations".' });
    expect(w.told('available')[0]!.text).toContain('Great Expectations');
  });

  it("is not this order's business when somebody fetched another release", async () => {
    const { w, download } = await running();
    expect(await w.confirmation.prepareImport({ ...download, releaseGuid: 'picked by hand' }, file)).toBeNull();
    expect(await w.confirmation.chooseUnit({ ...download, releaseGuid: null }, [])).toBeNull();
  });
});

describe('chooseWantedUnit', () => {
  const unit = (title: string, primaryPath: string, mediaKind: ReleaseUnit['mediaKind'] = 'audiobook'): ReleaseUnit => ({
    mediaKind,
    title,
    primaryPath,
    files: [],
    contentFileCount: 1,
    sizeBytes: 1,
    directory: '',
  });

  it.each([
    ['the only one with the title', [unit('Hard Times', 'h/1.mp3'), unit('Bleak House', 'b/1.mp3')], 'b/1.mp3'],
    ['the better format of the same book', [unit('Bleak House', 'mp3/1.mp3'), unit('Bleak House', 'bh.m4b')], 'bh.m4b'],
    ['the medium that was ordered', [unit('Bleak House', 'b.epub', 'ebook'), unit('Bleak House', 'b/1.mp3')], 'b/1.mp3'],
    ['nothing among parts, which belong together', [unit('Bleak House Part 1', 'p1/1.mp3'), unit('Bleak House Part 2', 'p2/1.mp3')], null],
    ['nothing when none has the title', [unit('Hard Times', 'h/1.mp3'), unit('Little Dorrit', 'l/1.mp3')], null],
  ])('picks %s', (_what, units, path) => {
    expect(chooseWantedUnit(edition(), units)).toBe(path);
  });
});

describe('a download that stands still', () => {
  const A = 'a'.repeat(40);
  const B = 'b'.repeat(40);
  const attempt = (w: ReturnType<typeof world>, index = 0) => w.downloads[index] as BookRequestDownloadRow;
  /** Gives the attempt what the real pipeline knows about it. */
  const running = async (w: ReturnType<typeof world>, clientKey: string) => {
    Object.assign(w.downloads.at(-1)!, { clientKey, source: 'magnet', indexerId: 3, status: 'downloading', lastProgressAt: new Date() });
    w.setStatus(REQUEST, 'downloading');
    await w.settle();
  };
  const ordered = async (...found: ReleaseCandidate[]) => {
    const w = world();
    w.state.found = found;
    const { offer } = await w.order();
    await w.yes(offer!.id);
    await running(w, A);
    return w;
  };

  it('says since when, from the first hour on', async () => {
    const w = await ordered(release('a'));
    const last = attempt(w).lastProgressAt!.toISOString();
    vi.setSystemTime(Date.now() + 59 * MINUTE);
    expect(await w.get()).toMatchObject({ state: 'downloading', stalledSince: null });
    vi.setSystemTime(Date.now() + 2 * MINUTE);
    expect(await w.get()).toMatchObject({ state: 'downloading', stalledSince: last });
    w.setStatus(REQUEST, 'importing');
    expect(await w.get()).toMatchObject({ state: 'importing', stalledSince: null });
  });

  it('is followed by a question about the next one, and never about the same torrent from another source', async () => {
    const w = await ordered(release('a'), release('a2', 'good', { infoHash: A }), release('b', 'plain', { infoHash: B }));

    await w.fail('Nothing new arrived for 24 hours, and 1 of the 6 files of the book is incomplete');

    const order = await w.get();
    expect(order).toMatchObject({
      state: 'offered',
      note: 'The download failed: Nothing new arrived for 24 hours, and 1 of the 6 files of the book is incomplete.',
    });
    expect(w.orders.releases.map(({ guid, state }) => [guid, state])).toEqual([
      ['a', 'failed'],
      ['a2', 'failed'],
      ['b', 'candidate'],
    ]);
    expect(w.fulfillment.grab).toHaveBeenCalledTimes(1);
  });

  it('is not found again by the search either, whichever source lists it', async () => {
    const w = await ordered(release('a'));
    w.state.found = [release('elsewhere', 'good', { indexerId: 8, infoHash: A.toUpperCase() })];

    attempt(w).failureCode = 'stalled';
    await w.fail('Nothing arrived for 24 hours');
    await w.pass(MINUTE);

    expect(await w.get()).toMatchObject({
      state: 'waiting',
      offer: null,
      note: 'The only download that fits is stuck. If the rest of it still arrives, it is used.',
    });
  });

  it('withdraws the question when the first one is finished after all, and files it as the release that was agreed to', async () => {
    const w = await ordered(release('a'), release('b', 'plain'));
    await w.fail('Nothing new arrived for 24 hours, and part of the book is missing');
    const question = await w.get();
    expect(question.state).toBe('offered');

    w.setStatus(REQUEST, 'downloading');
    attempt(w).status = 'downloading';
    await w.confirmation.revived(attempt(w));
    await w.settle();

    expect(await w.get()).toMatchObject({ state: 'downloading', offer: null });
    expect(w.told('answered').at(-1)).toMatchObject({ userId: 1, offerId: question.offer!.id });
    expect((await w.orders.findAccepted(REQUEST))?.guid).toBe('a');
    await expect(w.service.accept(REQUEST, { offerId: question.offer!.id }, ALICE)).rejects.toThrow(ConflictException);
  });

  it('is only wanted back while the order is for the same edition', async () => {
    const w = await ordered(release('a'));
    await w.fail('Nothing arrived for 24 hours');
    expect(await w.confirmation.stillWanted(attempt(w))).toBe(true);

    await w.service.create({ edition: { ...FRY }, replace: true }, ALICE);
    await w.settle();
    expect(await w.confirmation.stillWanted(attempt(w))).toBe(false);
    // One that somebody fetched by hand was for the book, whichever edition is wanted now.
    expect(await w.confirmation.stillWanted({ ...attempt(w), releaseGuid: 'by hand' })).toBe(true);
  });

  it('says on the order what was left out of it', async () => {
    const w = await ordered(release('a'));
    await w.confirmation.explain(attempt(w), 'The download stalled, but the book itself had arrived. Left out: cover.jpg.');
    expect(await w.get()).toMatchObject({
      state: 'downloading',
      note: 'The download stalled, but the book itself had arrived. Left out: cover.jpg.',
    });
  });

  it('asks whoever picked the first one on the website, once that one is given up', async () => {
    const w = world();
    const request = w.newRequest(REQUEST, 1, { selfServe: true, status: 'failed' });
    expect(await w.confirmation.adopt(request)).toBe(false);
    expect(await w.confirmation.adopt(request, true)).toBe(true);
  });
});
