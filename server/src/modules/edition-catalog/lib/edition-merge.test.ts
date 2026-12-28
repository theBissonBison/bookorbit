import { lendBookRatings, mergeAudiobooks, mergeEbooks, publisherKey } from './edition-merge';
import { anEdition, found } from './test-editions';

describe('mergeAudiobooks', () => {
  const barrett = found({ providerId: 'audible', narrators: ['Sean Barrett'], durationSeconds: 126_840, recording: 'unabridged' });

  it('completes a recording it already has instead of listing it twice', () => {
    const twin = found({ provider: 'librofm', narrators: ['Sean Barrett'], durationSeconds: 126_000, isbn13: '9789626344316', publisher: 'Naxos' });
    const merged = mergeAudiobooks([barrett], [twin]);
    expect(merged).toHaveLength(1);
    expect(merged[0].edition).toMatchObject({ providerId: 'audible', isbn13: '9789626344316', publisher: 'Naxos', durationSeconds: 126_840 });
  });

  it.each([
    ['another narrator', { narrators: ['Mil Nicholson'], durationSeconds: 126_840 }],
    ['another length', { narrators: ['Sean Barrett'], durationSeconds: 40_500 }],
    ['a shortened text', { narrators: ['Sean Barrett'], recording: 'abridged' as const }],
    ['another book', { title: 'Hard Times', narrators: ['Sean Barrett'] }],
  ])('lists %s on its own', (_case, facts) => {
    expect(mergeAudiobooks([barrett], [found({ provider: 'librofm', ...facts })])).toHaveLength(2);
  });

  it('takes records without a narrator only when there is nothing better', () => {
    const nameless = found({ provider: 'itunes' });
    expect(mergeAudiobooks([barrett], [nameless])).toEqual([barrett]);
    expect(mergeAudiobooks([], [nameless])).toEqual([nameless]);
  });
});

describe('mergeEbooks', () => {
  const ebook = (facts: Parameters<typeof found>[0], sameWork?: boolean) => found({ kind: 'ebook', ...facts }, sameWork);

  it('keeps the richest record of an ISBN and fills it from the others', () => {
    const poor = ebook({ provider: 'google', isbn13: '9780143037613', description: 'Fog.' });
    const rich = ebook({ provider: 'goodreads', isbn13: '9780143037613', publisher: 'Penguin', publishedYear: 2006, pageCount: 1017 }, true);
    const [merged, ...rest] = mergeEbooks([poor, rich]);
    expect(rest).toEqual([]);
    expect(merged).toMatchObject({ sameWork: true, edition: { provider: 'goodreads', publisher: 'Penguin', description: 'Fog.' } });
  });

  it('joins one publisher and year, and one day of publication, but not two years', () => {
    const penguin = { publisher: 'Penguin Books, Limited', publishedYear: 2011 };
    expect(mergeEbooks([ebook(penguin), ebook({ ...penguin, publisher: 'Penguin', title: 'Bleak House (Classics)' })])).toHaveLength(1);
    expect(mergeEbooks([ebook(penguin), ebook({ ...penguin, publishedYear: 2003 })])).toHaveLength(2);
    expect(mergeEbooks([ebook({ publisher: 'Crown', publishedDate: '2014-02-11' }), ebook({ publishedDate: '2014-02-11' })])).toHaveLength(1);
    expect(mergeEbooks([ebook({}), ebook({})])).toHaveLength(2);
  });

  it('reads one publisher in its spellings', () => {
    expect(publisherKey('Penguin Books, Limited')).toBe(publisherKey('Penguin'));
    expect(publisherKey('Vintage Books')).not.toBe(publisherKey('Modern Library'));
    expect(publisherKey('The Book Company')).not.toBe('');
  });
});

describe('lendBookRatings', () => {
  it('shows all editions of a book one rating, that with the most votes', () => {
    const editions = lendBookRatings([
      anEdition({ kind: 'ebook', rating: 4.02, ratingCount: 117_790, ratingFor: 'book' }),
      anEdition({ kind: 'ebook', rating: 3.83, ratingCount: 18, ratingFor: 'book' }),
      anEdition({ kind: 'ebook', title: 'The Bleak House (Penguin Classics)' }),
      anEdition({ kind: 'ebook', rating: 4.5, ratingCount: 31, ratingFor: 'edition' }),
      anEdition({ kind: 'ebook', title: 'Hard Times' }),
    ]);
    expect(editions.map(({ rating, ratingCount, ratingFor }) => [rating, ratingCount, ratingFor])).toEqual([
      [4.02, 117_790, 'book'],
      [4.02, 117_790, 'book'],
      [4.02, 117_790, 'book'],
      [4.5, 31, 'edition'],
      [null, null, null],
    ]);
  });

  it('never lends the rating of one narrator to another', () => {
    const [, other] = lendBookRatings([
      anEdition({ rating: 4.6, ratingCount: 1329, ratingFor: 'edition' }),
      anEdition({ narrators: ['AI Voice Bob'] }),
    ]);
    expect(other.rating).toBeNull();
  });
});
