import type { BookDockMetadata } from '@bookorbit/types';

import { edition } from '../testing/edition';
import { importMetadata, titleBesideAnother, workSimilarity } from './import-metadata';

const CHOSEN = edition({
  title: 'Bleak House (Unabridged)',
  narrators: ['Simon Vance'],
  publisher: 'Blackstone Audio, Inc.',
  publishedDate: '2000-12-27',
  publishedYear: 2000,
  description: 'A long story about a lawsuit, told well.',
  asin: 'B002V0A75U',
  isbn13: '9780141439723',
  seriesName: 'The Great Novels',
  seriesIndex: '9',
  coverUrl: 'https://covers.example/1.jpg',
});

function imported(
  embeddedMetadata: BookDockMetadata | null,
  options: { hasCover?: boolean; selected?: BookDockMetadata; sameLength?: boolean } = {},
) {
  const file = { embeddedMetadata, selectedMetadata: options.selected ?? null, hasCover: options.hasCover ?? false };
  return importMetadata(CHOSEN, file, options.sameLength ?? false);
}

describe('importMetadata', () => {
  it('describes a file without tags entirely by the edition', () => {
    const { metadata, disagreement } = imported(null);

    expect(metadata).toEqual({
      title: 'Bleak House',
      authors: ['Charles Dickens'],
      narrators: ['Simon Vance'],
      publisher: 'Blackstone Audio, Inc.',
      publishedDate: '2000-12-27',
      publishedYear: 2000,
      language: 'en',
      description: CHOSEN.description,
      seriesName: 'The Great Novels',
      seriesIndex: '9',
      isbn13: '9780141439723',
      audibleId: 'B002V0A75U',
      abridged: false,
      coverUrl: 'https://covers.example/1.jpg',
    });
    expect(disagreement).toBeNull();
  });

  it.each([
    [{ title: 'Track 01', authors: ['Unknown Artist'] }],
    [{ title: 'Charles Dickens', authors: ['Charles Dickens'] }],
    [{ title: 'bleak_house_01', authors: ['Dickens, Charles'], publisher: 'www.ripped-for-you.com' }],
    [{ title: 'BH disc one of many', authors: [] }],
    [{ title: 'Bleak House (Unabridged) - Charles Dickens', authors: ['charles dickens'], publishedYear: 1853 }],
  ])('replaces the rubbish in %j', (embedded) => {
    const { metadata, disagreement } = imported(embedded);

    expect(metadata).toMatchObject({ title: 'Bleak House', authors: ['Charles Dickens'], publisher: 'Blackstone Audio, Inc.', publishedYear: 2000 });
    expect(disagreement).toBeNull();
  });

  it('keeps what the file sensibly says about itself, so a lookup can not talk over it', () => {
    const { metadata } = imported(
      { title: 'Bleak House', authors: ['Charles Dickens'], publisher: 'Tantor', publishedYear: 2008, language: 'en-GB', narrators: ['Simon Vance'] },
      { hasCover: true },
    );

    expect(metadata).toMatchObject({ publisher: 'Tantor', publishedYear: 2008, language: 'en-GB' });
    // The day belongs to another year than the file states.
    expect(metadata).not.toHaveProperty('publishedDate');
    expect(metadata).not.toHaveProperty('coverUrl');
  });

  it('takes the reader who was tagged as the author for the reader', () => {
    const { metadata, disagreement } = imported({ title: 'Bleak House', authors: ['Simon Vance'] });

    expect(metadata).toMatchObject({ authors: ['Charles Dickens'], narrators: ['Simon Vance'] });
    expect(disagreement).toBeNull();
  });

  it('does not pass another recording off as the wanted one', () => {
    const { metadata, disagreement } = imported({ title: 'Bleak House', authors: ['Charles Dickens'], narrators: ['Hugh Dickson'] });

    expect(metadata).toMatchObject({ title: 'Bleak House', narrators: ['Hugh Dickson'], seriesName: 'The Great Novels' });
    for (const field of ['publisher', 'publishedDate', 'publishedYear', 'isbn13', 'audibleId']) expect(metadata).not.toHaveProperty(field);
    expect(disagreement).toBe('According to the file it is read by Hugh Dickson.');
  });

  it('accepts another name for the same recording when the length is the same', () => {
    const { metadata, disagreement } = imported({ title: 'Bleak House', narrators: ['Robert Whitfield'] }, { sameLength: true });

    expect(metadata).toMatchObject({ narrators: ['Robert Whitfield'], publisher: 'Blackstone Audio, Inc.', audibleId: 'B002V0A75U' });
    expect(disagreement).toBeNull();
  });

  it('names a plainly different book for what it is and says so', () => {
    const { metadata, disagreement } = imported({ title: 'Great Expectations', authors: ['Charles Dickens'] });

    expect(metadata.title).toBe('Great Expectations');
    for (const field of ['narrators', 'publisher', 'description', 'seriesName', 'coverUrl', 'audibleId']) expect(metadata).not.toHaveProperty(field);
    expect(disagreement).toBe('The file calls itself "Great Expectations".');
  });

  it('leaves alone what a person chose in the dock', () => {
    expect(imported({ title: 'x' }, { selected: { title: 'My title', narrators: ['Me'] } }).metadata).toMatchObject({
      title: 'My title',
      narrators: ['Me'],
    });
  });
});

it('gives a second edition a title of its own', () => {
  expect(titleBesideAnother(CHOSEN)).toBe('Bleak House (Simon Vance)');
  expect(titleBesideAnother(edition({ publisher: 'Penguin' }))).toBe('Bleak House (Penguin)');
  expect(titleBesideAnother(edition())).toBeNull();
});

it.each([
  ['Bleak House', 1],
  ['Charles Dickens - Bleak House (Unabridged)', 1],
  ['bleak_house', 1],
  ['Hard Times', 0],
])('measures how much %s is the wanted work', (title, similarity) => {
  expect(workSimilarity(title, CHOSEN)).toBeCloseTo(similarity, 1);
});
