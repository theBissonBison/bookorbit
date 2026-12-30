import { HttpException, Injectable, Logger, OnApplicationBootstrap, OnModuleDestroy, OnModuleInit } from '@nestjs/common';
import { CronExpression } from '@nestjs/schedule';
import { isBookRequestMediaKind, isGrabbableBookRequestStatus } from '@bookorbit/types';
import type { BookRequestStatus, Edition } from '@bookorbit/types';

import { SystemCron } from '../../common/decorators/system-cron.decorator';
import { isUniqueViolation } from '../../common/utils/db-error.utils';
import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import type { BookRequestDownloadRow, BookRequestRow } from '../../db/schema';
import { BookRequestGateway } from '../book-request/book-request.gateway';
import { BookRequestRepository } from '../book-request/book-request.repository';
import { BookRequestDownloadRepository } from '../book-request/fulfillment/book-request-download.repository';
import { RequestAutomationSearchDelay } from '../book-request/fulfillment/request-automation-search-delay.service';
import { RequestAutomationSettingsService } from '../book-request/fulfillment/request-automation-settings.service';
import {
  RequestConfirmationService,
  type ConfirmedImport,
  type ConfirmedImportFile,
  type RequestConfirmationHandler,
} from '../book-request/fulfillment/request-confirmation.service';
import { grabFailureCode, RequestFulfillmentService } from '../book-request/fulfillment/request-fulfillment.service';
import { IndexerSearchService, type FoundCandidate } from '../book-request/indexers/indexer-search.service';
import { RELEASE_FORMAT_RANK, type ReleaseUnit } from '../scanner/lib/release-plan';
import { EditionOrderNotifier } from './edition-order-notifier.service';
import { EditionOrderRepository, type NewOffer } from './edition-order.repository';
import { OPEN_PHASES, type EditionOrderReleaseRow, type EditionOrderRow } from './edition-order.tables';
import { editionFromRequest } from './lib/edition-input';
import { importMetadata, titleBesideAnother, workSimilarity } from './lib/import-metadata';
import { byMatch, matchRelease, SAME_LENGTH, type ReleaseMatch } from './lib/match-release';
import { afterEmptySearch, nextClientTryAt, nextFetchAt } from './lib/search-schedule';
import { cleanWorkTitle, titleWithoutSubtitle } from './lib/work-title';

/** The offer itself and what stands behind it. */
const MAX_KEPT_RELEASES = 9;
const REMINDER_AFTER_MS = 24 * 60 * 60 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;
/** How long a search or a hand-over may take before the next tick believes it is dead. */
const SEARCH_LEASE_MS = 15 * 60 * 1000;
const FETCH_LEASE_MS = 10 * 60 * 1000;
const SWEEP_LIMIT = 50;
/** Two searches closer together than this get a pause between them. */
const SEARCH_GAP_MS = 2_000;
/** Changes come in bursts, and one look afterwards sees all of them. */
const FOLLOW_DELAY_MS = 150;

const FOUND_ONE = 'Found one, waiting for a yes';
const WAITING_TO_FETCH = 'Confirmed, handing it to the download client';

interface RankedRelease {
  found: FoundCandidate;
  indexerName: string;
  match: ReleaseMatch;
}

interface SearchOutcome {
  /** Plausible and not spent, the best first. */
  offers: RankedRelease[];
  silentSources: string[];
  searchedSources: number;
  /** The wanted work turned up, in whatever edition. */
  sawTheWork: boolean;
  /** Something plausible turned up that was refused or failed before. */
  sawSpent: boolean;
}

/**
 * Carries every order from the search to the book on the shelf: looks for a release, offers it,
 * fetches it after a yes, and goes on with the next one when that does not work out.
 *
 * All of it is written down before it is done, so a restart at any point loses at most the search
 * that was running. The request behind an order stays the pipeline's own: this follows its status
 * and never needs one that the official release does not know.
 */
@Injectable()
export class EditionOrderEngine implements OnModuleInit, OnApplicationBootstrap, OnModuleDestroy, RequestConfirmationHandler {
  private readonly logger = new Logger(EditionOrderEngine.name);
  /** Searches run one after the other: several at once are what gets a server blocked by its sources. */
  private searches: Promise<void> = Promise.resolve();
  private readonly queuedSearches = new Set<number>();
  private lastSearchEndedAt = 0;
  private readonly fetching = new Set<number>();
  private following: Promise<void> | null = null;
  private followAgain = false;
  private followTimer: NodeJS.Timeout | null = null;
  private ticking = false;
  private stopped = false;

