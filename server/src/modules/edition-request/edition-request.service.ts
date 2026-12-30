import {
  BadRequestException,
  ConflictException,
  HttpException,
  HttpStatus,
  Injectable,
  NotFoundException,
  ServiceUnavailableException,
} from '@nestjs/common';
import type { BookRequestStatus, BookRequestSubmitResult, Edition, EditionOrder } from '@bookorbit/types';

import type { RequestUser } from '../../common/types/request-user';
import type { BookRequestDownloadRow, BookRequestRow } from '../../db/schema';
import { BookRequestGateway } from '../book-request/book-request.gateway';
import { BookRequestRepository } from '../book-request/book-request.repository';
import { BookRequestService } from '../book-request/book-request.service';
import { BookRequestDownloadRepository } from '../book-request/fulfillment/book-request-download.repository';
import { stalledSince } from '../book-request/fulfillment/stalled-download';
import { libraryTakesMedium } from '../book-request/library-takes-medium';
import { LibraryService } from '../library/library.service';
import type { AnswerOfferDto, CreateEditionOrderDto, ListEditionOrdersDto } from './dto/edition-order.dto';
import { EditionOrderEngine } from './edition-order-engine.service';
import { EditionOrderNotifier } from './edition-order-notifier.service';
import { EditionOrderRepository } from './edition-order.repository';
import { OPEN_PHASES, type EditionOrderRow, type OrderPhase } from './edition-order.tables';
import { durationText } from './lib/match-release';
import { parseEdition } from './lib/edition-input';
import { toOrder, type RequestProgress } from './lib/order-view';
import { cleanWorkTitle } from './lib/work-title';

/** Until something is being downloaded, an order can still be for another edition. */
const CHANGEABLE_PHASES: readonly OrderPhase[] = ['idle', 'search', 'waiting', 'offered'];
const CHANGEABLE_STATUSES: readonly BookRequestStatus[] = ['pending', 'approved', 'searching', 'failed'];
const CLOSED_PHASES: readonly OrderPhase[] = ['available', 'failed', 'cancelled'];
const BEING_DOWNLOADED = 'This book is being downloaded already. Cancel that first to get another edition.';
/** After everything was refused, a search this recent would only bring the same again. */
const SEARCH_AGAIN_AFTER_MS = 60 * 60 * 1000;

/** What people do with their orders. What happens to an order by itself is the engine's. */
@Injectable()
export class EditionRequestService {
  constructor(
    private readonly orders: EditionOrderRepository,
    private readonly engine: EditionOrderEngine,
    private readonly bookRequests: BookRequestService,
    private readonly requests: BookRequestRepository,
    private readonly downloads: BookRequestDownloadRepository,
    private readonly gateway: BookRequestGateway,
    private readonly libraries: LibraryService,
    private readonly notifier: EditionOrderNotifier,
  ) {}

  async create(dto: CreateEditionOrderDto, user: RequestUser): Promise<EditionOrder> {
    const edition = parseEdition(dto.edition);
    if (!(await this.orders.isReady())) throw new ServiceUnavailableException('Orders are not available right now');

    const { request, subscribed } = await this.submit(edition, dto.libraryId, user);
    if (!subscribed) {
      await this.place(request.id, user.id, edition, request.status);
      return this.view(request.id, user);
    }

    // Somebody has a live request for this book already: this user, on another device or for
    // another edition, or somebody else, whom the submission has just made them a follower of.
    const mine = request.userId === user.id;
    const existing = await this.orders.find(request.id);
    if (!existing) {
      // Made on the website, and nobody has picked an edition for it. Whoever does is the one to ask.
      if (CHANGEABLE_STATUSES.includes(request.status)) {
        if (mine) await this.describeRequest(request.id, edition);
        await this.place(request.id, user.id, edition, request.status);
      } else {
        if (mine) throw alreadyOrdered(request.id, BEING_DOWNLOADED);
        await this.orders.create({ requestId: request.id, userId: user.id, edition, phase: 'running' });
      }
      return this.view(request.id, user);
    }

    const open = OPEN_PHASES.includes(existing.phase);
    if (existing.userId !== user.id || (open && existing.edition.key === edition.key)) return this.view(request.id, user);
    if (open && dto.replace !== true) {
      throw alreadyOrdered(request.id, `You have ordered another edition of this book already: ${describeEdition(existing.edition)}`);
    }
    await this.replaceEdition(existing, edition, request.status);
    if (mine) await this.describeRequest(request.id, edition);
    return this.view(request.id, user);
  }

