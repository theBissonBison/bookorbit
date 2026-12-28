import type { EditionFacts, FoundEdition } from './edition-draft';
import { readSearchText } from './edition-match';
import { rankEditions } from './edition-ranking';
import { found } from './test-editions';

function order(query: string, entries: FoundEdition[], languages = ['en']): string[] {
  return rankEditions(readSearchText(query), entries, languages).map(({ edition }) => edition.providerId);
}

const rated = (providerId: string, ratingCount: number, overrides: Partial<EditionFacts> = {}) =>
  found({ providerId, rating: 4, ratingCount, ratingFor: 'edition', ...overrides });

describe('rankEditions', () => {
  it('puts versions of the book first, the most rated on top, and leaves other books out', () => {
    expect(
      order('bleak house dickens', [
        rated('vance', 1322),
        rated('other book', 90_000, { title: 'David Copperfield' }),
        found({ providerId: 'librivox', provider: 'librivox' }),
        rated('newton', 244),
        rated('barrett', 1329),
      ]),
    ).toEqual(['barrett', 'vance', 'newton', 'librivox']);
  });

  it('puts computer voices, collections, other languages and study books behind, in that order, and hides none', () => {
    expect(
      order('bleak house dickens', [
        rated('summary', 500, { title: 'Summary of Bleak House by Charles Dickens', authors: ['QuickRead'] }),
        rated('about it', 400, { title: 'Bleak House by Charles Dickens', authors: ['Easy Reads'] }),
        rated('italian', 300, { title: 'Casa desolata [Bleak House]', language: 'italian' }),
        rated('box', 250, { title: 'Dickens: 5 Novels', subtitle: 'Hard Times; Bleak House; Little Dorrit' }),
        rated('computer', 200, { narrators: ['Virtual Voice'], computerVoice: true }),
        found({ providerId: 'plain' }),
      ]),
    ).toEqual(['plain', 'computer', 'box', 'italian', 'summary', 'about it']);
  });

  it('does not take a series named in the subtitle for a collection', () => {
    expect(order('bleak house', [found({ providerId: 'plain' }), rated('margolyes', 922, { subtitle: 'The Audible Dickens Collection' })])).toEqual([
      'margolyes',
      'plain',
    ]);
  });

  it('leaves the Hitchhiker’s Guide and a typed collection where they belong', () => {
    const guide = { title: "The Hitchhiker's Guide to the Galaxy", authors: ['Douglas Adams'] };
    expect(
      order('hitchhikers guide adams', [found({ ...guide, providerId: 'virtual', computerVoice: true }), found({ ...guide, providerId: 'guide' })]),
    ).toEqual(['guide', 'virtual']);
    const stories = { title: 'The Complete Stories', authors: ["Flannery O'Connor"] };
    expect(
      order('complete stories oconnor', [rated('stories', 5, stories), found({ ...stories, providerId: 'virtual', computerVoice: true })])[0],
    ).toBe('stories');
  });

  it('counts every language that is given as one’s own', () => {
    const entries = [rated('german', 1, { language: 'de' }), found({ providerId: 'english' })];
    expect(order('bleak house', entries, ['de', 'en'])).toEqual(['german', 'english']);
    expect(order('bleak house', entries, ['en'])).toEqual(['english', 'german']);
  });

  it('keeps versions of the typed book together, before others that start alike', () => {
    const herbert = { title: 'Dune', authors: ['Frank Herbert'] };
    expect(
      order('dune herbert', [
        rated('prequel', 5248, { title: 'Dune: The Butlerian Jihad', authors: ['Brian Herbert', 'Kevin J. Anderson'] }),
        rated('messiah', 32_080, { title: 'Dune Messiah', authors: ['Frank Herbert'] }),
        rated('new reading', 22, herbert),
        rated('brick', 127_543, herbert),
      ]),
    ).toEqual(['brick', 'new reading', 'prequel', 'messiah']);
  });

  it('goes by popularity when a series was typed', () => {
    const rowling = { authors: ['J.K. Rowling'] };
    expect(
      order('harry potter', [
        rated('quiz', 3, { title: 'Harry Potter', authors: ['Somebody'] }),
        rated('stone', 204_582, { ...rowling, title: "Harry Potter and the Sorcerer's Stone" }),
        rated('hallows', 151_588, { ...rowling, title: 'Harry Potter and the Deathly Hallows' }),
      ]),
    ).toEqual(['stone', 'hallows', 'quiz']);
  });

  it('keeps half a match only for want of better or from the same author', () => {
    const wrong = rated('hail mary', 781, { title: 'Hail Mary', authors: ['Ginger Scott'] });
    const spanish = rated('spanish', 1613, { title: 'Proyecto Hail Mary', authors: ['Andy Weir'], language: 'es' });
    const right = rated('right', 300_000, { title: 'Project Hail Mary', authors: ['Andy Weir'] });
    expect(order('project hail mary', [wrong, spanish, right])).toEqual(['right', 'spanish']);
    expect(order('project hail mary', [wrong])).toEqual(['hail mary']);
  });

  it('believes a catalogue that files a translation under the book', () => {
    const translation = { providerId: 'german', title: 'Bleakhaus', language: 'de' };
    expect(order('bleak house dickens', [found(translation, true), found({ providerId: 'english' })])).toEqual(['english', 'german']);
    expect(order('bleak house dickens', [found(translation)])).toEqual([]);
  });

  it('shows printed editions without a publisher last', () => {
    expect(
      order('bleak house', [rated('apple', 31, { kind: 'ebook' }), found({ providerId: 'penguin', kind: 'ebook', publisher: 'Penguin' })]),
    ).toEqual(['penguin', 'apple']);
  });
});