  constructor(
    private readonly orders: EditionOrderRepository,
    private readonly requests: BookRequestRepository,
    private readonly downloads: BookRequestDownloadRepository,
    private readonly releases: IndexerSearchService,
    private readonly fulfillment: RequestFulfillmentService,
    private readonly settings: RequestAutomationSettingsService,
    private readonly searchDelay: RequestAutomationSearchDelay,
    private readonly confirmation: RequestConfirmationService,
    private readonly gateway: BookRequestGateway,
    private readonly notifier: EditionOrderNotifier,
  ) {}

  onModuleInit(): void {
    this.confirmation.register(this);
    this.gateway.onChanged(() => this.followSoon());
  }

  async onApplicationBootstrap(): Promise<void> {
    try {
      await this.orders.resumeInterrupted(new Date());
    } catch (error) {
      this.logFailure('resume', null, error);
    }
  }

  onModuleDestroy(): void {
    this.stopped = true;
    if (this.followTimer) clearTimeout(this.followTimer);
  }

  /** Whatever is due. Everything started by a person starts at once and is only picked up here after a restart. */
  @SystemCron(CronExpression.EVERY_MINUTE)
  async tick(): Promise<void> {
    if (this.ticking) return;
    this.ticking = true;
    try {
      const now = new Date();
      await this.follow();
      for (const order of await this.orders.findDue(['fetching'], now, SWEEP_LIMIT)) this.startFetch(order.requestId);
      for (const order of await this.orders.findDue(['search', 'waiting'], now, SWEEP_LIMIT)) void this.search(order.requestId);
      await this.remind(new Date(now.getTime() - REMINDER_AFTER_MS));
    } catch (error) {
      this.logFailure('tick', null, error);
    } finally {
      this.ticking = false;
    }
  }

  // What the request pipeline asks.

  async requestIdsInCare(): Promise<number[]> {
    return (await this.orders.isReady()) ? this.orders.openRequestIds() : [];
  }

  async pickUp(request: BookRequestRow): Promise<boolean> {
    if (!(await this.orders.isReady())) return false;
    const order = await this.orders.find(request.id);
    if (!order) return false;
    if (order.phase === 'idle') void this.search(request.id);
    // Even an order that has ended: whoever placed it was promised to be asked before anything is downloaded.
    return true;
  }

  async adopt(request: BookRequestRow, again: boolean): Promise<boolean> {
    if ((request.selfServe && !again) || !isBookRequestMediaKind(request.mediaKind)) return false;
    if (!(await this.notifier.hasPhone(request.userId)) || !(await this.orders.isReady())) return false;
    await this.orders.create({
      requestId: request.id,
      userId: request.userId,
      edition: editionFromRequest(request),
      phase: 'search',
      nextActionAt: new Date(),
    });
    this.logger.log(
      `[edition_order.adopt] [end] requestId=${request.id} userId=${request.userId} - the requester is asked before anything is fetched`,
    );
    void this.search(request.id);
    return true;
  }

  async downloadFailed(download: BookRequestDownloadRow): Promise<boolean> {
    if (!(await this.orders.isReady())) return false;
    const order = await this.orders.find(download.requestId);
    if (!order) return false;
    const request = await this.requestOf(order);
    if (request && OPEN_PHASES.includes(order.phase)) await this.followOne(order, request.status as BookRequestStatus);
    return true;
  }

  async prepareImport(download: BookRequestDownloadRow, file: ConfirmedImportFile): Promise<ConfirmedImport | null> {
    const confirmed = await this.confirmedRelease(download);
    if (!confirmed) return null;
    const { order, release } = confirmed;

    const wanted = order.edition.durationSeconds;
    const lengths = [release.found.durationSeconds, file.embeddedMetadata?.durationSeconds];
    const sameLength =
      wanted !== null && lengths.some((seconds) => typeof seconds === 'number' && Math.abs(seconds - wanted) / wanted <= SAME_LENGTH);
    const { metadata, disagreement } = importMetadata(order.edition, file, sameLength);
    if (disagreement) await this.orders.advance(order.requestId, OPEN_PHASES, { note: disagreement });
    return { metadata, titleIfTaken: titleBesideAnother(order.edition) };
  }

