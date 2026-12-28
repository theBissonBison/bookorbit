import { normalizeTitleText } from '../../../common/text-match/title-match';
import { compareOrder, type EditionDraft, type FoundEdition } from './edition-draft';
import { bookKey, matchLevel, nameKey, type MatchLevel, type SearchText } from './edition-match';

/** Books about the book. "Guide to" counts only where it opens the title, for the sake of the Hitchhiker's one. */
const STUDY =
  /^(?:an? |the )?(?:summary|analysis|review|(?:(?:reader|student|teacher)'?s'? |unofficial |quick )?guide|(?:\w+ )?companion) (?:and \w+ )?(?:of|to|for)\b|\b(?:study guides?|summary (?:and|&|of)|(?:includes|and|&) analysis|reading guide|workbook|sparknotes|cliffs ?notes|(?:coles|york|lecture) notes|conversation starters|trivia|key takeaways|critical (?:essays|studies|companion)|instaread|bookrags|lesson plans?)\b/i;
const COLLECTION =
  /\b(?:collections?|complete (?:\w+ )?(?:novels|works|stories|books|series)|box(?:ed)? ?set|omnibus|anthology|bundle|\d+[- ](?:in[- ]1|books?|novels|stories|works|classics?|(?:\w+ )(?:novels|works|books|classics))|essential classics)\b/i;

/**
 * What puts an edition behind the ordinary ones however well it matches: nobody who types a title
 * wants a computer voice, a box of ten books, a translation or a study guide before the book.
 */
const enum Aside {
  None,
  ComputerVoiceOrCollection,
  OtherLanguage,
  Study,
}

/** When titles that say more than was typed are this many times as popular, part of a title or a series was typed. */
const SERIES_POPULARITY_FACTOR = 50;

interface Scored extends FoundEdition {
  level: Exclude<MatchLevel, 'none'>;
  aside: Aside;
}

/** Best match first, then the most rated. What does not fit the search text is left out. */
export function rankEditions(search: SearchText, found: readonly FoundEdition[], languages: readonly string[]): FoundEdition[] {
  const scored = found.flatMap((entry): Scored[] => {
    const matched = matchLevel(search, entry.edition);
    const level = entry.sameWork && (matched === 'none' || matched === 'partial') ? 'full' : matched;
    return level === 'none' ? [] : [{ ...entry, level, aside: asideOf(entry.edition, level, search, languages) }];
  });

  const mostRated = (level: MatchLevel) =>
    Math.max(0, ...scored.filter((entry) => entry.level === level).map(({ edition }) => edition.ratingCount ?? 0));
  const exactIsTheBook = mostRated('full') <= SERIES_POPULARITY_FACTOR * (mostRated('exact') + 1);
  const sorted = (entries: readonly Scored[], best?: EditionDraft) =>
    entries
      .map((entry) => ({ entry, order: orderOf(entry, exactIsTheBook, best) }))
      .sort((a, b) => compareOrder(a.order, b.order))
      .map(({ entry }) => entry);

  const [best] = sorted(scored).map(({ edition }) => edition);
  const bestIsPartial = scored.every(({ level }) => level === 'partial');
  const kept = scored.flatMap((entry): Scored[] => {
    // "The Martian by Andy Weir" by somebody else is about the book.
    if (namesAuthorOf(best, entry.edition)) return [{ ...entry, aside: Aside.Study }];
    // Half a match is a last resort, or another title of the same author that was typed badly.
    return entry.level === 'partial' && !bestIsPartial && !sameAuthor(entry.edition, best) ? [] : [entry];
  });
  return sorted(kept, best).map(({ edition, sameWork }) => ({ edition, sameWork }));
}

function orderOf({ edition, level, aside }: Scored, exactIsTheBook: boolean, best?: EditionDraft): number[] {
  return [
    aside === Aside.Study ? 2 : level === 'partial' ? 1 : 0,
    aside,
    exactIsTheBook && level !== 'exact' ? 1 : 0,
    // Every "Dune" before "Dune: House Atreides", which somebody else wrote, and before a title that is only spelt alike.
    exactIsTheBook && best && !(titleKey(edition) === titleKey(best) && sharesAuthor(edition, best)) ? 1 : 0,
    // A printed edition nobody can name the publisher of can't be told from the next one.
    edition.kind === 'ebook' && !edition.publisher ? 1 : 0,
    -(edition.ratingCount ?? 0),
    -completeness(edition),
    -(edition.publishedYear ?? 0),
  ];
}

function asideOf(edition: EditionDraft, level: MatchLevel, search: SearchText, languages: readonly string[]): Aside {
  const title = `${edition.title} ${edition.subtitle ?? ''}`;
  if (saysUntyped(title, STUDY, search)) return Aside.Study;
  if (edition.language && !languages.includes(edition.language)) return Aside.OtherLanguage;
  // A title that was typed in full is that book, even when its subtitle names a collection it belongs to.
  if (edition.computerVoice || (level !== 'exact' && isCollection(edition, title, search))) return Aside.ComputerVoiceOrCollection;
  return Aside.None;
}

function isCollection(edition: EditionDraft, title: string, search: SearchText): boolean {
  if (saysUntyped(title, COLLECTION, search)) return true;
  // Several titles in one: "Our Mutual Friend; A Tale of Two Cities; Bleak House".
  return [edition.title, edition.subtitle ?? ''].some((part) => part.split(/;|\s\/\s/).length > 2);
}

function saysUntyped(title: string, pattern: RegExp, search: SearchText): boolean {
  const phrase = pattern.exec(title)?.[0];
  return (
    phrase !== undefined &&
    !normalizeTitleText(phrase)
      .split(' ')
      .every((word) => search.words.includes(word))
  );
}

/** How much of what tells one version from another is known. */
function completeness({ publisher, publishedYear, narrators, durationSeconds, coverUrl }: EditionDraft): number {
  return [publisher, publishedYear, narrators.length, durationSeconds, coverUrl].filter(Boolean).length;
}

function sameAuthor(a: EditionDraft, b: EditionDraft): boolean {
  return authorKey(a) !== '' && authorKey(a) === authorKey(b);
}

function sharesAuthor(a: EditionDraft, b: EditionDraft): boolean {
  const names = new Set(a.authors.map(nameKey));
  return names.size === 0 || b.authors.some((name) => names.has(nameKey(name)));
}

function namesAuthorOf(best: EditionDraft, edition: EditionDraft): boolean {
  const author = authorKey(best).split(' ');
  if (author.length < 2 || edition.authors.length === 0 || sameAuthor(best, edition)) return false;
  const words = new Set(normalizeTitleText([edition.title, edition.subtitle].join(' ')).split(' '));
  const writers = new Set(edition.authors.flatMap((name) => normalizeTitleText(name).split(' ')));
  return author.every((word) => words.has(word) && !writers.has(word));
}

function titleKey(edition: EditionDraft): string {
  return bookKey(edition).split('|')[0];
}

function authorKey(edition: EditionDraft): string {
  return bookKey(edition).split('|')[1];
}
