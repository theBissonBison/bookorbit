import { authorsAgree } from '../../../common/text-match/author-match';
import { normalizeTitleText, significantTokens, symmetricTitleSimilarity, tokenizeTitleText } from '../../../common/text-match/title-match';
import { cleanWorkTitle, titleWithoutSubtitle } from './work-title';

/** Words a release name adds about its packaging. None of them says which book it is. */
const NOISE = new Set(
  (
    'abridged unabridged audiobook audiobooks audio book ebook ebooks epub mobi azw azw3 kepub pdf m4b m4a mp3 flac opus ogg aac cbr cbz ' +
    'kbps kbit kb kbs kbits cbr vbr hq retail repack proper retag digital xpost complete novel novels english eng tagged chapterized chaptered chapters ' +
    'read narrated narrator performed by reader reading librivox audible naxos classics edition version remastered web cd cds disc discs ' +
    'original originals studios studio publishing press media recordings recording productions recorded penguin blackstone brilliance tantor podium hachette'
  ).split(' '),
);

const PACK_WORDS =
  /\b(?:collection|collected|complete (?:works|novels|series)|box(?:ed)?[\s-]?set|omnibus|anthology|trilogy|quartet|saga|bundle|books? ?\d+ ?(?:-|to|–|&) ?\d+|\d+ (?:books|novels|audiobooks))\b/i;
/** A "BBC Radio Collection" is a series of single productions, not a pack of books. */
const NOT_A_PACK = /\bradio (?:drama )?collection\b/i;

const DRAMA_WORDS =
  /\b(?:bbc|radio|full[\s-]cast|multi-?cast|dramati[sz](?:ed|ation)|(?:audio ?)?drama|radio ?play|graphic ?audio|original production|starring)\b/i;
const ABOUT_THE_BOOK =
  /\b(?:summary|study guide|spark ?notes|cliffs? ?notes|analysis of|conversation starters|companion to|workbook|book club kit)\b/i;
const COMPUTER_VOICE = /\b(?:ai (?:voice|narrat\w*|generated)|virtual voice|text[\s-]to[\s-]speech|tts)\b/i;

