import { Logger } from '@nestjs/common';
import { MetadataProviderKey } from '@bookorbit/types';

import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { ProviderThrottleError } from '../../metadata-fetch/provider-throttle.error';
import { ProviderThrottleTracker } from '../../metadata-fetch/provider-throttle.tracker';
import type { ProviderConfigService } from '../../metadata-preferences/provider-config.service';
import { AudibleEditionsSource } from './audible-editions.source';

vi.mock('../../metadata-fetch/fetch-with-throttle', () => ({ fetchWithThrottle: vi.fn() }));
const fetchMock = vi.mocked(fetchWithThrottle);

/** Cut down from what the catalogue answers for "bleak house dickens". */
const NAXOS = {
  asin: 'B002V9ZCT2',
  title: 'Bleak House',
  authors: [{ name: 'Charles Dickens' }],
  narrators: [{ name: 'Sean Barrett' }, { name: 'Teresa Gallagher' }],
  publisher_name: 'Naxos AudioBooks',
  release_date: '2010-12-26',
  language: 'english',
  runtime_length_min: 2114,
  format_type: 'unabridged',
  content_type: 'Product',
  content_delivery_type: 'MultiPartBook',
  product_images: { 500: 'https://m.media-amazon.com/images/I/61831w3AqfL._SL500_.jpg' },
  publisher_summary: '<p>A complex plot of love and inheritance.</p>',
  rating: { overall_distribution: { average_rating: 4.617757712565839, num_ratings: 1329 } },
};
const ORIGINAL_2024 = {
  ...NAXOS,
  asin: 'B0DFZ53MV3',
  authors: [{ name: 'Charles Dickens' }, { name: 'Marty Ross' }],
  narrators: [{ name: 'Thandiwe Newton' }, { name: 'Miriam Margolyes' }],
  publisher_name: 'Audible Originals',
  release_date: '2024-09-26',
  runtime_length_min: 461,
  format_type: 'original_recording',
  rating: { overall_distribution: { average_rating: 0, num_ratings: 0 } },
};
const PODCAST = { asin: 'B0HXR3WFN4', title: 'Bleak House (Part 1 of 4)', content_type: 'Podcast', content_delivery_type: 'PodcastEpisode' };

function makeSource({ audibleUrl, domain = 'com' }: { audibleUrl?: string; domain?: string } = {}) {
  const tracker = new ProviderThrottleTracker();
  const config = { getConfig: () => Promise.resolve({ audible: { enabled: false, domain } }) } as unknown as ProviderConfigService;
  return { tracker, source: new AudibleEditionsSource(config, tracker, { audibleUrl }) };
}

const answer = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status }));
const requested = () => new URL(fetchMock.mock.calls[0][0]);
const shopOf = (url: string | URL) => new URL(url).hostname.replace('api.audible.', '');
/** Each shop answers with its own products, or fails. */
const shops = (listed: Record<string, object[] | Error>) =>
  fetchMock.mockImplementation((url) => {
    const products = listed[shopOf(url)] ?? [];
    return products instanceof Error ? Promise.reject(products) : answer({ products });
  });

