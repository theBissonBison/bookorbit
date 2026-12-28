import { Logger } from '@nestjs/common';
import { MetadataProviderKey, type BookRequestAvailabilityQuery } from '@bookorbit/types';

import type { RequestUser } from '../../common/types/request-user';
import { EditionCatalogService, type EditionSearch } from './edition-catalog.service';
import type { FoundEdition, SourceAnswer } from './lib/edition-draft';
import { anEdition, found } from './lib/test-editions';
import type { FoundWork } from './sources/open-library-editions.source';

const USER = { id: 5 } as RequestUser;
const AUDIO: EditionSearch = { query: 'bleak house dickens', kind: 'audiobook', locale: 'en' };
const EBOOK: EditionSearch = { ...AUDIO, kind: 'ebook' };

const answer = (key: string, entries: FoundEdition[] = [], ok = true): SourceAnswer => ({ key, label: key, ok, found: entries });
const nothingKnown = (queries: BookRequestAvailabilityQuery[]) =>
  Promise.resolve(
    queries.map(() => ({
      ownedBookId: null as number | null,
      existingRequestId: null as number | null,
      existingRequestStatus: null,
      alreadySubscribed: false,
    })),
  );

function make({ openLibrary = true, domain = 'com' } = {}) {
  const audible = {
    search: vi.fn(() =>
      Promise.resolve(
        answer('audible', [found({ providerId: 'vance', narrators: ['Simon Vance'], rating: 4.6, ratingCount: 1322, ratingFor: 'edition' })]),
      ),
    ),
  };
  const librivox = {
    search: vi.fn(() => Promise.resolve(answer('librivox', [found({ provider: 'librivox', providerId: 'lyons', narrators: ['Cynthia Lyons'] })]))),
  };
  const shelf = {
    findWorks: vi.fn(() => Promise.resolve({ ok: true, works: [] as FoundWork[] })),
    listEditions: vi.fn(() => Promise.resolve({ ok: true, found: [] as FoundEdition[] })),
  };
  const providers = { search: vi.fn(() => Promise.resolve([] as SourceAnswer[])) };
  const config = { getConfig: vi.fn(() => Promise.resolve({ openLibrary: { enabled: openLibrary }, audible: { enabled: false, domain } })) };
  const requests = { checkAvailability: vi.fn(nothingKnown) };
  const service = new EditionCatalogService(
    ...([audible, librivox, shelf, providers, config, requests] as unknown as ConstructorParameters<typeof EditionCatalogService>),
  );
  return { service, audible, librivox, shelf, providers, requests };
}

const ids = (result: { editions: Array<{ providerId: string }> }) => result.editions.map(({ providerId }) => providerId);