const READ_BY = /\b(?:read|narrated|performed)\s+by\s+([^[\](){}|]+?)(?=\s+[-–—]\s+|[[\](){}|]|$)/i;
/** "64 Kbps", "64k" and "128 kbit/s". */
const BITRATE = /(?<!\d)(\d{2,3})\s?k(?:bps|bit\/s|bits?|b\/s|b)?\b/i;
const PERSON =
  /^(?!(?:[Aa]n?|[Tt]he|[Pp]art|[Bb]ook|[Vv]ol|[Vv]olume|[Nn]ew)\b)(?:(?:\p{Lu}[\p{L}'’-]*|\p{Lu}\.|(?:de|van|von|der|la|le|du))\.?\s*){2,4}$/u;

/** No honest release name is longer, and the patterns above need not find out how long one can get. */
const MAX_NAME_CHARS = 500;

/** The parts of the wanted edition a release name is read against. */
export interface WantedNames {
  title: string;
  subtitle: string | null;
  authors: string[];
  narrators: string[];
  publisher: string | null;
  seriesName: string | null;
  seriesIndex: string | null;
}

export interface ReleaseName {
  /** 0 to 1: how much of the wanted title this is, and of nothing else. */
  titleScore: number;
  /** The title as the release spells it. */
  title: string | null;
  /** How many words that title has. A single word without an author could be anybody's book. */
  titleWords: number;
  /** `different` is what the source states, `doubtful` a name that only looks like somebody else's. */
  author: 'same' | 'different' | 'doubtful' | 'unknown';
  authorText: string | null;
  /** From "read by ...", and wanted narrators whose surname is in the name. */
  narrators: string[];
  year: number | null;
  bitrateKbps: number | null;
  drama: boolean;
  pack: boolean;
  /** A book about the wanted one. */
  aboutTheBook: boolean;
  computerVoice: boolean;
}

function tokensOf(value: string): string[] {
  return tokenizeTitleText(normalizeTitleText(value));
}

function surname(name: string): string | null {
  const words = tokensOf(name.replace(/^([^,]+),\s*(.+)$/, '$2 $1')).filter((word) => word.length > 1);
  return words.at(-1) ?? null;
}

/** "Sean Barrett, Teresa Gallagher", "Barrett & Gallagher" and "A and B" as single names. */
export function splitNames(value: string): string[] {
  return value
    .split(/\s*(?:[,;/&]|\band\b)\s*/i)
    .map((name) => name.trim())
    .filter(Boolean);
}

/** Two spellings of one person, where a bare surname or a typing mistake is enough. */
export function samePerson(left: string, right: string): boolean {
  return authorsAgree(left, [right]) === true || symmetricTitleSimilarity(left, right) >= 0.85;
}

/**
 * Like `symmetricTitleSimilarity`, without its credit for a long common stretch of letters: volumes
 * of one series share most of their title, and only the words that differ tell them apart.
 */
export function titleSimilarity(left: string, right: string): number {
  const whole = symmetricTitleSimilarity(left, right);
  if (whole >= 0.85) return whole;
  const a = [...new Set(significantTokens(tokensOf(left)))];
  const b = [...new Set(significantTokens(tokensOf(right)))];
  const shared = a.filter((token) =>
    b.some((other) => token === other || (token.length > 5 && symmetricTitleSimilarity(token, other) >= 0.8)),
  ).length;
  const union = a.length + b.length - shared;
  return union > 0 ? shared / union : 0;
}

/** Scene names have no spaces: `Charles.Dickens-Bleak.House-AUDiOBOOK`. */
function withSpaces(name: string): string {
  return /\s/.test(name.trim()) ? name : name.replace(/[._]+/g, ' ').replace(/-/g, ' - ');
}

/**
 * Reads a decorated release name against the edition that is wanted: "Bleak House - Charles Dickens,
 * Marty Ross [M4B] [128 Kbps]" is the title Bleak House, by the right author, at 128 kbps.
 *
 * `bookTitle` and `author` are what the source states in fields of their own, and win where it does.
 */
export function readReleaseName(rawName: string, wanted: WantedNames, stated: { bookTitle?: string; author?: string } = {}): ReleaseName {
  const name = withSpaces(rawName.slice(0, MAX_NAME_CHARS));
  const wantedText = [cleanWorkTitle(wanted.title), wanted.subtitle].filter(Boolean).join(' ');
  const mentions = (pattern: RegExp): boolean => pattern.test(name) && !pattern.test(wantedText);

  const readBy = READ_BY.exec(name);
  const spokenBy = readBy ? splitNames(readBy[1]!).filter((person) => !/^\d|cast$/i.test(person)) : [];
  const body = readBy ? name.replace(readBy[0], ' ') : name;

  const flags = [...body.matchAll(/[[({]([^\])}]*)[\])}]/g)].map((match) => match[1]!);
  const bare = body
    .replace(/[[({][^\])}]*[\])}]/g, ' ')
    .replace(new RegExp(BITRATE, 'gi'), ' ')
    .replace(/\s+/g, ' ')
    .trim();

  const title = new TitleReader(wanted, spokenBy);
  const authorOf = readAuthor(name, bare, wanted, stated.author, title);
  const segments = segmentsOf(bare || name, wanted.authors);
  const best = stated.bookTitle?.trim() ? title.read(stated.bookTitle) : title.readSegments(segments.length > 0 ? segments : [name]);
  const numberInFlags = flags.map(volumeNumber).find((value) => value !== null) ?? null;
  const otherVolume = numberInFlags !== null && title.isOtherVolume(numberInFlags);

  const nameTokens = new Set(tokensOf(name));
  const taken = new Set([...tokensOf(wanted.title), ...wanted.authors.flatMap(tokensOf)]);
  const mentioned = wanted.narrators.filter((narrator) => {
    const last = surname(narrator);
    return last !== null && last.length > 2 && !taken.has(last) && nameTokens.has(last);
  });

  return {
    titleScore: otherVolume ? best.score * 0.6 : best.score,
    title: best.text,
    titleWords: best.words,
    ...authorOf,
    narrators: [...mentioned, ...spokenBy.filter((person) => !mentioned.some((known) => samePerson(known, person)))],
    year: yearIn(flags.join(' ; '), wanted.title) ?? yearIn(bare, wanted.title),
    bitrateKbps: bitrateIn(name),
    drama: mentions(DRAMA_WORDS),
    pack: PACK_WORDS.test(name) && !NOT_A_PACK.test(name) && !PACK_WORDS.test(wantedText),
    aboutTheBook: mentions(ABOUT_THE_BOOK),
    computerVoice: COMPUTER_VOICE.test(name),
  };
}

interface TitleReading {
  score: number;
  text: string | null;
  words: number;
}