  async list(dto: ListEditionOrdersDto, user: RequestUser): Promise<{ items: EditionOrder[] }> {
    const phases = dto.open === undefined ? undefined : dto.open ? OPEN_PHASES : CLOSED_PHASES;
    return { items: await this.toViews(await this.orders.listFor(user.id, phases), user) };
  }

  /** Cheap on purpose: phones ask for this in the background. */
  async listOffers(user: RequestUser): Promise<{ items: EditionOrder[] }> {
    const items = await this.toViews(await this.orders.listOffered(user.id), user);
    return { items: items.filter((order) => order.state === 'offered' && order.offer !== null) };
  }

  async getOne(requestId: number, user: RequestUser): Promise<EditionOrder> {
    return this.view(requestId, user);
  }

  async accept(requestId: number, dto: AnswerOfferDto, user: RequestUser): Promise<EditionOrder> {
    await this.ownOrder(requestId, user);
    const offerId = Number(dto.offerId);
    const accepted = await this.orders.accept(requestId, offerId, { fetchTries: 0, nextActionAt: new Date(), note: null });
    if (accepted) {
      this.engine.startFetch(requestId);
      this.gateway.emitChanged();
      void this.notifier.answered(accepted, offerId);
    } else await this.assertAnswered(requestId, offerId, 'accepted');
    return this.view(requestId, user);
  }

  async refuse(requestId: number, dto: AnswerOfferDto, user: RequestUser): Promise<EditionOrder> {
    const order = await this.ownOrder(requestId, user);
    const offerId = Number(dto.offerId);
    const searchedAt = order.searchedAt?.getTime() ?? 0;
    const stale = Date.now() - searchedAt >= SEARCH_AGAIN_AFTER_MS;
    const next = await this.orders.settleAndOfferNext(
      requestId,
      { from: ['offered'], releaseId: offerId, state: 'refused', reason: null, offerId },
      { note: null },
      stale
        ? { phase: 'search', note: null, nextActionAt: new Date() }
        : { phase: 'waiting', note: 'You turned down everything that was found.', nextActionAt: new Date(searchedAt + SEARCH_AGAIN_AFTER_MS) },
    );
    if (next) {
      // The next question replaces the one that was just answered, on every phone.
      if (next.phase === 'offered') this.engine.showOffer(next);
      else void this.notifier.answered(next, offerId);
      if (next.phase === 'search') void this.engine.search(requestId);
      this.gateway.emitChanged();
    } else await this.assertAnswered(requestId, offerId, 'refused');
    return this.view(requestId, user);
  }

  /** Looks again at once. An order that is being searched, shows an offer or is past both comes back as it is. */
  async searchNow(requestId: number, user: RequestUser): Promise<EditionOrder> {
    const order = await this.ownOrder(requestId, user);
    if (order.phase === 'cancelled') {
      throw new ConflictException({
        message: 'This order was cancelled. Order the book again.',
        errorCode: 'ORDER_CLOSED',
        statusCode: HttpStatus.CONFLICT,
      });
    }
    if (order.phase === 'failed' && !(await this.engine.reopen(order))) {
      throw alreadyOrdered(requestId, 'This book was ordered again in the meantime.');
    }
    const now = new Date();
    if (await this.orders.advance(requestId, ['waiting', 'failed'], { phase: 'search', note: null, nextActionAt: now, wantedSince: now })) {
      void this.engine.search(requestId);
      this.gateway.emitChanged();
    }
    return this.view(requestId, user);
  }

  async cancel(requestId: number, user: RequestUser): Promise<EditionOrder> {
    const order = await this.visibleOrder(requestId, user);
    if (order.phase === 'cancelled') return this.view(requestId, user);

    const request = (await this.requests.findById(requestId))?.request;
    if (request && request.userId !== user.id) {
      // Somebody else's request: this user stops following it, and it goes on for the others.
      const last = await this.view(requestId, user);
      if ((await this.orders.remove(requestId, user.id)) && order.phase === 'offered') void this.notifier.answered(order, order.offerId);
      await this.bookRequests.unsubscribe(requestId, user);
      return { ...last, state: 'cancelled', offer: null, note: null, nextSearchAt: null };
    }
    await this.bookRequests.cancel(requestId, user);
    await this.engine.follow();
    return this.view(requestId, user);
  }

