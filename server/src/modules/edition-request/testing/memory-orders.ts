import type { BookRequestStatus } from '@bookorbit/types';

import type { EditionOrderRepository, NewOffer, OrderBesideRequest, SettledRelease } from '../edition-order.repository';
import { OPEN_PHASES, type EditionOrderReleaseRow, type EditionOrderRow, type OrderPhase } from '../edition-order.tables';

type Patch = Partial<EditionOrderRow>;

/**
 * `EditionOrderRepository` without a database, for tests of the flow. It keeps the one promise the
 * flow relies on: a write is refused when the order is no longer in the state it was decided on. The
 * queries themselves are tested against Postgres in `test/edition-requests.e2e-spec.ts`.
 */
export class MemoryOrders implements Omit<EditionOrderRepository, 'onModuleInit'> {
  readonly orders = new Map<number, EditionOrderRow>();
  readonly releases: EditionOrderReleaseRow[] = [];
  private nextId = 100;

  constructor(private readonly statusOf: (requestId: number) => BookRequestStatus | undefined) {}

  isReady(): Promise<boolean> {
    return Promise.resolve(true);
  }

  create(order: Partial<EditionOrderRow> & Pick<EditionOrderRow, 'requestId' | 'userId' | 'edition' | 'phase'>): Promise<boolean> {
    if (this.orders.has(order.requestId)) return Promise.resolve(false);
    const now = new Date();
    this.orders.set(order.requestId, {
      offerId: null,
      offeredAt: null,
      remindedAt: null,
      note: null,
      searchedAt: null,
      nextActionAt: null,
      emptySearches: 0,
      brokenSearches: 0,
      fetchTries: 0,
      toldWaitingAt: null,
      wantedSince: now,
      createdAt: now,
      updatedAt: now,
      ...order,
    });
    return Promise.resolve(true);
  }

  find(requestId: number): Promise<EditionOrderRow | undefined> {
    return Promise.resolve(this.copy(requestId));
  }

  advance(requestId: number, from: readonly OrderPhase[], patch: Patch, editionKey?: string): Promise<EditionOrderRow | undefined> {
    const order = this.orders.get(requestId);
    if (!order || !from.includes(order.phase) || (editionKey !== undefined && order.edition.key !== editionKey)) return Promise.resolve(undefined);
    return Promise.resolve(this.patch(requestId, patch));
  }

  remove(requestId: number, userId: number): Promise<boolean> {
    return Promise.resolve(this.orders.get(requestId)?.userId === userId && this.orders.delete(requestId));
  }

  listFor(userId: number, phases?: readonly OrderPhase[]): Promise<EditionOrderRow[]> {
    return Promise.resolve([...this.orders.values()].filter((order) => order.userId === userId && (!phases || phases.includes(order.phase))));
  }

  listOffered(userId: number): Promise<EditionOrderRow[]> {
    return this.listFor(userId, ['offered']);
  }

  openRequestIds(): Promise<number[]> {
    return Promise.resolve([...this.orders.values()].filter((order) => OPEN_PHASES.includes(order.phase)).map((order) => order.requestId));
  }

  findDue(phases: readonly OrderPhase[], now: Date): Promise<EditionOrderRow[]> {
    return Promise.resolve(
      [...this.orders.values()].filter((order) => phases.includes(order.phase) && order.nextActionAt !== null && order.nextActionAt <= now),
    );
  }

  findUnanswered(offeredBefore: Date): Promise<EditionOrderRow[]> {
    return Promise.resolve(
      [...this.orders.values()].filter((order) => order.phase === 'offered' && order.remindedAt === null && order.offeredAt! <= offeredBefore),
    );
  }

  findOutOfStep(): Promise<OrderBesideRequest[]> {
    const outOfStep = (phase: OrderPhase, status: BookRequestStatus): boolean => {
      if (['cancelled', 'rejected', 'available', 'failed'].includes(status)) return true;
      if (status === 'pending') return false;
      if (status === 'needs_review') return phase !== 'review';
      if (['grabbed', 'downloading', 'importing'].includes(status)) return phase !== 'running';
      return ['idle', 'running', 'review'].includes(phase);
    };
    return Promise.resolve(
      [...this.orders.keys()].flatMap((requestId) => {
        const order = this.copy(requestId)!;
        const status = this.statusOf(requestId);
        return status && OPEN_PHASES.includes(order.phase) && outOfStep(order.phase, status) ? [{ order, status }] : [];
      }),
    );
  }

  resumeInterrupted(now: Date): Promise<void> {
    for (const order of this.orders.values()) {
      if (order.phase === 'search' || (order.phase === 'fetching' && order.fetchTries === 0)) order.nextActionAt = now;
    }
    return Promise.resolve();
  }

  findRelease(requestId: number, id: number): Promise<EditionOrderReleaseRow | undefined> {
    return Promise.resolve(this.releases.find((release) => release.id === id && release.requestId === requestId));
  }

