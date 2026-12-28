import type { Edition } from '@bookorbit/types';

/** An edition of Bleak House that says nothing beyond title, author and language, for tests to fill in. */
export function edition(overrides: Partial<Edition> = {}): Edition {
  return {
    key: 'audible:B000000001',
    provider: 'audible',
    providerLabel: 'Audible',
    providerId: 'B000000001',
    kind: 'audiobook',
    title: 'Bleak House',
    subtitle: null,
    authors: ['Charles Dickens'],
    narrators: [],
    publisher: null,
    publishedYear: null,
    publishedDate: null,
    language: 'en',
    recording: 'unabridged',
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
    inLibraryBookId: null,
    requestId: null,
    ...overrides,
  };
}
