const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;

/** A source that did not answer is asked again soon, but not forever: it may be down for days. */
const BROKEN_SEARCH_DELAY_MS = 10 * MINUTE_MS;
const MAX_BROKEN_SEARCHES = 6;
/** New posts appear over days, so the longer nothing is there, the less there is to gain from looking. */
const EMPTY_SEARCH_DELAYS_MS = [1 * HOUR_MS, 3 * HOUR_MS, 6 * HOUR_MS];
const LATER_SEARCH_DELAY_MS = 12 * HOUR_MS;

/** What to wait before a release that could not be fetched for a passing reason is tried again. */
const FETCH_RETRY_DELAYS_MS = [1 * MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS];

export interface SearchCounts {
  emptySearches: number;
  brokenSearches: number;
}

/** When to look again after a search that found nothing, and what to remember of it. */
export function afterEmptySearch({ emptySearches, brokenSearches }: SearchCounts, sourceFailed: boolean, now: Date): SearchCounts & { nextAt: Date } {
  if (sourceFailed && brokenSearches < MAX_BROKEN_SEARCHES) {
    return { emptySearches, brokenSearches: brokenSearches + 1, nextAt: new Date(now.getTime() + BROKEN_SEARCH_DELAY_MS) };
  }
  const delay = EMPTY_SEARCH_DELAYS_MS[emptySearches] ?? LATER_SEARCH_DELAY_MS;
  return {
    emptySearches: emptySearches + 1,
    // Kept while the source stays silent, or a dead one would be asked every ten minutes for weeks.
    brokenSearches: sourceFailed ? brokenSearches : 0,
    nextAt: new Date(now.getTime() + delay),
  };
}

/** Null when the release has been tried often enough. */
export function nextFetchAt(failedTries: number, now: Date): Date | null {
  const delay = FETCH_RETRY_DELAYS_MS[failedTries];
  return delay === undefined ? null : new Date(now.getTime() + delay);
}

/** After the quick tries, for a download client that is down or not set up: hourly at first, then less and less often. */
export function nextClientTryAt(failedTries: number, now: Date): Date {
  const doublings = Math.max(0, failedTries - FETCH_RETRY_DELAYS_MS.length);
  return new Date(now.getTime() + Math.min(HOUR_MS * 2 ** Math.min(doublings, 10), LATER_SEARCH_DELAY_MS));
}
