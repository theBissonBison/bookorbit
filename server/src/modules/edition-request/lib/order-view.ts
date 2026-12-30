import type { BookRequestStatus, EditionOffer, EditionOrder, EditionOrderState } from '@bookorbit/types';

import type { EditionOrderReleaseRow, EditionOrderRow, OrderPhase } from '../edition-order.tables';

/** What the request behind an order and its latest download say. */
export interface RequestProgress {
  status: BookRequestStatus;
  matchedBookId: number | null;
  progressPercent: number | null;
  stalledSince: Date | null;
  updatedAt: Date;
}

const PHASE_STATE: Record<OrderPhase, EditionOrderState> = {
  idle: 'pending',
  search: 'searching',
  waiting: 'waiting',
  offered: 'offered',
  fetching: 'fetching',
  running: 'downloading',
  review: 'needs_review',
  available: 'available',
  failed: 'failed',
  cancelled: 'cancelled',
};

/**
 * What a person sees of an order. The request wins wherever it has gone further than the order
 * knows, so a book that landed a second ago is never shown as still downloading.
 */
export function orderState(phase: OrderPhase, status: BookRequestStatus): EditionOrderState {
  switch (status) {
    case 'pending':
      return 'pending';
    case 'rejected':
    case 'cancelled':
      return 'cancelled';
    case 'available':
      return 'available';
    case 'needs_review':
      return 'needs_review';
    case 'importing':
      return 'importing';
    case 'downloading':
      return 'downloading';
    case 'grabbed':
      return phase === 'fetching' ? 'fetching' : 'downloading';
    default:
      // The request is open or failed, and whatever happens to it next is up to the order.
      return phase === 'idle' || phase === 'running' || phase === 'review' ? 'searching' : PHASE_STATE[phase];
  }
}

export function toOffer(order: EditionOrderRow, release: EditionOrderReleaseRow, others: number): EditionOffer {
  return {
    ...release.found,
    id: String(release.id),
    offeredAt: (order.offeredAt ?? release.createdAt).toISOString(),
    source: release.indexerName,
    match: release.match,
    others,
    compare: release.compare,
  };
}

export function toOrder(
  order: EditionOrderRow,
  progress: RequestProgress,
  viewerId: number,
  offer: { release: EditionOrderReleaseRow; others: number } | null,
): EditionOrder {
  const state = orderState(order.phase, progress.status);
  const joined = order.userId !== viewerId;
  const open = state !== 'available' && state !== 'failed' && state !== 'cancelled';
  return {
    requestId: order.requestId,
    joined,
    state,
    edition: { ...order.edition, requestId: open && !joined ? order.requestId : null, inLibraryBookId: progress.matchedBookId },
    // Whoever only joined sees that something was found, and not a question that is not theirs.
    offer: state === 'offered' && offer && !joined ? toOffer(order, offer.release, offer.others) : null,
    note: order.note,
    searchedAt: order.searchedAt?.toISOString() ?? null,
    nextSearchAt: state === 'waiting' ? (order.nextActionAt?.toISOString() ?? null) : null,
    progressPercent: state === 'downloading' ? progress.progressPercent : null,
    stalledSince: state === 'downloading' ? (progress.stalledSince?.toISOString() ?? null) : null,
    bookId: progress.matchedBookId,
    createdAt: order.createdAt.toISOString(),
    updatedAt: (progress.updatedAt > order.updatedAt ? progress.updatedAt : order.updatedAt).toISOString(),
  };
}