  async chooseUnit(download: BookRequestDownloadRow, units: readonly ReleaseUnit[]): Promise<string | null> {
    const confirmed = await this.confirmedRelease(download);
    return confirmed ? chooseWantedUnit(confirmed.order.edition, units) : null;
  }

  async explain(download: BookRequestDownloadRow, note: string): Promise<void> {
    if (await this.confirmedRelease(download)) await this.orders.advance(download.requestId, OPEN_PHASES, { note });
  }

  async stillWanted(download: BookRequestDownloadRow): Promise<boolean> {
    if (!(await this.orders.isReady())) return true;
    const order = await this.orders.find(download.requestId);
    if (!order) return true;
    const release = await this.orders.findFetched(download.requestId, download.indexerId, download.releaseGuid);
    // Picked by hand, for the book itself.
    if (!release) return true;
    // The person said yes to this comparison. With another edition ordered since, it reads differently.
    const wanted = new Map(matchRelease(order.edition, release.source.candidate).compare.map((line) => [line.field, line.wanted]));
    return release.compare.every((line) => (wanted.get(line.field) ?? null) === line.wanted);
  }

  /** The yes it was fetched on counts again, and any other release that was being asked about or fetched steps back. */
  async revived(download: BookRequestDownloadRow): Promise<void> {
    if (!(await this.orders.isReady())) return;
    const order = await this.orders.find(download.requestId);
    if (!order) return;
    await this.orders.acceptAgain(download.requestId, download.indexerId, download.releaseGuid);
    const running = await this.orders.advance(download.requestId, [...OPEN_PHASES, 'failed'], {
      phase: 'running',
      offerId: null,
      nextActionAt: null,
      note: 'The first download was finished after all.',
    });
    if (running && order.phase === 'offered') await this.notifier.answered(running, order.offerId);
  }

  /** The order this download was fetched for, when it is the release the person said yes to. */
  private async confirmedRelease(download: BookRequestDownloadRow): Promise<{ order: EditionOrderRow; release: EditionOrderReleaseRow } | null> {
    if (!(await this.orders.isReady())) return null;
    const [order, release] = await Promise.all([this.orders.find(download.requestId), this.orders.findAccepted(download.requestId)]);
    if (!order || !release || release.indexerId !== download.indexerId || release.guid !== download.releaseGuid) return null;
    return { order, release };
  }

  // Searching.

  /** Queues a search and resolves when it is done. A request already in the queue is not queued twice. */
  search(requestId: number): Promise<void> {
    if (this.queuedSearches.has(requestId)) return this.searches;
    this.queuedSearches.add(requestId);
    this.searches = this.searches.then(async () => {
      if (Date.now() - this.lastSearchEndedAt < SEARCH_GAP_MS && !this.stopped) await this.searchDelay.wait();
      // Before the search and not after it: whoever changes the order while it runs wants another one.
      this.queuedSearches.delete(requestId);
      if (this.stopped) return;
      await this.runSearch(requestId).catch((error: unknown) => this.logFailure('search', requestId, error));
      this.lastSearchEndedAt = Date.now();
    });
    return this.searches;
  }

