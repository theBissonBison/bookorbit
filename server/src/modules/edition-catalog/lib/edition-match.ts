import { distance } from 'fastest-levenshtein';

import { canonicalIsbn13 } from '../../../common/text-match/isbn-normalize';
import { mainTitlePart, normalizeTitleText, significantTokens, tokenizeTitleText } from '../../../common/text-match/title-match';
import type { EditionDraft, FoundEdition } from './edition-draft';

/** What somebody typed: title, author, narrator, publisher and year in any order. */
export interface SearchText {
  raw: string;
  /** Every word, in the order it was typed. */
  words: string[];
  /** The words that carry meaning, once each. */
  significant: string[];
  isbn13: string | null;
}

export function readSearchText(query: string, author?: string): SearchText {
  const raw = [query, author].filter(Boolean).join(' ').replace(/\s+/g, ' ').trim();
  const words = normalizeTitleText(raw).split(' ').filter(Boolean);
  return { raw, words, significant: [...new Set(significantTokens(tokenizeTitleText(words.join(' '))))], isbn13: canonicalIsbn13(raw) ?? null };
}

/**
 * How well an edition fits. `exact`: every word is accounted for and the title says nothing more.
 * `full`: every word is accounted for. `partial`: at least half of the words that name the book.
 */
export type MatchLevel = 'exact' | 'full' | 'partial' | 'none';

export function matchLevel(search: SearchText, edition: EditionDraft): MatchLevel {
  if (search.isbn13 && search.isbn13 === edition.isbn13) return 'exact';
  if (edition.asin && search.raw.toUpperCase() === edition.asin.toUpperCase()) return 'exact';

  const authors = tokensOf(edition.authors);
  const narrators = tokensOf(edition.narrators);
  const title = tokensOf([edition.title, edition.subtitle, edition.seriesName]);
  const other = tokensOf([edition.publisher, edition.providerLabel, edition.publishedYear?.toString()]);

  const naming = search.significant.filter((word) => !hasWord(authors, word));
  if (naming.length > 0 && !naming.some((word) => hasWord(title, word))) {
    // Either a narrator was typed, or "Emma" happens to be the name of the person who reads "Persuasion".
    return naming.every((word) => hasWord(narrators, word)) ? 'partial' : 'none';
  }
  const covered = naming.filter((word) => hasWord(title, word) || hasWord(narrators, word) || other.has(word)).length;
  if (covered < naming.length / 2) return 'none';
  if (covered < naming.length) return 'partial';

  const typed = new Set(search.words);
  const main = significantTokens(tokenizeTitleText(normalizeTitleText(workTitle(edition.title))));
  // A box called "Dickens: 5 Novels" names the book in its subtitle only.
  if (naming.length > 0 && !naming.some((word) => hasWord(new Set(main), word))) return 'full';
  // "George Orwell's 1984" says no more than "1984".
  return main.every((word) => hasWord(typed, word) || authors.has(word)) ? 'exact' : 'full';
}

/** The title without a subtitle or a remark in brackets: "Bleak House (AmazonClassics Edition)" is "Bleak House". */
export function workTitle(title: string): string {
  return mainTitlePart(title.replace(/\s*[([][^)\]]*[)\]]/g, ' ').trim() || title)
    .replace(/\s+/g, ' ')
    .trim();
}

export function withoutArticle(title: string): string {
  return title.replace(/^(?:the|an?)\s+(?=\S)/i, '');
}

/** The same for every edition of a book, however its title and its author's initials are written. */
export function bookKey(edition: Pick<EditionDraft, 'title' | 'authors'>): string {
  return `${normalizeTitleText(withoutArticle(workTitle(edition.title)))}|${nameKey(edition.authors[0] ?? '')}`;
}

/** "Rowling, J. K." and "J.K. Rowling" alike. */
export function nameKey(name: string): string {
  return tokenizeTitleText(normalizeTitleText(name)).sort().join(' ');
}

/** The book behind the search text, as the best match names it. */
export interface LearnedWork {
  /** The title as it is printed. */
  title: string;
  /** What was typed of the title: the search text without the words that name people, a publisher or a year. */
  typedTitle: string | undefined;
  /** Set only when the search text names the author. */
  author: string | undefined;
}

export function learnWork(search: SearchText, ranked: readonly FoundEdition[]): LearnedWork | null {
  const best = ranked.find(({ edition }) => ['exact', 'full'].includes(matchLevel(search, edition)))?.edition;
  if (!best) return null;
  const title = tokensOf([best.title, best.subtitle, best.seriesName]);
  const aside = tokensOf([...best.authors, ...best.narrators, best.publisher, best.providerLabel, best.publishedYear?.toString()]);
  const typed = search.words.filter((word) => word !== 'by' && (hasWord(title, word) || !hasWord(aside, word)));
  const author = best.authors.find((name) => search.significant.some((word) => !hasWord(title, word) && hasWord(tokensOf([name]), word)));
  return { title: workTitle(best.title), typedTitle: typed.join(' ') || undefined, author };
}

function tokensOf(values: ReadonlyArray<string | null | undefined>): Set<string> {
  return new Set(values.flatMap((value) => (value ? normalizeTitleText(value).split(' ') : [])).filter(Boolean));
}

const MIN_LENGTH_FOR_TYPO = 5;

/** Longer words may be one letter off, so a typing mistake still finds the book. */
function hasWord(words: ReadonlySet<string>, word: string): boolean {
  if (words.has(word)) return true;
  if (word.length < MIN_LENGTH_FOR_TYPO || /\p{N}/u.test(word)) return false;
  for (const other of words) {
    if (other.length >= MIN_LENGTH_FOR_TYPO && Math.abs(other.length - word.length) <= 1 && distance(other, word) <= 1) return true;
  }
  return false;
}