  findReleases(ids: number[]): Promise<Map<number, EditionOrderReleaseRow>> {
    return Promise.resolve(new Map(this.releases.filter((release) => ids.includes(release.id)).map((release) => [release.id, release])));
  }

  findAccepted(requestId: number): Promise<EditionOrderReleaseRow | undefined> {
    return Promise.resolve(this.releases.filter((release) => release.requestId === requestId && release.state === 'accepted').at(-1));
  }

  findFetched(requestId: number, indexerId: number | null, guid: string | null): Promise<EditionOrderReleaseRow | undefined> {
    return Promise.resolve(this.releases.find((r) => r.requestId === requestId && r.indexerId === indexerId && r.guid === guid));
  }

  async acceptAgain(requestId: number, indexerId: number | null, guid: string | null): Promise<void> {
    for (const release of this.releases) if (release.requestId === requestId && release.state === 'accepted') release.state = 'candidate';
    const release = await this.findFetched(requestId, indexerId, guid);
    if (release) Object.assign(release, { state: 'accepted', reason: null });
  }

  findSpent(requestId: number): Promise<EditionOrderReleaseRow[]> {
    return Promise.resolve(this.releases.filter((release) => release.requestId === requestId && ['refused', 'failed'].includes(release.state)));
  }

  countCandidates(requestIds: number[]): Promise<Map<number, number>> {
    return Promise.resolve(
      new Map(
        requestIds.map((requestId) => [
          requestId,
          this.releases.filter((r) => r.requestId === requestId && r.state === 'candidate' && r.id !== this.orders.get(requestId)?.offerId).length,
        ]),
      ),
    );
  }

  offerFound(requestId: number, editionKey: string, found: NewOffer[], patch: Patch): Promise<EditionOrderRow | undefined> {
    const order = this.orders.get(requestId);
    if (!order || order.phase !== 'search' || order.edition.key !== editionKey) return Promise.resolve(undefined);
    this.drop((release) => release.requestId === requestId && release.state === 'candidate');
    const rows = found.map(
      (offer) => ({ reason: null, ...offer, id: this.nextId++, requestId, state: 'candidate', createdAt: new Date() }) as EditionOrderReleaseRow,
    );
    this.releases.push(...rows);
    return Promise.resolve(this.show(requestId, rows[0]!.id, patch));
  }

  settleAndOfferNext(requestId: number, settle: SettledRelease, ifOffered: Patch, ifNone: Patch): Promise<EditionOrderRow | undefined> {
    const order = this.orders.get(requestId);
    if (!order || !settle.from.includes(order.phase) || (settle.offerId !== undefined && order.offerId !== settle.offerId)) {
      return Promise.resolve(undefined);
    }
    const settled = this.releases.find((release) => release.id === settle.releaseId);
    if (settled) Object.assign(settled, { state: settle.state, reason: settle.reason });
    const candidates = this.releases.filter((release) => release.requestId === requestId && release.state === 'candidate');
    for (const release of candidates) {
      if (settle.triedKeys?.includes(`${release.indexerId}:${release.guid}`)) release.state = 'failed';
      if (release.infoHash && settle.triedHashes?.includes(release.infoHash)) release.state = 'failed';
    }
    const next = candidates.find((release) => release.state === 'candidate' && (!settled?.infoHash || release.infoHash !== settled.infoHash));
    if (next) return Promise.resolve(this.show(requestId, next.id, ifOffered));
    return Promise.resolve(this.patch(requestId, { offerId: null, offeredAt: null, remindedAt: null, ...ifNone }));
  }

  accept(requestId: number, offerId: number, patch: Patch): Promise<EditionOrderRow | undefined> {
    const order = this.orders.get(requestId);
    if (!order || order.phase !== 'offered' || order.offerId !== offerId) return Promise.resolve(undefined);
    this.releases.find((release) => release.id === offerId)!.state = 'accepted';
    return Promise.resolve(this.patch(requestId, { phase: 'fetching', ...patch }));
  }

  forgetReleases(requestId: number): Promise<void> {
    this.drop((release) => release.requestId === requestId && release.state !== 'failed');
    return Promise.resolve();
  }

  private show(requestId: number, offerId: number, patch: Patch): EditionOrderRow {
    return this.patch(requestId, {
      phase: 'offered',
      offerId,
      offeredAt: new Date(),
      remindedAt: null,
      nextActionAt: null,
      fetchTries: 0,
      ...patch,
    });
  }

  private patch(requestId: number, patch: Patch): EditionOrderRow {
    this.orders.set(requestId, { ...this.orders.get(requestId)!, ...patch, updatedAt: new Date() });
    return this.copy(requestId)!;
  }

  private copy(requestId: number): EditionOrderRow | undefined {
    const order = this.orders.get(requestId);
    return order && { ...order };
  }

  private drop(matches: (release: EditionOrderReleaseRow) => boolean): void {
    for (let index = this.releases.length - 1; index >= 0; index--) if (matches(this.releases[index]!)) this.releases.splice(index, 1);
  }
}