class TitleReader {
  /** Every way the wanted book may be named, and how much an exact match with it is worth. */
  private readonly variants: Array<{ words: string; worth: number }>;
  private readonly wantedMain: string | null;
  private readonly hasSubtitle: boolean;
  private readonly wantedTokens: Set<string>;
  private readonly known: Set<string>;
  private readonly people: Set<string>;

  constructor(
    private readonly wanted: WantedNames,
    spokenBy: string[],
  ) {
    const work = cleanWorkTitle(wanted.title);
    const main = titleWithoutSubtitle(work);
    const rest = main ? work.slice(work.indexOf(main) + main.length).replace(/^[\s:–—-]+/, '') : '';
    this.variants = [
      { words: wanted.title, worth: 1 },
      { words: work, worth: 1 },
      ...(wanted.subtitle ? [{ words: `${work} ${wanted.subtitle}`, worth: 1 }] : []),
      // "Mistborn: The Final Empire" is also filed as "The Final Empire".
      ...(rest ? [{ words: rest, worth: 0.85 }] : []),
    ];
    this.wantedMain = main;
    this.hasSubtitle = Boolean(wanted.subtitle);
    this.wantedTokens = new Set(tokensOf(work));
    this.people = new Set([...wanted.authors, ...wanted.narrators, ...spokenBy].flatMap(tokensOf));
    this.known = new Set([wanted.subtitle, wanted.publisher, wanted.seriesName].flatMap((value) => tokensOf(value ?? '')));
  }

  /** The words of a text that could name a book, without people, packaging and years, and the volume it states. */
  private comparable(text: string): { words: string; volume: number | null } {
    const kept: string[] = [];
    let volume: number | null = null;
    for (const token of tokensOf(text)) {
      if (this.wantedTokens.has(token)) kept.push(token);
      else if (/^\d+$/.test(token)) {
        const number = Number(token);
        if (number > 0 && number < 100) volume ??= number;
      } else if (!this.people.has(token) && !NOISE.has(token)) kept.push(token);
    }
    return { words: kept.join(' '), volume };
  }

  /** Words nothing about the wanted edition explains. They usually belong to another book, or to another author. */
  unexplained(text: string): string[] {
    const words = this.comparable(text).words.split(' ').filter(Boolean);
    return significantTokens(words).filter((token) => !this.wantedTokens.has(token) && !this.known.has(token));
  }

  sharesTitleWord(text: string): boolean {
    return significantTokens(tokensOf(text)).some((token) => this.wantedTokens.has(token));
  }

  isOtherVolume(volume: number): boolean {
    const wantedIndex = this.wanted.seriesIndex === null ? NaN : Number(this.wanted.seriesIndex);
    return Number.isFinite(wantedIndex) && volume !== wantedIndex;
  }

  read(text: string): TitleReading {
    const { words, volume } = this.comparable(text);
    if (!words) return { score: 0, text: null, words: 0 };
    let score = Math.max(...this.variants.map((variant) => variant.worth * titleSimilarity(variant.words, words)));

    // A subtitle only one side states is usually the same book, and one that differs is not:
    // "Mistborn: The Well of Ascension" shares its first half with "Mistborn: The Final Empire".
    const foundMain = titleWithoutSubtitle(text);
    if (foundMain && !this.wantedMain) {
      const main = titleSimilarity(this.wanted.title, this.comparable(foundMain).words);
      score = Math.max(score, main * (this.hasSubtitle ? 0.7 : 0.85));
    } else if (!foundMain && this.wantedMain) score = Math.max(score, 0.9 * titleSimilarity(this.wantedMain, words));

    // "Bleak House 2" is not Bleak House, unless the second one is what is wanted.
    if (volume !== null && Number(this.wanted.seriesIndex ?? NaN) !== volume) score *= 0.6;
    return { score, text: tidy(text), words: words.split(' ').length };
  }

  readSegments(segments: string[]): TitleReading {
    const titled = segments.filter((segment) => this.comparable(segment).words !== '' && !this.looksLikePeople(segment));
    const candidates = titled.length > 0 ? titled : segments;
    const read = candidates.map((segment) => ({ segment, ...this.read(segment) }));
    const best = read.reduce((left, right) => (right.score > left.score ? right : left));
    // "Sapiens - A Brief History of Humankind" is one title in two parts.
    const joined = this.read(candidates.join(' - '));
    if (joined.score >= best.score) return joined;

    // Another part that holds a title of its own, as in "Dune 02 - Dune Messiah".
    const foreign = candidates.some(
      (segment) => segment !== best.segment && this.unexplained(segment).length > 0 && (this.sharesTitleWord(segment) || !DRAMA_WORDS.test(segment)),
    );
    return { score: foreign ? Math.max(best.score * 0.7, joined.score) : best.score, text: best.text, words: best.words };
  }