  private async place(requestId: number, userId: number, edition: Edition, status: BookRequestStatus): Promise<void> {
    const pending = status === 'pending';
    const order = { requestId, userId, edition, phase: pending ? ('idle' as const) : ('search' as const), nextActionAt: pending ? null : new Date() };
    if (!(await this.orders.create(order)) || pending) return;
    void this.engine.search(requestId);
  }

  private async replaceEdition(order: EditionOrderRow, edition: Edition, status: BookRequestStatus): Promise<void> {
    const pending = status === 'pending';
    const now = new Date();
    const changed = await this.orders.advance(order.requestId, [...CHANGEABLE_PHASES, ...CLOSED_PHASES], {
      edition,
      phase: pending ? 'idle' : 'search',
      offerId: null,
      offeredAt: null,
      remindedAt: null,
      note: null,
      searchedAt: null,
      nextActionAt: pending ? null : now,
      emptySearches: 0,
      brokenSearches: 0,
      toldWaitingAt: null,
      wantedSince: now,
    });
    if (!changed) throw alreadyOrdered(order.requestId, BEING_DOWNLOADED);
    if (order.phase === 'offered') void this.notifier.answered(order, order.offerId);
    await this.orders.forgetReleases(order.requestId);
    this.gateway.emitChanged();
    if (!pending) void this.engine.search(order.requestId);
  }

  /** What the website and the approvers read, and what a search by ISBN goes by. The claim on the work stays the same. */
  private async describeRequest(requestId: number, edition: Edition): Promise<void> {
    const fields = requestFields(edition);
    await this.requests.updateIf(requestId, CHANGEABLE_STATUSES, {
      title: fields.title,
      subtitle: fields.subtitle ?? null,
      authors: fields.authors,
      seriesName: fields.seriesName ?? null,
      seriesIndex: fields.seriesIndex ?? null,
      isbn10: null,
      isbn13: fields.isbn13 ?? null,
      publishedYear: fields.publishedYear ?? null,
      language: fields.language ?? null,
      coverUrl: fields.coverUrl ?? null,
      providerKey: fields.providerKey,
      providerId: fields.providerId,
      metadataSources: fields.metadataSources,
      note: fields.note,
    });
  }

  private async submit(edition: Edition, libraryId: number | undefined, user: RequestUser): Promise<BookRequestSubmitResult> {
    const targetLibraryId = libraryId ?? (await this.libraryWithoutDefault(edition, user));
    const submission = { ...requestFields(edition), mediaKind: edition.kind, ...(targetLibraryId !== undefined ? { targetLibraryId } : {}) };
    try {
      return await this.bookRequests.submit(submission, user, { searchedByCaller: true, oneEdition: true });
    } catch (error) {
      if (errorCodeOf(error) !== 'SUBMIT_DESTINATION_REQUIRED') throw error;
      throw new BadRequestException({
        message: `There is no library that takes ${edition.kind === 'audiobook' ? 'audiobooks' : 'ebooks'} and that you can see. An administrator has to set one up.`,
        errorCode: 'NEEDS_LIBRARY',
        statusCode: HttpStatus.BAD_REQUEST,
      });
    }
  }

  /**
   * Where the book goes on an instance without a default library for its medium: into the first one
   * this person sees that takes it. Asking them would be a question about folders, not about books.
   */
  private async libraryWithoutDefault(edition: Edition, user: RequestUser): Promise<number | undefined> {
    const defaults = await this.bookRequests.getDefaultDestinations();
    if (defaults[edition.kind].libraryId !== null) return undefined;
    const visible = await this.libraries.findAll(user);
    return visible.find((library) => !library.readOnly && libraryTakesMedium(library.allowedFormats ?? [], edition.kind))?.id;
  }

  private async assertAnswered(requestId: number, offerId: number, state: 'accepted' | 'refused'): Promise<void> {
    // The same answer from a second phone, or a second tap, is no error.
    if ((await this.orders.findRelease(requestId, offerId))?.state === state) return;
    throw new ConflictException({
      message: 'This offer is gone. It was answered already, or something else was found.',
      errorCode: 'OFFER_GONE',
      statusCode: HttpStatus.CONFLICT,
    });
  }

  private async ownOrder(requestId: number, user: RequestUser): Promise<EditionOrderRow> {
    const order = await this.orders.find(requestId);
    if (!order || order.userId !== user.id) throw new NotFoundException('Order not found');
    return order;
  }