  private async runSearch(requestId: number): Promise<void> {
    const startedAt = Date.now();
    const lease = new Date(startedAt + SEARCH_LEASE_MS);
    // A note about a release that failed stays to explain the next offer. One about waiting has served its purpose.
    const order =
      (await this.orders.advance(requestId, ['waiting'], { phase: 'search', nextActionAt: lease, note: null })) ??
      (await this.orders.advance(requestId, ['idle', 'search'], { phase: 'search', nextActionAt: lease }));
    if (!order) return;

    const { autoSearchMaxAgeDays } = await this.settings.get();
    if (startedAt - order.wantedSince.getTime() > autoSearchMaxAgeDays * DAY_MS) return this.giveUp(order, autoSearchMaxAgeDays);

    if (!(await this.reopen(order))) return;
    // The website shows the status, and the claim keeps this off a request somebody decided about in the meantime.
    if (!(await this.fulfillment.setRequestStatus(requestId, 'searching', null, null, ['approved', 'searching']))) return this.follow();
    const request = await this.requestOf(order);
    if (!request) return;

    const outcome = await this.lookFor(order, request).catch((error: unknown): SearchOutcome => {
      this.logFailure('search', requestId, error);
      return { offers: [], silentSources: ['The search'], searchedSources: 1, sawTheWork: false, sawSpent: false };
    });
    const found = outcome.offers.length > 0;
    this.logger.log(
      `[edition_order.search] [end] requestId=${requestId} durationMs=${Date.now() - startedAt} plausible=${outcome.offers.length} best=${outcome.offers[0]?.match.match ?? 0} sources=${outcome.searchedSources} silent=${outcome.silentSources.length} - searched for an ordered edition`,
    );

    const now = new Date();
    if (found) {
      if (!(await this.fulfillment.setRequestStatus(requestId, 'approved', FOUND_ONE, null, ['searching']))) return this.follow();
      const offered = await this.orders.offerFound(requestId, order.edition.key, outcome.offers.map(toNewOffer), {
        searchedAt: now,
        emptySearches: 0,
        brokenSearches: 0,
      });
      if (offered) await this.announceOffer(offered);
      return;
    }

    const note = emptyNote(order.edition, outcome, await this.downloads.hasStuckTorrent(requestId));
    if (!(await this.fulfillment.setRequestStatus(requestId, 'approved', note, null, ['searching']))) return this.follow();
    const sourceFailed = outcome.silentSources.length > 0;
    const { nextAt, ...counts } = afterEmptySearch(order, sourceFailed, now);
    // A source that is silent for a moment is no news. One that stays silent, or a search that found nothing, is.
    const tell = order.toldWaitingAt === null && (!sourceFailed || counts.emptySearches > order.emptySearches);
    const waiting = await this.orders.advance(
      requestId,
      ['search'],
      { phase: 'waiting', note, searchedAt: now, nextActionAt: nextAt, ...counts, ...(tell ? { toldWaitingAt: now } : {}) },
      order.edition.key,
    );
    this.gateway.emitChanged();
    if (waiting && tell) await this.notifier.waiting(waiting);
  }

  /** The title with its author, then without its subtitle, and past an ISBN no source may have filed it under. */
  private async lookFor(order: EditionOrderRow, request: BookRequestRow): Promise<SearchOutcome> {
    const title = cleanWorkTitle(order.edition.title);
    const authors = order.edition.authors.slice(0, 1);
    const shortTitle = titleWithoutSubtitle(title);
    const passes = [
      { mode: 'all' as const, overrides: { title, authors } },
      ...(shortTitle ? [{ mode: 'all' as const, overrides: { title: shortTitle, authors, isbn: null } }] : []),
      ...(request.isbn13 || request.isbn10 ? [{ mode: 'isbn-capable' as const, overrides: { title, authors, isbn: null } }] : []),
    ];

    const [spent, tried, triedHashes] = await Promise.all([
      this.orders.findSpent(order.requestId),
      this.downloads.findTriedReleaseKeys(order.requestId),
      this.downloads.findTriedHashes(order.requestId),
    ]);
    const spentKeys = new Set([...tried, ...spent.map((release) => `${release.indexerId}:${release.guid}`)]);
    const spentHashes = new Set([...triedHashes, ...spent.map((release) => release.infoHash).filter((hash) => hash !== null)]);

    const outcome: SearchOutcome = { offers: [], silentSources: [], searchedSources: 0, sawTheWork: false, sawSpent: false };
    const plausible = new Map<string, RankedRelease>();
    for (const [index, pass] of passes.entries()) {
      if (index > 0) await this.searchDelay.wait();
      const result = await this.releases.search(request, { refresh: true, indexerMode: pass.mode, overrides: pass.overrides });
      outcome.searchedSources = Math.max(outcome.searchedSources, result.indexers.length);
      for (const source of result.indexers) {
        if (!source.ok && !outcome.silentSources.includes(source.indexerName)) outcome.silentSources.push(source.indexerName);
      }

      for (const item of result.releases) {
        const found = this.releases.findWithQuery(request.id, item.indexerId, item.guid);
        if (!found) continue;
        const match = this.judge(order, found);
        if (!match) continue;
        outcome.sawTheWork ||= match.sameWork;
        if (!match.plausible) continue;
        const key = `${item.indexerId}:${item.guid}`;
        const hash = found.candidate.infoHash?.toLowerCase();
        if (spentKeys.has(key) || (hash && spentHashes.has(hash))) outcome.sawSpent = true;
        else plausible.set(key, { found, indexerName: item.indexerName, match });
      }
      if (plausible.size > 0) break;
    }

    const seen = new Set<string>();
    outcome.offers = [...plausible.values()]
      .sort(byMatch(request.preferredFormats ?? []))
      // One torrent on two sites is one offer, or a no to the first would bring the second.
      .filter(({ found }) => {
        const hash = found.candidate.infoHash?.toLowerCase();
        if (!hash) return true;
        if (seen.has(hash)) return false;
        seen.add(hash);
        return true;
      })
      .slice(0, MAX_KEPT_RELEASES);
    return outcome;
  }

