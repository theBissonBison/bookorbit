import { MetadataProviderKey, type MetadataCandidate } from '@bookorbit/types';

import { draftFromCandidate, editionDraft, languageCode, type EditionFacts } from './edition-draft';

const facts = (overrides: Partial<EditionFacts> = {}): EditionFacts => ({
  provider: 'audible',
  providerLabel: 'Audible',
  providerId: 'B1',
  kind: 'audiobook',
  title: 'Bleak House',
  ...overrides,
});

describe('editionDraft', () => {
  it('states every field, with null for what is not known', () => {
    expect(editionDraft(facts())).toEqual({
      key: 'audible:B1',
      provider: 'audible',
      providerLabel: 'Audible',
      providerId: 'B1',
      kind: 'audiobook',
      title: 'Bleak House',
      subtitle: null,
      authors: [],
      narrators: [],
      publisher: null,
      publishedYear: null,
      publishedDate: null,
      language: null,
      recording: null,
      computerVoice: false,
      durationSeconds: null,
      pageCount: null,
      isbn13: null,
      asin: null,
      seriesName: null,
      seriesIndex: null,
      coverUrl: null,
      description: null,
      rating: null,
      ratingCount: null,
      ratingFor: null,
    });
  });

  it('refuses a record without a title or an id', () => {
    expect(editionDraft(facts({ title: '  ' }))).toBeNull();
    expect(editionDraft(facts({ providerId: '' }))).toBeNull();
  });

  it('treats a rating nobody gave as none', () => {
    const none = { rating: null, ratingCount: null, ratingFor: null };
    expect(editionDraft(facts({ rating: 0, ratingCount: 0, ratingFor: 'edition' }))).toMatchObject(none);
    expect(editionDraft(facts({ rating: 4.5, ratingCount: 0, ratingFor: 'edition' }))).toMatchObject(none);
    expect(editionDraft(facts({ rating: 4.617757, ratingCount: 1329, ratingFor: 'edition' }))).toMatchObject({
      rating: 4.62,
      ratingCount: 1329,
      ratingFor: 'edition',
    });
  });

  it('knows a day from a year that is written as one, and drops dates far ahead', () => {
    expect(editionDraft(facts({ publishedDate: '2024-09-26' }))).toMatchObject({ publishedYear: 2024, publishedDate: '2024-09-26' });
    expect(editionDraft(facts({ publishedDate: '2006-01-01' }))).toMatchObject({ publishedYear: 2006, publishedDate: null });
    expect(editionDraft(facts({ publishedDate: '2200-01-01' }))).toMatchObject({ publishedYear: null, publishedDate: null });
    expect(editionDraft(facts({ publishedDate: 'soon' }))).toMatchObject({ publishedYear: null, publishedDate: null });
  });

  it('keeps the writers and leaves out who only worked on the book', () => {
    const authors = ['Charles Dickens', 'Richard Maxwell - introduction', 'Klaus Fritz - Übersetzer', 'Charlotte Lungstrass-Kapfer — Translator'];
    expect(editionDraft(facts({ authors }))!.authors).toEqual(['Charles Dickens']);
    expect(editionDraft(facts({ authors: ['Ann Lee - editor'] }))!.authors).toEqual(['Ann Lee - editor']);
    expect(editionDraft(facts({ authors: ['Jean-Paul Sartre'] }))!.authors).toEqual(['Jean-Paul Sartre']);
  });

  it('bounds the description at a word and strips markup', () => {
    const { description } = editionDraft(facts({ description: `<p>${'fog everywhere '.repeat(200)}</p>` }))!;
    expect(description!.length).toBeLessThanOrEqual(1200);
    expect(description).toMatch(/^fog everywhere .*(fog|everywhere)…$/);
  });

  it('takes only web addresses for covers, always the encrypted one', () => {
    expect(editionDraft(facts({ coverUrl: 'http://books.google.com/a?id=1' }))!.coverUrl).toBe('https://books.google.com/a?id=1');
    expect(editionDraft(facts({ coverUrl: 'javascript:alert(1)' }))!.coverUrl).toBeNull();
  });
});

describe('languageCode', () => {
  it.each([
    ['english', 'en'],
    ['eng', 'en'],
    ['en-GB', 'en'],
    ['German', 'de'],
    ['ger', 'de'],
    ['mandarin_chinese', 'zh'],
    ['brazilian_portuguese', 'pt'],
    ['Multilingual', null],
    ['und', null],
    ['', null],
    [undefined, null],
  ])('reads %s as %s', (value, code) => expect(languageCode(value)).toBe(code));
});

describe('draftFromCandidate', () => {
  const candidate = (overrides: Partial<MetadataCandidate> = {}): MetadataCandidate => ({
    provider: MetadataProviderKey.ITUNES,
    providerId: '7',
    title: 'Bleak House (Unabridged)',
    authors: ['Charles Dickens, Michael Slater & Nicola Bradbury'],
    ...overrides,
  });

  it('takes the remark out of the title and says it where it belongs', () => {
    const audio = draftFromCandidate(candidate(), { kind: 'audiobook', providerLabel: 'iTunes', ratingFor: 'edition' });
    expect(audio).toMatchObject({ title: 'Bleak House', recording: 'unabridged', authors: ['Charles Dickens', 'Michael Slater', 'Nicola Bradbury'] });
    expect(draftFromCandidate(candidate(), { kind: 'ebook', providerLabel: 'iTunes', ratingFor: 'edition' })!.recording).toBeNull();
  });

  it('does not split a title of honour from the name', () => {
    const { authors } = draftFromCandidate(candidate({ authors: ['Martin Luther King, Jr. & Clayborne Carson'] }), {
      kind: 'ebook',
      providerLabel: 'iTunes',
      ratingFor: 'edition',
    })!;
    expect(authors).toEqual(['Martin Luther King, Jr.', 'Clayborne Carson']);
  });

  it('does not offer a recording as an ebook edition, but keeps its rating', () => {
    const recording = candidate({
      provider: MetadataProviderKey.GOODREADS,
      publisher: 'Pottermore Publishing and Audible',
      publishedDate: '2025-12-16',
      publishedYear: 2025,
      pageCount: 10,
      isbn10: '0143037617',
      communityRating: 4.43,
      communityRatingCount: 4_741_312,
    });
    const options = { providerLabel: 'Goodreads', ratingFor: 'book' } as const;
    expect(draftFromCandidate(recording, { kind: 'ebook', ...options })).toMatchObject({
      publisher: null,
      publishedYear: null,
      pageCount: null,
      isbn13: null,
      ratingCount: 4_741_312,
    });
    expect(draftFromCandidate({ ...recording, publisher: 'Penguin' }, { kind: 'ebook', ...options })).toMatchObject({
      publisher: 'Penguin',
      publishedYear: 2025,
      isbn13: '9780143037613',
    });
  });
});
