import { Logger } from '@nestjs/common';

import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { LibriVoxEditionsSource } from './librivox-editions.source';

vi.mock('../../metadata-fetch/fetch-with-throttle', () => ({ fetchWithThrottle: vi.fn() }));
const fetchMock = vi.mocked(fetchWithThrottle);

const readers = (...names: string[]) => names.map((display_name) => ({ readers: [{ display_name }] }));
const book = (overrides = {}) => ({
  id: '53',
  title: 'Bleak House',
  language: 'English',
  copyright_year: '1853',
  totaltimesecs: 156_619,
  url_iarchive: 'https://www.archive.org/details/bleak_house_cl_librivox',
  authors: [{ first_name: 'Charles', last_name: 'Dickens' }],
  sections: readers('Cynthia Lyons (1946-2011)', 'Cynthia Lyons (1946-2011)'),
  ...overrides,
});

function answers({ books, dates }: { books: () => Promise<Response>; dates?: () => Promise<Response> }) {
  fetchMock.mockImplementation((url) => {
    const isArchive = new URL(url).hostname === 'archive.org';
    return isArchive ? (dates ?? (() => Promise.reject(new Error('down'))))() : books();
  });
}
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status }));
const search = (title: string) => new LibriVoxEditionsSource().search(title, 2000);

describe('LibriVoxEditionsSource', () => {
  beforeEach(() => {
    fetchMock.mockReset();
    vi.spyOn(Logger.prototype, 'log').mockImplementation(() => undefined);
    vi.spyOn(Logger.prototype, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => vi.restoreAllMocks());

  it('lists each finished recording with its reader, its length and the day it came out', async () => {
    answers({
      books: () =>
        json({
          books: [
            book(),
            book({
              id: '6082',
              title: 'Bleak House (version 3)',
              totaltimesecs: 141_890,
              url_iarchive: 'https://archive.org/details/bleak_house_1203_librivox',
              sections: readers('Mil Nicholson'),
            }),
            book({ id: '22397', title: 'Bleak House (Version #)', totaltimesecs: 0, url_iarchive: '' }),
          ],
        }),
      dates: () => json({ response: { docs: [{ identifier: 'bleak_house_1203_librivox', date: '2012-03-27T00:00:00Z' }] } }),
    });

    const { ok, found } = await search('Bleak House');

    expect(ok).toBe(true);
    expect(found.map(({ edition }) => edition)).toEqual([
      expect.objectContaining({
        key: 'librivox:53',
        providerLabel: 'LibriVox',
        title: 'Bleak House',
        authors: ['Charles Dickens'],
        narrators: ['Cynthia Lyons'],
        publisher: 'LibriVox',
        language: 'en',
        recording: 'unabridged',
        durationSeconds: 156_619,
        // Not 1853, which is the year of the text.
        publishedYear: null,
        rating: null,
        coverUrl: 'https://archive.org/services/img/bleak_house_cl_librivox',
      }),
      expect.objectContaining({
        title: 'Bleak House',
        narrators: ['Mil Nicholson'],
        durationSeconds: 141_890,
        publishedYear: 2012,
        publishedDate: '2012-03-27',
      }),
    ]);
  });

  it('asks for the start of the title without its article and gives it back in full', async () => {
    answers({
      books: () =>
        json({ books: [book({ title: 'Count of Monte Cristo (Version 4 Dramatic Reading)', sections: readers('A', 'B', 'C', 'D', 'E', 'F') })] }),
    });
    const { found } = await search('The Count of Monte Cristo (Classic Tales Edition)');
    expect(new URL(fetchMock.mock.calls[0][0]).searchParams.get('title')).toBe('^Count of Monte Cristo');
    expect(found[0].edition).toMatchObject({ title: 'The Count of Monte Cristo', recording: 'dramatized', narrators: ['Various readers'] });
  });

  it('names up to five readers', async () => {
    answers({ books: () => json({ books: [book({ sections: readers('A', 'B', 'C', 'B', 'D', 'E') })] }) });
    expect((await search('Bleak House')).found[0].edition.narrators).toEqual(['A', 'B', 'C', 'D', 'E']);
  });

  it('knows "no such book" from "no answer"', async () => {
    answers({ books: () => json({ error: 'Audiobooks could not be found' }, 404) });
    await expect(search('Project Hail Mary')).resolves.toEqual({ key: 'librivox', label: 'LibriVox', ok: true, found: [] });
    answers({ books: () => json({}, 500) });
    await expect(search('Bleak House')).resolves.toMatchObject({ ok: false, found: [] });
    answers({ books: () => Promise.reject(new DOMException('aborted', 'TimeoutError')) });
    await expect(search('Bleak House')).resolves.toMatchObject({ ok: false, found: [] });
  });
});