  /** One release nobody can read costs that release, and not every search from now on. */
  private judge(order: EditionOrderRow, found: FoundCandidate): ReleaseMatch | null {
    try {
      return matchRelease(order.edition, found.candidate);
    } catch (error) {
      this.logFailure('match', order.requestId, error);
      return null;
    }
  }

  private async giveUp(order: EditionOrderRow, days: number): Promise<void> {
    const reason = `Nothing that fits turned up in ${days} days, so I stopped looking.`;
    const failed = await this.orders.advance(order.requestId, ['search'], { phase: 'failed', note: reason, nextActionAt: null });
    if (!failed) return;
    await this.fulfillment.setRequestStatus(order.requestId, 'failed', reason, null, ['approved', 'searching']);
    this.gateway.emitChanged();
    await this.notifier.failed(failed, reason, { announced: false });
  }

  // Offering.

  /** For an offer that came out of an answer: whoever gave it does not wait for the next question to go out. */
  showOffer(order: EditionOrderRow): void {
    void this.announceOffer(order).catch((error: unknown) => this.logFailure('offer', order.requestId, error));
  }

  private async announceOffer(order: EditionOrderRow, reminder = false): Promise<void> {
    this.gateway.emitChanged();
    const release = order.offerId === null ? undefined : await this.orders.findRelease(order.requestId, order.offerId);
    if (!release) return;
    this.logger.log(
      `[edition_order.offer] [end] requestId=${order.requestId} offerId=${release.id} indexerId=${release.indexerId} match=${release.match} reminder=${reminder} - waiting for the answer of the person who ordered`,
    );
    await this.notifier.offer(order, release, reminder);
  }

  private async remind(offeredBefore: Date): Promise<void> {
    for (const order of await this.orders.findUnanswered(offeredBefore, SWEEP_LIMIT)) {
      if (await this.orders.advance(order.requestId, ['offered'], { remindedAt: new Date() })) await this.announceOffer(order, true);
    }
  }

  // Fetching.

  startFetch(requestId: number): void {
    void this.fetch(requestId).catch((error: unknown) => this.logFailure('fetch', requestId, error));
  }

  /** Hands the release the person said yes to over to the pipeline, which downloads and imports it. */
  async fetch(requestId: number): Promise<void> {
    if (this.fetching.has(requestId)) return;
    this.fetching.add(requestId);
    try {
      const order = await this.orders.advance(requestId, ['fetching'], { nextActionAt: new Date(Date.now() + FETCH_LEASE_MS) });
      if (!order) return;
      const [request, release] = await Promise.all([this.requestOf(order), this.orders.findAccepted(requestId)]);
      if (!request || !release || !isGrabbableBookRequestStatus(request.status as BookRequestStatus)) return;

      this.releases.remember(requestId, release.source);
      try {
        // Nobody as the user, so that a failure comes back here instead of being left to an approver.
        await this.fulfillment.grab(requestId, { indexerId: release.indexerId, releaseGuid: release.guid }, null);
        await this.orders.advance(requestId, ['fetching'], { phase: 'running', nextActionAt: null, note: null });
      } catch (error) {
        await this.fetchFailed(order, release, error);
      }
    } finally {
      this.fetching.delete(requestId);
      this.gateway.emitChanged();
    }
  }