describe('EditionCatalogService', () => {
  beforeEach(() => void vi.spyOn(Logger.prototype, 'log').mockImplementation(() => undefined));
  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  describe('audiobooks', () => {
    it('adds LibriVox and the other providers, asked for the book that Audible recognised', async () => {
      const { service, librivox, providers } = make();
      providers.search.mockResolvedValue([
        answer('librofm', [found({ provider: 'librofm', providerId: 'nicholson', narrators: ['Mil Nicholson'] })]),
      ]);

      const result = await service.search(AUDIO, USER);

      expect(librivox.search).toHaveBeenCalledWith('Bleak House', expect.any(Number));
      expect(providers.search).toHaveBeenCalledWith(
        'audiobook',
        { title: 'bleak house', author: 'Charles Dickens' },
        [MetadataProviderKey.AUDIBLE, MetadataProviderKey.AUDNEXUS],
        expect.any(Number),
      );
      expect(result).toMatchObject({ kind: 'audiobook', query: 'bleak house dickens' });
      expect(ids(result)[0]).toBe('vance');
      expect(ids(result).sort()).toEqual(['lyons', 'nicholson', 'vance']);
      expect(result.sources).toEqual([
        { key: 'audible', label: 'audible', ok: true, count: 1 },
        { key: 'librivox', label: 'librivox', ok: true, count: 1 },
        { key: 'librofm', label: 'librofm', ok: true, count: 1 },
      ]);
    });

    it('answers without Audible, and without LibriVox', async () => {
      const { service, audible, librivox, providers } = make();
      audible.search.mockResolvedValue(answer('audible', [], false));
      providers.search.mockResolvedValue([answer('itunes', [found({ provider: 'itunes', providerId: 'apple' })])]);
      librivox.search.mockResolvedValue(answer('librivox', [], false));

      const result = await service.search(AUDIO, USER);

      expect(providers.search).toHaveBeenCalledWith('audiobook', { title: 'bleak house dickens' }, [MetadataProviderKey.AUDIBLE], expect.any(Number));
      expect(librivox.search).toHaveBeenCalledWith('Bleak House', expect.any(Number));
      expect(ids(result)).toEqual(['apple']);
      expect(result.sources.map(({ key, ok }) => [key, ok])).toEqual([
        ['audible', false],
        ['librivox', false],
        ['itunes', true],
      ]);
    });

    it('never plans for more than its time', async () => {
      vi.useFakeTimers();
      const { service, audible, librivox, providers } = make();
      const slow = (reply: SourceAnswer) => (_query: unknown, budget: number) => new Promise((resolve) => setTimeout(() => resolve(reply), budget));
      audible.search.mockImplementation(slow(answer('audible', [], false)) as never);
      librivox.search.mockImplementation(slow(answer('librivox', [], false)) as never);
      providers.search.mockImplementation(
        ((_kind: unknown, _params: unknown, _skip: unknown, budget: number) =>
          new Promise((resolve) => setTimeout(() => resolve([]), budget))) as never,
      );
      const startedAt = Date.now();
      const search = service.search(AUDIO, USER);
      await vi.runAllTimersAsync();
      await search;
      expect(Date.now() - startedAt).toBeLessThanOrEqual(10_000);
    });
  });

  describe('ebooks', () => {
    const work = (key: string, facts: Parameters<typeof anEdition>[0] = {}, editionCount = 10): FoundWork => ({
      key,
      editionCount,
      book: anEdition({ kind: 'ebook', providerId: key, ...facts }),
    });

    it('lists the editions of the typed book from every work it is filed under', async () => {
      const { service, shelf, providers, librivox } = make();
      const works = [work('W1'), work('W2', { title: 'Hard Times' }), work('W3', { title: 'Bleak House (2/2)' })];
      shelf.findWorks.mockResolvedValue({ ok: true, works });
      shelf.listEditions.mockResolvedValue({
        ok: true,
        found: [found({ kind: 'ebook', provider: 'openLibrary', providerId: 'penguin', publisher: 'Penguin' }, true)],
      });
      providers.search.mockResolvedValue([
        answer('goodreads', [
          found({ kind: 'ebook', provider: 'goodreads', providerId: 'g1', publisher: 'Vintage', rating: 4, ratingCount: 117_790, ratingFor: 'book' }),
        ]),
      ]);

      const result = await service.search(EBOOK, USER);

      expect(shelf.listEditions).toHaveBeenCalledWith(expect.anything(), [[works[0], works[2]]], ['en'], expect.any(Number));
      expect(providers.search).toHaveBeenCalledWith(
        'ebook',
        { title: 'bleak house', author: 'Charles Dickens' },
        [MetadataProviderKey.OPEN_LIBRARY],
        expect.any(Number),
      );
      expect(librivox.search).not.toHaveBeenCalled();
      expect(ids(result)).toEqual(['g1', 'penguin']);
      expect(result.editions[1]).toMatchObject({ rating: 4, ratingCount: 117_790, ratingFor: 'book' });
      expect(result.sources.map(({ key }) => key)).toEqual(['openLibrary', 'goodreads']);
    });

    it('lists several books when only the author was typed', async () => {
      const { service, shelf } = make();
      shelf.findWorks.mockResolvedValue({ ok: true, works: ['Hard Times', 'Bleak House', 'Little Dorrit'].map((title) => work(title, { title })) });
      await service.search({ ...EBOOK, query: 'charles dickens' }, USER);
      expect((shelf.listEditions.mock.calls as unknown[][])[0][1]).toHaveLength(3);
    });

    it('learns title and author from Open Library when Audible does not know the book', async () => {
      const { service, audible, shelf, providers } = make();
      audible.search.mockResolvedValue(answer('audible', [], false));
      shelf.findWorks.mockResolvedValue({ ok: true, works: [work('W1')] });
      await service.search(EBOOK, USER);
      expect((providers.search.mock.calls as unknown[][])[0][1]).toEqual({ title: 'bleak house', author: 'Charles Dickens' });
    });

    it('passes an ISBN on and lists the editions of the book that has it', async () => {
      const { service, audible, shelf, providers } = make();
      shelf.findWorks.mockResolvedValue({ ok: true, works: [work('W1')] });
      await service.search({ ...EBOOK, query: '978-0-14-303761-3' }, USER);
      expect(audible.search).not.toHaveBeenCalled();
      expect((providers.search.mock.calls as unknown[][])[0][1]).toEqual({ isbn: '9780143037613' });
      expect(shelf.listEditions).toHaveBeenCalled();
    });

    it('does without Open Library where it is switched off or down', async () => {
      const off = make({ openLibrary: false });
      await expect(off.service.search(EBOOK, USER)).resolves.toMatchObject({ editions: [], sources: [] });
      expect(off.shelf.findWorks).not.toHaveBeenCalled();

      const down = make();
      down.shelf.findWorks.mockResolvedValue({ ok: false, works: [] });
      await expect(down.service.search(EBOOK, USER)).resolves.toMatchObject({ sources: [{ key: 'openLibrary', ok: false }] });
    });

    it('does not fill the list with records nobody can tell apart', async () => {
      const { service, providers } = make();
      const apple = Array.from({ length: 9 }, (_, index) => found({ kind: 'ebook', provider: 'itunes', publishedYear: 2000 + index }));
      providers.search.mockResolvedValue([answer('itunes', apple)]);
      expect((await service.search(EBOOK, USER)).editions).toHaveLength(5);
    });
  });

  describe('what the user already has', () => {
    it('marks a book in the library and an own order, by the title of the work as well', async () => {
      const { service, audible, librivox, requests } = make();
      audible.search.mockResolvedValue(answer('audible', [found({ providerId: 'page', title: 'Bleak House (AmazonClassics Edition)' })]));
      librivox.search.mockResolvedValue(answer('librivox'));
      requests.checkAvailability.mockImplementation(async (queries) =>
        (await nothingKnown(queries)).map((state, index) =>
          queries[index].title === 'Bleak House' ? { ...state, ownedBookId: 41, existingRequestId: 7, alreadySubscribed: true } : state,
        ),
      );
      const { editions } = await service.search(AUDIO, USER);
      expect(editions).toEqual([expect.objectContaining({ title: 'Bleak House (AmazonClassics Edition)', inLibraryBookId: 41, requestId: 7 })]);
      expect(requests.checkAvailability).toHaveBeenCalledWith(
        expect.arrayContaining([expect.objectContaining({ title: 'Bleak House', author: 'Charles Dickens', mediaKind: 'audiobook' })]),
        USER,
      );
    });

    it('does not tell of the order of somebody else', async () => {
      const { service, requests } = make();
      requests.checkAvailability.mockImplementation(async (queries) =>
        (await nothingKnown(queries)).map((state) => ({ ...state, existingRequestId: 7, alreadySubscribed: false })),
      );
      const { editions } = await service.search(AUDIO, USER);
      expect(editions.every(({ requestId }) => requestId === null)).toBe(true);
    });
  });

  describe('cache', () => {
    it('asks once for the same book, also for two at once, but looks up each user', async () => {
      const { service, audible, requests } = make();
      await Promise.all([service.search(AUDIO, USER), service.search({ ...AUDIO, query: 'Bleak House  DICKENS' }, { id: 6 } as RequestUser)]);
      await service.search(AUDIO, USER);
      expect(audible.search).toHaveBeenCalledTimes(1);
      expect(requests.checkAvailability).toHaveBeenCalledTimes(3);
    });

    it('asks again for another kind, another language and after a few minutes', async () => {
      vi.useFakeTimers();
      const { service, audible, librivox } = make();
      await service.search(AUDIO, USER);
      await service.search(EBOOK, USER);
      expect(librivox.search).toHaveBeenCalledTimes(1);
      await service.search({ ...AUDIO, locale: 'de' }, USER);
      expect(librivox.search).toHaveBeenCalledTimes(2);
      vi.advanceTimersByTime(4 * 60_000);
      await service.search(AUDIO, USER);
      expect(librivox.search).toHaveBeenCalledTimes(2);
      vi.advanceTimersByTime(2 * 60_000);
      await service.search(AUDIO, USER);
      expect(librivox.search).toHaveBeenCalledTimes(3);
      expect(audible.search).toHaveBeenCalledTimes(4);
    });

    it('keeps an incomplete answer for a minute and an empty one not at all', async () => {
      vi.useFakeTimers();
      const { service, audible, librivox } = make();
      librivox.search.mockResolvedValue(answer('librivox', [], false));
      await service.search(AUDIO, USER);
      vi.advanceTimersByTime(50_000);
      await service.search(AUDIO, USER);
      expect(audible.search).toHaveBeenCalledTimes(1);
      vi.advanceTimersByTime(20_000);
      audible.search.mockResolvedValue(answer('audible'));
      await service.search(AUDIO, USER);
      await service.search(AUDIO, USER);
      expect(audible.search).toHaveBeenCalledTimes(3);
    });
  });

  it('takes the language of the shop this server is set to for one’s own too', async () => {
    const { service, audible, librivox } = make({ domain: 'co.jp' });
    librivox.search.mockResolvedValue(answer('librivox'));
    audible.search.mockResolvedValue(
      answer(
        'audible',
        ['fr', 'ja', 'en'].map((language) =>
          found({ providerId: language, language, ...(language === 'fr' ? { rating: 5, ratingCount: 900 } : {}) }),
        ),
      ),
    );
    expect(ids(await service.search(AUDIO, USER)).at(-1)).toBe('fr');
  });
});
