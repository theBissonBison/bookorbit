import { afterEmptySearch, nextClientTryAt, nextFetchAt, type SearchCounts } from './search-schedule';

const NOW = new Date('2026-01-01T00:00:00Z');
const minutesUntil = (date: Date): number => (date.getTime() - NOW.getTime()) / 60_000;

function delays(outcomes: boolean[]): number[] {
  let counts: SearchCounts = { emptySearches: 0, brokenSearches: 0 };
  return outcomes.map((sourceFailed) => {
    const { nextAt, ...next } = afterEmptySearch(counts, sourceFailed, NOW);
    counts = next;
    return minutesUntil(nextAt);
  });
}

it('looks again after 1, 3, 6 and then every 12 hours', () => {
  expect(delays([false, false, false, false, false])).toEqual([60, 180, 360, 720, 720]);
});

it('asks a silent source every ten minutes, six times and no more', () => {
  expect(delays(Array.from({ length: 9 }, () => true))).toEqual([10, 10, 10, 10, 10, 10, 60, 180, 360]);
});

it('is patient with a source again once it has answered', () => {
  expect(delays([true, false, true, true])).toEqual([10, 60, 10, 10]);
});

it('tries a release again after 1, 5 and 15 minutes and then gives it up', () => {
  expect([0, 1, 2].map((tries) => minutesUntil(nextFetchAt(tries, NOW)!))).toEqual([1, 5, 15]);
  expect(nextFetchAt(3, NOW)).toBeNull();
});

it('keeps trying a download client that is down, less and less often', () => {
  expect([3, 4, 5, 6, 7, 50].map((tries) => minutesUntil(nextClientTryAt(tries, NOW)))).toEqual([60, 120, 240, 480, 720, 720]);
});