  private async fetchFailed(order: EditionOrderRow, release: EditionOrderReleaseRow, error: unknown): Promise<void> {
    const reason = sentence(error instanceof Error ? error.message : String(error));
    const status = (await this.requestOf(order))?.status as BookRequestStatus | undefined;
    // Cancelled, or taken over by somebody, while the source was being asked.
    if (!status || !isGrabbableBookRequestStatus(status)) return;

    const code = grabFailureCode(error);
    const clientProblem = code === 'GRAB_CLIENT_UNAVAILABLE' || code === 'GRAB_CLIENT_REFUSED';
    const now = new Date();
    const quickRetry = clientProblem || isPassing(error) ? nextFetchAt(order.fetchTries, now) : null;
    this.logger.warn(
      `[edition_order.fetch] [fail] requestId=${order.requestId} indexerId=${release.indexerId} try=${order.fetchTries + 1} code=${code ?? 'none'} retry=${quickRetry !== null || clientProblem} error="${sanitizeLogValue(reason)}" - the confirmed release could not be handed over`,
    );

    if (quickRetry || clientProblem) {
      const waiting = await this.orders.advance(order.requestId, ['fetching'], {
        fetchTries: order.fetchTries + 1,
        // It refuses every release alike, so the yes to this one is kept until the client is back.
        nextActionAt: quickRetry ?? nextClientTryAt(order.fetchTries, now),
        note: `${reason} I try it again ${quickRetry ? 'in a few minutes' : 'later'}.`,
      });
      // Once the quick tries are used up, somebody has to look at the download client.
      if (waiting && !quickRetry && nextFetchAt(order.fetchTries - 1, now))
        await this.notifier.failed(waiting, waiting.note ?? reason, { announced: false });
      return;
    }
    await this.goOnWithout(order, release.id, reason, { state: 'failed', from: ['fetching'], announced: false });
  }

  /**
   * The release an order was about is out of the game. The next candidate is offered, or a new
   * search started, and the person hears why.
   */
  private async goOnWithout(
    order: EditionOrderRow,
    releaseId: number | null,
    reason: string,
    how: { state: 'failed' | 'refused'; from: EditionOrderRow['phase'][]; announced: boolean },
  ): Promise<void> {
    const now = new Date();
    const next = await this.orders.settleAndOfferNext(
      order.requestId,
      {
        from: how.from,
        releaseId,
        state: how.state,
        reason,
        triedKeys: [...(await this.downloads.findTriedReleaseKeys(order.requestId))],
        triedHashes: [...(await this.downloads.findTriedHashes(order.requestId))],
      },
      { note: reason },
      { phase: 'search', note: reason, nextActionAt: now, fetchTries: 0 },
    );
    if (!next || !(await this.reopen(next))) return;

    if (next.phase === 'offered') {
      await this.fulfillment.setRequestStatus(order.requestId, 'approved', FOUND_ONE, null, ['approved']);
      await this.announceOffer(next);
      return;
    }
    this.gateway.emitChanged();
    void this.search(order.requestId);
    if (how.state === 'failed') await this.notifier.failed(next, `${reason} I keep looking.`, { announced: how.announced });
  }

  /** A failed request is closed to searches. Reopening it can fail: the claim on its book may be somebody else's by now. */
  async reopen(order: EditionOrderRow): Promise<boolean> {
    try {
      await this.requests.updateIf(order.requestId, ['failed'], { status: 'approved', statusReason: null });
      return true;
    } catch (error) {
      if (!isUniqueViolation(error)) throw error;
      const note = 'This book was ordered again in the meantime, and that order goes on.';
      await this.orders.advance(order.requestId, OPEN_PHASES, { phase: 'failed', offerId: null, note, nextActionAt: null });
      this.gateway.emitChanged();
      return false;
    }
  }

  // Following the request.

  private followSoon(): void {
    if (this.followTimer || this.stopped) return;
    this.followTimer = setTimeout(() => {
      this.followTimer = null;
      void this.follow().catch((error: unknown) => this.logFailure('follow', null, error));
    }, FOLLOW_DELAY_MS);
    this.followTimer.unref?.();
  }

