import { Logger } from '@nestjs/common';

import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { readSearchText } from '../lib/edition-match';
import { OpenLibraryEditionsSource } from './open-library-editions.source';

vi.mock('../../metadata-fetch/fetch-with-throttle', () => ({ fetchWithThrottle: vi.fn() }));
const fetchMock = vi.mocked(fetchWithThrottle);

const SEARCH = readSearchText('bleak house dickens');
const WORK = {
  key: '/works/OL1W',
  title: 'Bleak House',
  author_name: ['Charles Dickens'],
  first_publish_year: 1850,
  edition_count: 418,
  ratings_average: 3.8333,
  ratings_count: 18,
};
let isbn = 0;
const entry = (overrides = {}) => {
  isbn += 1;
  return {
    key: `/books/OL${isbn}M`,
    title: 'Bleak House :',
    publishers: ['Penguin'],
    publish_date: 'May 2011',
    languages: [{ key: '/languages/eng' }],
    ...overrides,
  };
};

function answers(replies: Record<string, unknown>) {
  fetchMock.mockImplementation((url) => {
    const path = Object.keys(replies).find((key) => String(url).includes(key));
    return path ? Promise.resolve(new Response(JSON.stringify(replies[path]))) : Promise.reject(new TypeError('fetch failed'));
  });
}

async function list(entries: unknown[], languages = ['en']) {
  answers({ '/search.json': { docs: [WORK] }, '/works/OL1W/editions.json': { entries } });
  const source = new OpenLibraryEditionsSource();
  const { works } = await source.findWorks(SEARCH, 1000);
  const { found } = await source.listEditions(SEARCH, [works], languages, 1000);
  return found.map(({ edition }) => edition);
}

describe('OpenLibraryEditionsSource', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.spyOn(Logger.prototype, 'log').mockImplementation(() => undefined);
    vi.spyOn(Logger.prototype, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => vi.restoreAllMocks());

  it('finds the works for a free text and for an ISBN', async () => {
    answers({ '/search.json': { docs: [WORK, { key: '/evil/../path', title: 'x' }] } });
    const source = new OpenLibraryEditionsSource();
    const { ok, works } = await source.findWorks(SEARCH, 1000);
    expect(ok).toBe(true);
    expect(works).toEqual([
      {
        key: '/works/OL1W',
        editionCount: 418,
        book: expect.objectContaining({ title: 'Bleak House', rating: 3.83, ratingCount: 18, ratingFor: 'book' }),
      },
    ]);
    await source.findWorks(readSearchText('978-0-14-303761-3'), 1000);
    expect(new URL(fetchMock.mock.calls[1][0]).searchParams.get('q')).toBe('isbn:9780143037613');
  });

  it('describes an edition with publisher, year, language, pages and ISBN', async () => {
    const [edition] = await list([entry({ isbn_10: ['0143037617'], number_of_pages: 1017, covers: [-1, 12] })]);
    expect(edition).toMatchObject({
      provider: 'openLibrary',
      providerLabel: 'Open Library',
      kind: 'ebook',
      title: 'Bleak House',
      authors: ['Charles Dickens'],
      publisher: 'Penguin',
      publishedYear: 2011,
      language: 'en',
      isbn13: '9780143037613',
      pageCount: 1017,
      coverUrl: 'https://covers.openlibrary.org/b/id/12-L.jpg',
      ratingFor: 'book',
    });
  });

  it('leaves out what can not be read or told apart', async () => {
    const editions = await list([
      entry({ physical_format: 'Audio CD' }),
      entry({ publishers: ['Audible Studios'] }),
      entry({ title: 'Bleak House (Large Print, Annotated)' }),
      entry({ publishers: undefined }),
      entry({ publish_date: undefined }),
      entry({ title: 'Works of Charles Dickens', subtitle: 'Bleak House' }),
      entry({ title: 'Casa desolata', languages: [{ key: '/languages/ita' }] }),
    ]);
    expect(editions.map(({ title }) => title)).toEqual(['Casa desolata']);
  });

  it('chooses known houses before print on demand, two of each at most, and few in other languages', async () => {
    const editions = await list([
      entry({ publishers: ['Palala Press'], publish_date: '2018' }),
      ...['2001', '2002', '2003'].map((publish_date) => entry({ publish_date })),
      ...Array.from({ length: 12 }, (_, index) =>
        entry({ publishers: [`Verlag ${index}`], title: 'Bleakhaus', languages: [{ key: '/languages/ger' }] }),
      ),
    ]);
    const english = editions.filter(({ language }) => language === 'en');
    expect(english.map(({ publisher, publishedYear }) => `${publisher} ${publishedYear}`)).toEqual([
      'Penguin 2003',
      'Penguin 2002',
      'Palala Press 2018',
    ]);
    expect(editions.length - english.length).toBe(6);
  });

  it('reports a failure and keeps the editions of the works that did answer', async () => {
    answers({ '/works/OL1W/editions.json': { entries: [entry()] } });
    const source = new OpenLibraryEditionsSource();
    await expect(source.findWorks(SEARCH, 1000)).resolves.toEqual({ ok: false, works: [] });

    answers({ '/search.json': { docs: [WORK, { ...WORK, key: '/works/OL2W' }] }, '/works/OL1W/editions.json': { entries: [entry()] } });
    const { works } = await source.findWorks(SEARCH, 1000);
    const { ok, found } = await source.listEditions(SEARCH, [works], ['en'], 1000);
    expect(ok).toBe(false);
    expect(found).toHaveLength(1);
  });
});
