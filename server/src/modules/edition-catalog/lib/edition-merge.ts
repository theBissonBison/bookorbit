import { normalizeTitleText, tokenizeTitleText } from '../../../common/text-match/title-match';
import type { EditionDraft, FoundEdition } from './edition-draft';
import { bookKey } from './edition-match';

/** Two listings of one recording rarely state the same second. */
const SAME_LENGTH_TOLERANCE = 0.03;

/**
 * Adds to the leading catalogue's audiobooks what others know. A listing of a recording that is
 * already there only fills its gaps; one without a narrator can't be told from the rest and goes.
 */
export function mergeAudiobooks(leading: readonly FoundEdition[], others: readonly FoundEdition[]): FoundEdition[] {
  const merged = [...leading];
  for (const other of others) {
    const twin = merged.findIndex(({ edition }) => sameRecording(edition, other.edition));
    if (twin >= 0) merged[twin] = { ...merged[twin], edition: fillGaps(merged[twin].edition, other.edition) };
    else if (other.edition.narrators.length > 0 || leading.length === 0) merged.push(other);
  }
  return merged;
}

function sameRecording(a: EditionDraft, b: EditionDraft): boolean {
  if (a.key === b.key) return true;
  if (bookKey(a) !== bookKey(b)) return false;
  const readers = new Set(a.narrators.map(normalizeTitleText));
  if (!b.narrators.some((name) => readers.has(normalizeTitleText(name)))) return false;
  if (a.recording && b.recording && a.recording !== b.recording) return false;
  if (!a.durationSeconds || !b.durationSeconds) return true;
  return Math.abs(a.durationSeconds - b.durationSeconds) <= SAME_LENGTH_TOLERANCE * Math.max(a.durationSeconds, b.durationSeconds);
}

/** One entry per ISBN, and per title, author, publisher and year: the richest record, completed from the others. */
export function mergeEbooks(found: readonly FoundEdition[]): FoundEdition[] {
  const merged: FoundEdition[] = [];
  const positions = new Map<string, number>();
  for (const entry of [...found].sort((a, b) => richness(b.edition) - richness(a.edition))) {
    const identities = identitiesOf(entry.edition);
    const twin = identities.map((identity) => positions.get(identity)).find((position) => position !== undefined);
    const position = twin ?? merged.length;
    if (twin === undefined) merged.push(entry);
    else {
      const { edition, sameWork } = merged[twin];
      merged[twin] = { edition: fillGaps(edition, entry.edition), sameWork: sameWork || entry.sameWork };
    }
    for (const identity of identities) if (!positions.has(identity)) positions.set(identity, position);
  }
  return merged;
}

/**
 * An edition without a rating of its own shows that of the book, and all editions of a book show the
 * same one: that with the most votes.
 */
export function lendBookRatings(editions: readonly EditionDraft[]): EditionDraft[] {
  const best = new Map<string, EditionDraft>();
  for (const edition of editions) {
    // What people think of one narrator says nothing about another.
    if (edition.rating === null || (edition.kind === 'audiobook' && edition.ratingFor === 'edition')) continue;
    const known = best.get(bookKey(edition));
    if (!known || (edition.ratingCount ?? 0) > (known.ratingCount ?? 0)) best.set(bookKey(edition), edition);
  }
  return editions.map((edition) => {
    const lender = edition.ratingFor === 'edition' ? undefined : best.get(bookKey(edition));
    return lender ? { ...edition, rating: lender.rating, ratingCount: lender.ratingCount, ratingFor: 'book' } : edition;
  });
}

function identitiesOf(edition: EditionDraft): string[] {
  const identities = [edition.key];
  if (edition.isbn13) identities.push(`isbn:${edition.isbn13}`);
  const publisher = publisherKey(edition.publisher);
  if (publisher && edition.publishedYear) identities.push(`print:${bookKey(edition)}|${publisher}|${edition.publishedYear}`);
  // Apple names no publisher, but nobody brings out one book twice on the same day.
  if (edition.publishedDate) identities.push(`day:${bookKey(edition)}|${edition.publishedDate}`);
  return identities;
}

const COMPANY_WORDS = new Set([
  'books',
  'book',
  'publishing',
  'publishers',
  'publisher',
  'press',
  'limited',
  'ltd',
  'inc',
  'llc',
  'co',
  'company',
  'group',
  'uk',
  'usa',
  'the',
  'and',
]);

/** "Penguin Books, Limited" and "Penguin" are one publisher. */
export function publisherKey(publisher: string | null): string {
  const words = tokenizeTitleText(normalizeTitleText(publisher ?? ''));
  const telling = words.filter((word) => !COMPANY_WORDS.has(word));
  return (telling.length > 0 ? telling : words).join(' ');
}

const FILLED = [
  'subtitle',
  'publisher',
  'language',
  'recording',
  'durationSeconds',
  'pageCount',
  'isbn13',
  'asin',
  'coverUrl',
  'description',
] as const satisfies ReadonlyArray<keyof EditionDraft>;

function fillGaps(edition: EditionDraft, other: EditionDraft): EditionDraft {
  const filled = { ...edition };
  for (const field of FILLED) Object.assign(filled, { [field]: filled[field] ?? other[field] });
  if (filled.publishedYear === null || (filled.publishedDate === null && filled.publishedYear === other.publishedYear)) {
    filled.publishedYear = other.publishedYear;
    filled.publishedDate = other.publishedDate;
  }
  if (filled.seriesName === null) {
    filled.seriesName = other.seriesName;
    filled.seriesIndex = other.seriesIndex;
  }
  if (filled.authors.length === 0) filled.authors = other.authors;
  if (filled.narrators.length === 0) filled.narrators = other.narrators;
  if (filled.rating === null) {
    filled.rating = other.rating;
    filled.ratingCount = other.ratingCount;
    filled.ratingFor = other.ratingFor;
  }
  return filled;
}

function richness(edition: EditionDraft): number {
  const fields = [...FILLED.map((field) => edition[field]), edition.publishedYear, edition.publishedDate, edition.seriesName, edition.rating];
  return fields.filter((value) => value !== null).length;
}