  /** Brings every order in line with its request, whoever moved that. */
  async follow(): Promise<void> {
    if (this.following) {
      this.followAgain = true;
      return this.following;
    }
    this.following = (async () => {
      do {
        this.followAgain = false;
        for (const { order, status } of await this.orders.findOutOfStep(SWEEP_LIMIT)) {
          await this.followOne(order, status).catch((error: unknown) => this.logFailure('follow', order.requestId, error));
        }
      } while (this.followAgain);
    })();
    try {
      await this.following;
    } finally {
      this.following = null;
    }
  }

  private async followOne(order: EditionOrderRow, status: BookRequestStatus): Promise<void> {
    const { requestId } = order;
    // Mid-way through handing over, the request is in between states. `fetch` looks again when it is done.
    if (this.fetching.has(requestId)) return;

    switch (status) {
      case 'cancelled': {
        const ended = await this.orders.advance(requestId, OPEN_PHASES, { phase: 'cancelled', offerId: null, nextActionAt: null, note: null });
        this.gateway.emitChanged();
        if (ended && order.phase === 'offered') await this.notifier.answered(ended, order.offerId);
        return;
      }
      case 'rejected': {
        const decision = (await this.requestOf(order))?.decisionNote?.trim();
        const note = decision ? `An administrator turned it down: ${decision}` : 'An administrator turned it down.';
        const ended = await this.orders.advance(requestId, OPEN_PHASES, { phase: 'cancelled', offerId: null, nextActionAt: null, note });
        if (ended) await this.notifier.turnedDown(ended, note);
        return;
      }
      case 'available': {
        const done = await this.orders.advance(requestId, OPEN_PHASES, { phase: 'available', offerId: null, nextActionAt: null });
        if (done) await this.notifier.available(done, await this.requests.findInterestedUserIds(requestId));
        return;
      }
      case 'needs_review': {
        const reason = sentence(
          ((await this.requestOf(order))?.statusReason ?? '').replace(/^Held for review:\s*/i, '') || 'it waits for a decision',
        );
        const from = OPEN_PHASES.filter((phase) => phase !== 'review');
        const held = await this.orders.advance(requestId, from, { phase: 'review', offerId: null, nextActionAt: null, note: reason });
        if (held) await this.notifier.needsReview(held, reason);
        return;
      }
      case 'grabbed':
      case 'downloading':
      case 'importing':
        return this.followDownload(order, status);
      case 'failed':
        if (order.phase === 'running' || order.phase === 'review') return this.downloadEnded(order, 'failed');
        await this.reopen(order);
        return;
      default:
        if (order.phase === 'idle') void this.search(requestId);
        else if (order.phase === 'running' || order.phase === 'review') await this.downloadEnded(order, 'refused');
    }
  }

  private async followDownload(order: EditionOrderRow, status: BookRequestStatus): Promise<void> {
    if (order.phase === 'fetching' && status === 'grabbed') {
      const latest = (await this.downloads.findLatestForRequests([order.requestId])).get(order.requestId)?.download;
      if (!latest || latest.status === 'failed') {
        // The server stopped between claiming the request and handing the release over, so nothing is on its way.
        await this.requests.updateIf(order.requestId, ['grabbed'], { status: 'approved', statusReason: WAITING_TO_FETCH });
        await this.orders.advance(order.requestId, ['fetching'], { nextActionAt: new Date() });
        return;
      }
    }
    // Fetched by this order, or by an administrator who picked a release by hand and so answered the offer.
    const running = await this.orders.advance(order.requestId, OPEN_PHASES, { phase: 'running', offerId: null, nextActionAt: null, note: null });
    this.gateway.emitChanged();
    if (running && order.phase === 'offered') await this.notifier.answered(running, order.offerId);
  }

  /** `refused` when somebody stopped the download: that is a no to this release, and not to the book. */
  private async downloadEnded(order: EditionOrderRow, state: 'failed' | 'refused'): Promise<void> {
    const [request, accepted] = await Promise.all([this.requestOf(order), this.orders.findAccepted(order.requestId)]);
    const cause = request?.statusReason?.trim();
    const reason = state === 'refused' ? 'The download was stopped.' : cause ? `The download failed: ${sentence(cause)}` : 'The download failed.';
    await this.goOnWithout(order, accepted?.id ?? null, reason, { state, from: ['running', 'review'], announced: true });
  }