  /** One's own, and one on a request this user made or follows. */
  private async visibleOrder(requestId: number, user: RequestUser): Promise<EditionOrderRow> {
    const order = await this.orders.find(requestId);
    if (order?.userId === user.id) return order;
    if (order && (await this.requests.findInterestedUserIds(requestId)).includes(user.id)) return order;
    throw new NotFoundException('Order not found');
  }

  private async view(requestId: number, user: RequestUser): Promise<EditionOrder> {
    const [view] = await this.toViews([await this.visibleOrder(requestId, user)], user);
    if (!view) throw new NotFoundException('Order not found');
    return view;
  }

  private async toViews(orders: EditionOrderRow[], user: RequestUser): Promise<EditionOrder[]> {
    const ids = orders.map((order) => order.requestId);
    const offerIds = orders.filter((order) => order.phase === 'offered').map((order) => order.offerId);
    const [requests, downloads, releases, others] = await Promise.all([
      this.requests.findByIds(ids),
      this.downloads.findLatestForRequests(ids),
      this.orders.findReleases(offerIds.filter((id) => id !== null)),
      this.orders.countCandidates(ids),
    ]);
    const requestById = new Map(requests.map(({ request }) => [request.id, request]));

    return orders.flatMap((order) => {
      const request = requestById.get(order.requestId);
      if (!request) return [];
      const release = order.offerId === null ? undefined : releases.get(order.offerId);
      const progress = progressOf(request, downloads.get(order.requestId)?.download);
      return [toOrder(order, progress, user.id, release ? { release, others: others.get(order.requestId) ?? 0 } : null)];
    });
  }
}

function progressOf(request: BookRequestRow, download: BookRequestDownloadRow | undefined): RequestProgress {
  return {
    status: request.status as BookRequestStatus,
    matchedBookId: request.matchedBookId,
    progressPercent: download?.progressPercent ?? null,
    stalledSince: download ? stalledSince(download) : null,
    updatedAt: request.updatedAt,
  };
}

/** The shared error filter passes on `errorCode` and `errorMeta` and nothing else, so that is where both go. */
function alreadyOrdered(requestId: number, message: string): ConflictException {
  return new ConflictException({ message, errorCode: 'ALREADY_ORDERED', errorMeta: { requestId }, statusCode: HttpStatus.CONFLICT });
}

function errorCodeOf(error: unknown): unknown {
  const body = error instanceof HttpException ? error.getResponse() : null;
  return typeof body === 'object' && body !== null ? (body as { errorCode?: unknown }).errorCode : undefined;
}

function requestFields(edition: Edition) {
  const title = cleanWorkTitle(edition.title).slice(0, 500);
  if (!title) throw new BadRequestException('The edition needs a title');
  const seriesIndex = Number(edition.seriesIndex ?? NaN);
  return {
    title,
    authors: edition.authors,
    providerKey: edition.provider,
    providerId: edition.providerId,
    metadataSources: [
      { providerKey: edition.provider, providerId: edition.providerId, providerLabel: edition.providerLabel, isbn10: null, isbn13: edition.isbn13 },
    ],
    note: describeEdition(edition),
    ...(edition.subtitle ? { subtitle: edition.subtitle } : {}),
    ...(edition.seriesName ? { seriesName: edition.seriesName } : {}),
    ...(edition.seriesName && Number.isInteger(seriesIndex) && seriesIndex >= 0 && seriesIndex < 100_000 ? { seriesIndex } : {}),
    ...(edition.isbn13 ? { isbn13: edition.isbn13 } : {}),
    ...(edition.publishedYear ? { publishedYear: edition.publishedYear } : {}),
    ...(edition.language ? { language: edition.language } : {}),
    ...(edition.coverUrl ? { coverUrl: edition.coverUrl } : {}),
  };
}

/** "Audible: read by Simon Vance, unabridged, 32 h 57 min, Blackstone Audio, 2000", for whoever has to approve it. */
function describeEdition(edition: Edition): string {
  const facts = [
    edition.narrators.length > 0 ? `read by ${edition.narrators.slice(0, 3).join(', ')}` : null,
    edition.recording,
    durationText(edition.durationSeconds),
    edition.publisher,
    edition.publishedYear,
  ].filter(Boolean);
  return `${edition.providerLabel}${facts.length > 0 ? `: ${facts.join(', ')}` : ''}`.slice(0, 1000);
}
