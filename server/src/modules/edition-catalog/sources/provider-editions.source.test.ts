import { MetadataProviderKey, type MetadataCandidate } from '@bookorbit/types';
import { delay, from, merge, of, type Observable } from 'rxjs';

import type { MetadataFetchService, MetadataSearchEvent } from '../../metadata-fetch/metadata-fetch.service';
import { ProviderRegistry } from '../../metadata-fetch/provider-registry';
import type { MetadataProvider } from '../../metadata-fetch/providers/metadata-provider';
import type { ProviderConfigService } from '../../metadata-preferences/provider-config.service';
import { ProviderEditionsSource } from './provider-editions.source';

const { GOOGLE, GOODREADS, ITUNES, LIBROFM, AUDIBLE, COMICVINE } = MetadataProviderKey;

function makeSource(events: () => Observable<MetadataSearchEvent>, disabled: string[] = []) {
  const provider = (key: MetadataProviderKey, extra: Partial<MetadataProvider> = {}) =>
    ({ key, label: key, identifiable: false, ...extra }) as MetadataProvider;
  const registry = new ProviderRegistry([
    provider(GOOGLE),
    provider(GOODREADS),
    provider(ITUNES, { editionFollowsMedium: true }),
    provider(LIBROFM, { mediaKinds: ['audiobook'] }),
    provider(AUDIBLE, { mediaKinds: ['audiobook'] }),
    provider(COMICVINE, { mediaKinds: ['comic'] }),
    provider('home-shelf' as MetadataProviderKey, { label: 'Home shelf' }),
  ]);
  const config = { getConfig: () => Promise.resolve(Object.fromEntries(disabled.map((key) => [key, { enabled: false }]))) };
  const search = vi.fn(events);
  const source = new ProviderEditionsSource({ search } as unknown as MetadataFetchService, registry, config as unknown as ProviderConfigService);
  return { source, search };
}

const candidate = (overrides: Partial<MetadataCandidate>): MetadataSearchEvent => ({
  kind: 'candidate',
  candidate: { provider: GOOGLE, providerId: '1', title: 'Bleak House', ...overrides },
});
const run = (provider: MetadataProviderKey): MetadataSearchEvent => ({ kind: 'run', run: { provider, served: null, outboundRequests: 1 } });
const status = (provider: MetadataProviderKey): MetadataSearchEvent => ({ kind: 'status', status: { provider, outcome: 'failed' } });

describe('ProviderEditionsSource', () => {
  it('asks every enabled provider that knows ebooks', async () => {
    const { source, search } = makeSource(() => from([]), [GOODREADS]);
    await source.search('ebook', { title: 'bleak house', author: 'Charles Dickens' }, [ITUNES], 100);
    expect(search).toHaveBeenCalledWith(
      expect.objectContaining({
        title: 'bleak house',
        author: 'Charles Dickens',
        isAudiobook: false,
        mediaKind: 'ebook',
        includeAudiobookProviders: false,
      }),
      [GOOGLE, 'home-shelf'],
      expect.anything(),
    );
  });

  it('asks only those that can tell an audiobook for audiobooks', async () => {
    const { source, search } = makeSource(() => from([]));
    await source.search('audiobook', { title: 'bleak house' }, [AUDIBLE], 100);
    expect(search).toHaveBeenCalledWith(
      expect.objectContaining({ isAudiobook: true, includeAudiobookProviders: true }),
      [ITUNES, LIBROFM],
      expect.anything(),
    );
  });

  it('says who failed and who was too slow, and keeps what came before', async () => {
    const answered = from([candidate({}), run(GOOGLE), candidate({ provider: GOODREADS }), status(GOODREADS), run(GOODREADS)]);
    const { source } = makeSource(() => merge(answered, of(run(ITUNES)).pipe(delay(5_000))));
    const startedAt = Date.now();
    const answers = await source.search('ebook', { title: 'bleak house' }, [], 60);
    expect(Date.now() - startedAt).toBeLessThan(1_000);
    expect(answers.map(({ key, ok, found }) => [key, ok, found.length])).toEqual([
      [GOOGLE, true, 1],
      [GOODREADS, false, 1],
      [ITUNES, false, 0],
      ['home-shelf', false, 0],
    ]);
    expect(answers.map(({ label }) => label)).toEqual(['Google Books', 'Goodreads', 'iTunes', 'Home shelf']);
  });

  it('knows whose ratings are about the record itself, and drops another medium', async () => {
    const rated = { communityRating: 4, communityRatingCount: 9 };
    const { source } = makeSource(() =>
      from([
        candidate(rated),
        candidate({ provider: GOODREADS, ...rated }),
        candidate({ provider: 'home-shelf' as MetadataProviderKey, mediaKind: 'comic' }),
        run(GOOGLE),
        run(GOODREADS),
      ]),
    );
    const found = (await source.search('ebook', { title: 'bleak house' }, [ITUNES], 100)).flatMap((answer) => answer.found);
    expect(found.map(({ edition }) => [edition.provider, edition.ratingFor])).toEqual([
      [GOOGLE, 'edition'],
      [GOODREADS, 'book'],
    ]);
  });
});