  private async requestOf(order: Pick<EditionOrderRow, 'requestId'>): Promise<BookRequestRow | undefined> {
    return (await this.requests.findById(order.requestId))?.request;
  }

  private logFailure(step: string, requestId: number | null, error: unknown): void {
    this.logger.warn(
      `[edition_order.${step}] [fail] requestId=${requestId ?? 'none'} errorClass=${error instanceof Error ? error.constructor.name : typeof error} error="${sanitizeLogValue(error instanceof Error ? error.message : String(error))}" - this step of an order failed`,
    );
  }
}

function toNewOffer({ found, indexerName, match }: RankedRelease): NewOffer {
  return {
    indexerId: found.candidate.indexerId,
    indexerName,
    guid: found.candidate.guid,
    infoHash: found.candidate.infoHash?.toLowerCase().slice(0, 64) ?? null,
    match: match.match,
    found: match.found,
    compare: match.compare,
    source: found,
  };
}

function emptyNote(edition: Edition, outcome: SearchOutcome, stuck: boolean): string {
  if (outcome.searchedSources === 0) return 'No search source is set up for this kind of book.';
  if (stuck) return 'The only download that fits is stuck. If the rest of it still arrives, it is used.';
  if (outcome.sawSpent) return 'Everything that fits was turned down or failed already.';
  if (outcome.sawTheWork) {
    return edition.kind === 'audiobook'
      ? 'Found other recordings of this book, but none that fits.'
      : 'Found other editions of this book, but none that fits.';
  }
  return outcome.silentSources.length > 0 ? `${outcome.silentSources.slice(0, 3).join(', ')} did not answer.` : 'Nothing that fits yet.';
}

/**
 * The one book in a release that holds several, when it is beyond doubt which one that is. Two
 * files of the same book in different formats are one book, and the better format wins; two folders
 * of the same recording are its parts, and importing one of them would leave out the rest.
 */
export function chooseWantedUnit(edition: Edition, units: readonly ReleaseUnit[]): string | null {
  const ofKind = units.filter((unit) => (edition.kind === 'audiobook') === (unit.mediaKind === 'audiobook'));
  const ranked = ofKind
    .map((unit) => ({ unit, similarity: unit.title ? workSimilarity(unit.title, edition) : 0 }))
    .sort((left, right) => right.similarity - left.similarity);
  const best = ranked[0];
  if (!best || best.similarity < 0.6) return null;

  const rivals = ranked.filter((candidate) => candidate.similarity >= best.similarity - 0.2 && candidate.similarity >= 0.6);
  if (rivals.length === 1) return best.unit.primaryPath;
  if (rivals.some((rival) => rival.similarity < best.similarity)) return null;

  const formats = rivals.map((rival) => formatOf(rival.unit));
  if (new Set(formats).size !== formats.length) return null;
  const rank = (format: string): number => (RELEASE_FORMAT_RANK.includes(format) ? RELEASE_FORMAT_RANK.indexOf(format) : RELEASE_FORMAT_RANK.length);
  return [...rivals].sort((left, right) => rank(formatOf(left.unit)) - rank(formatOf(right.unit)))[0]!.unit.primaryPath;
}

function formatOf(unit: ReleaseUnit): string {
  return unit.primaryPath.split('.').at(-1)?.toLowerCase() ?? '';
}

/** Whether the same try may work in a few minutes. A 4xx is an answer, unless it only wraps a source that was too busy. */
function isPassing(error: unknown): boolean {
  if (!(error instanceof HttpException)) return true;
  if (grabFailureCode(error) === 'GRAB_SOURCE_UNAVAILABLE') return true;
  return error.getStatus() >= 500 || error.getStatus() === 429 || /\banswered (?:429|5\d\d)\b|timed? ?out|in time\b/i.test(error.message);
}

function sentence(text: string): string {
  const trimmed = text.trim().slice(0, 300);
  if (!trimmed) return '';
  const capital = trimmed.charAt(0).toUpperCase() + trimmed.slice(1);
  return /[.!?]$/.test(capital) ? capital : `${capital}.`;
}
