import { BadRequestException } from '@nestjs/common';

import { edition } from '../testing/edition';
import { parseEdition } from './edition-input';

describe('parseEdition', () => {
  it('takes an edition back as it was sent, without what belongs to the person who searched', () => {
    const sent = edition({
      narrators: ['Simon Vance'],
      publishedDate: '2000-12-27',
      publishedYear: 2000,
      asin: 'B002V0A75U',
      isbn13: '9780141439723',
      coverUrl: 'https://covers.example/1.jpg',
      rating: 4.6,
      ratingCount: 1200,
      ratingFor: 'edition',
      seriesName: 'Dickens',
      seriesIndex: '9',
      inLibraryBookId: 5,
      requestId: 9,
    });

    expect(parseEdition({ ...sent, somethingNew: { nested: true } })).toEqual({ ...sent, inLibraryBookId: null, requestId: null });
  });

  it.each([
    ['nothing', undefined],
    ['a list', []],
    ['no title', { ...edition(), title: '   ' }],
    ['another medium', { ...edition(), kind: 'comic' }],
    ['no catalogue', { ...edition(), providerId: 7 }],
  ])('refuses %s', (_what, value) => {
    expect(() => parseEdition(value)).toThrow(BadRequestException);
  });

  it('bounds every text and list, and drops what is not what it should be', () => {
    const parsed = parseEdition({
      ...edition(),
      key: 'something:else',
      title: `Bleak\u0000 House ${'x'.repeat(5000)}`,
      authors: Array.from({ length: 500 }, (_, index) => `Author ${index}`),
      narrators: ['Simon Vance', 7, null, 'Simon Vance', 'y'.repeat(900)],
      durationSeconds: -5,
      publishedYear: 99999,
      publishedDate: '2024-02-31',
      language: 'english',
      asin: '../../etc',
      isbn13: '123',
      rating: 11,
      recording: 'shouted',
      description: `<p>A <b>fog</b></p><script>alert(1)</script>${'z'.repeat(20_000)}`,
    });

    expect(parsed.key).toBe('audible:B000000001');
    expect(parsed.title).toHaveLength(500);
    expect(parsed.title.startsWith('Bleak House x')).toBe(true);
    expect(parsed.authors).toHaveLength(50);
    expect(parsed.narrators).toEqual(['Simon Vance', 'y'.repeat(255)]);
    expect(parsed).toMatchObject({
      durationSeconds: null,
      publishedYear: null,
      publishedDate: null,
      language: 'en',
      asin: null,
      isbn13: null,
      rating: null,
      recording: null,
    });
    expect(parsed.description!.length).toBeLessThanOrEqual(4000);
    expect(parsed.description).toContain('A fog');
    expect(parsed.description).not.toMatch(/[<>]|alert/);
  });

  it.each(['http://covers.example/1.jpg', 'javascript:alert(1)', 'https://user:secret@covers.example/1.jpg', 'file:///etc/passwd', 'no address'])(
    'does not take %s for a cover',
    (coverUrl) => {
      expect(parseEdition({ ...edition(), coverUrl }).coverUrl).toBeNull();
    },
  );
});