describe('AudibleEditionsSource', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.spyOn(Logger.prototype, 'log').mockImplementation(() => undefined);
    vi.spyOn(Logger.prototype, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => vi.restoreAllMocks());

  it('tells the versions of a book apart', async () => {
    shops({ com: [NAXOS, ORIGINAL_2024, PODCAST] });
    const { ok, found } = await makeSource().source.search('bleak house dickens', 1000);

    expect(ok).toBe(true);
    expect(found.map(({ edition }) => edition)).toEqual([
      expect.objectContaining({
        key: 'audible:B002V9ZCT2',
        asin: 'B002V9ZCT2',
        narrators: ['Sean Barrett', 'Teresa Gallagher'],
        publisher: 'Naxos AudioBooks',
        publishedDate: '2010-12-26',
        publishedYear: 2010,
        language: 'en',
        recording: 'unabridged',
        durationSeconds: 126_840,
        description: 'A complex plot of love and inheritance.',
        rating: 4.62,
        ratingCount: 1329,
        ratingFor: 'edition',
      }),
      expect.objectContaining({
        asin: 'B0DFZ53MV3',
        publisher: 'Audible Originals',
        publishedYear: 2024,
        recording: 'dramatized',
        durationSeconds: 27_660,
        rating: null,
        ratingCount: null,
      }),
    ]);
  });

  it('asks the shop this server is set to for fifty products, although that provider is switched off', async () => {
    shops({});
    await expect(makeSource({ domain: 'de' }).source.search('bleak house', 1000)).resolves.toMatchObject({ ok: true, found: [] });
    expect(requested().origin).toBe('https://api.audible.de');
    expect(requested().searchParams.get('num_results')).toBe('50');
    expect(requested().searchParams.get('keywords')).toBe('bleak house');
  });

  it('asks a stand-in where one is configured', async () => {
    fetchMock.mockReturnValue(answer({ products: [] }));
    await makeSource({ audibleUrl: 'http://127.0.0.1:9000' }).source.search('bleak house', 1000);
    expect(requested().href).toMatch(/^http:\/\/127\.0\.0\.1:9000\/1\.0\/catalog\/products\?/);
  });

  it.each([
    ['an error status', () => answer({}, 503)],
    ['an answer of another shape', () => answer({ message: 'hello' })],
    ['a network fault', () => Promise.reject(new TypeError('fetch failed'))],
  ])('reports %s as no answer', async (_case, reply) => {
    fetchMock.mockImplementation(reply);
    await expect(makeSource().source.search('bleak house', 1000)).resolves.toEqual({ key: 'audible', label: 'Audible', ok: false, found: [] });
  });

  it('leaves Audible alone while it is throttled', async () => {
    fetchMock.mockRejectedValue(new ProviderThrottleError(120));
    const { source, tracker } = makeSource();
    await source.search('bleak house', 1000);
    expect(tracker.isThrottled(MetadataProviderKey.AUDIBLE)).toBe(true);
    await expect(source.search('bleak house', 1000)).resolves.toMatchObject({ ok: false });
    expect(fetchMock).toHaveBeenCalledTimes(11);
  });

  it('asks every shop, and adds what only the others sell', async () => {
    const same = { ...NAXOS, asin: 'B0UKSAME00', publisher_name: 'Naxos UK', runtime_length_min: 2110 };
    const ukOnly = { ...NAXOS, asin: 'B0UKONLY00', narrators: [{ name: 'Paul Scofield' }], runtime_length_min: 182, format_type: 'abridged' };
    shops({ com: [{ ...NAXOS, runtime_length_min: undefined }], 'co.uk': [same, ukOnly], 'com.au': [ukOnly], de: [PODCAST] });
    const { ok, found } = await makeSource().source.search('bleak house', 1000);

    expect(ok).toBe(true);
    expect(fetchMock.mock.calls.map(([url]) => shopOf(url)).sort()).toEqual(
      ['ca', 'co.jp', 'co.uk', 'com', 'com.au', 'com.br', 'de', 'es', 'fr', 'in', 'it'].sort(),
    );
    // The running time the first shop leaves out comes from the second.
    expect(found.map(({ edition }) => [edition.asin, edition.providerLabel, edition.publisher, edition.durationSeconds])).toEqual([
      ['B002V9ZCT2', 'Audible', 'Naxos AudioBooks', 126_600],
      ['B0UKONLY00', 'Audible UK', 'Naxos AudioBooks', 10_920],
    ]);
  });

  it('goes on with the other shops when the first one does not answer', async () => {
    shops({ com: new TypeError('fetch failed'), 'co.uk': [NAXOS] });
    const { ok, found } = await makeSource().source.search('bleak house', 1000);
    expect(ok).toBe(true);
    expect(found.map(({ edition }) => edition.providerLabel)).toEqual(['Audible UK']);
  });

  it('lets one throttled shop rest and asks the rest', async () => {
    shops({ 'co.uk': new ProviderThrottleError(120), com: [NAXOS] });
    const { source, tracker } = makeSource();
    await source.search('bleak house', 1000);
    expect(tracker.isThrottled(MetadataProviderKey.AUDIBLE)).toBe(false);
    fetchMock.mockClear();
    await expect(source.search('bleak house', 1000)).resolves.toMatchObject({ ok: true });
    expect(fetchMock.mock.calls.map(([url]) => shopOf(url))).not.toContain('co.uk');
    expect(fetchMock).toHaveBeenCalledTimes(10);
  });

  it('asks only the first shop when the question is which book is meant', async () => {
    shops({ com: [NAXOS] });
    await makeSource().source.search('bleak house', 1000, { homeOnly: true });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