  private looksLikePeople(segment: string): boolean {
    const names = splitNames(segment);
    if (names.some((person) => this.wanted.authors.some((author) => samePerson(person, author)))) return true;
    return !this.sharesTitleWord(segment) && names.every((person) => PERSON.test(person));
  }
}

/** Split where names put their dashes, and at "by" when an author follows it. */
function segmentsOf(name: string, authors: string[]): string[] {
  const parts = name.split(/\s+[-–—|]+\s+|\s*\|\s*/).flatMap((part) => {
    const by = /^(.+?)\s+by\s+(.+)$/i.exec(part);
    return by && splitNames(by[2]!).some((person) => authors.some((author) => samePerson(person, author))) ? [by[1]!, by[2]!] : [part];
  });
  return parts.map((part) => part.replace(/^[\s\-–—]+|[\s\-–—]+$/g, '')).filter(Boolean);
}

function readAuthor(
  name: string,
  bare: string,
  wanted: WantedNames,
  stated: string | undefined,
  title: TitleReader,
): Pick<ReleaseName, 'author' | 'authorText'> {
  if (wanted.authors.length === 0) return { author: 'unknown', authorText: stated?.trim() || null };
  const agrees = (person: string): boolean => wanted.authors.some((author) => samePerson(person, author));

  if (stated?.trim()) {
    const people = [stated, ...splitNames(stated)];
    if (people.some(agrees)) return { author: 'same', authorText: stated.trim() };
  }
  const segments = segmentsOf(bare || name, wanted.authors);
  const named = segments.find((segment) => splitNames(segment).some((person) => tokensOf(person).length <= 5 && agrees(person)));
  if (named) return { author: 'same', authorText: tidy(named) };

  // "Brian Herbert" is not Frank Herbert, however much of the name they share.
  const everybody = [...segments, stated ?? ''].flatMap(splitNames);
  const namesake = everybody.find((person) => {
    const words = tokensOf(person).filter((word) => word.length > 1);
    return words.length > 1 && words.length <= 4 && wanted.authors.some((author) => surname(author) === surname(person));
  });
  if (namesake) return { author: 'doubtful', authorText: namesake };

  const titleTokens = new Set(tokensOf(wanted.title));
  const nameTokens = new Set(tokensOf(name));
  const mentioned = wanted.authors.find((author) => {
    const words = tokensOf(author).filter((word) => word.length > 1);
    const last = surname(author);
    return words.length > 0 && ((last !== null && !titleTokens.has(last) && nameTokens.has(last)) || words.every((word) => nameTokens.has(word)));
  });
  if (mentioned) return { author: 'same', authorText: mentioned };

  // Some sources put the reader where the author belongs, which says nothing about the author.
  if (stated?.trim() && !wanted.narrators.some((narrator) => samePerson(stated, narrator))) return { author: 'different', authorText: stated.trim() };

  // "It - Alexa Chung" when It by Stephen King is wanted.
  const stranger = segments.find(
    (segment) =>
      segments.length > 1 &&
      title.unexplained(segment).length > 0 &&
      !title.sharesTitleWord(segment) &&
      !DRAMA_WORDS.test(segment) &&
      splitNames(segment).every((person) => PERSON.test(person)),
  );
  return stranger ? { author: 'doubtful', authorText: tidy(stranger) } : { author: 'unknown', authorText: null };
}

function volumeNumber(text: string): number | null {
  const match = /(?:\b(?:book|vol(?:ume)?|part|no)\b\.?\s*|#\s*)(\d{1,3})\b(?!\s*(?:-|–|to)\s*\d)/i.exec(text);
  return match ? Number(match[1]) : null;
}

function yearIn(text: string, wantedTitle: string): number | null {
  const years = [...text.matchAll(/(?<!\d)(1[4-9]\d{2}|20\d{2})(?!\d|\s*k)/gi)].map((match) => Number(match[1]));
  return years.find((year) => !wantedTitle.includes(String(year))) ?? null;
}

function bitrateIn(name: string): number | null {
  const match = BITRATE.exec(name);
  const kbps = match ? Number(match[1]) : NaN;
  return kbps >= 16 && kbps <= 640 ? kbps : null;
}

function tidy(text: string): string | null {
  return text.replace(/\s+/g, ' ').trim().slice(0, 300) || null;
}
