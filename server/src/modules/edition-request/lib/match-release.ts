import { languageSubtagOf, languagesAgree } from '@bookorbit/types';
import type { Edition, EditionCompareLine, EditionCompareVerdict, EditionOffer, EditionRecording } from '@bookorbit/types';

import type { ReleaseCandidate } from '../../book-request/indexers/indexer-adapter';
import { releaseIsAbridged, resolveFormat, resolveLanguage } from '../../book-request/indexers/release-scoring';
import { readReleaseName, samePerson, splitNames, type ReleaseName } from './release-name';

/**
 * From here on a release is worth asking a person about. Loose on purpose: nothing is downloaded
 * without their yes, so a wrong guess costs one tap and a release that is never shown costs the book.
 */
export const PLAUSIBLE_MATCH = 45;

/** The most a release gets that is plainly something else, however well the rest of it fits. */
const IMPLAUSIBLE_CEILING = 30;

/** Below this much of the title, a release is another book: "Dune Messiah" shares half its words with "Dune". */
const MIN_TITLE_SCORE = 0.6;

/**
 * Up to here two running times are one recording. Sources that state both agree within half a percent,
 * and what is worked out from size and bitrate within one. Readers of a long book come within three or
 * four percent of each other by chance.
 */
export const SAME_LENGTH = 0.015;

const MINUTE = 60;
const DAY_MS = 24 * 60 * 60 * 1000;
/** Catalogues and posts disagree by weeks about when an edition came out. */
const POSTED_EARLY_MS = 90 * DAY_MS;

/** Constant bitrates recordings are made at. A size that comes out at one of these for the wanted running time is no accident. */
const USUAL_BITRATES = [24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192];

const DRAMA_NARRATOR = /\b(?:full|bbc|original|various|multi)\b.*\bcast\b|^cast$|^various$/i;

const RECORDING_TEXT: Record<EditionRecording, string> = { unabridged: 'Unabridged', abridged: 'Abridged', dramatized: 'Dramatized' };

/** What the release says about itself, in the shape an offer shows it. */
export type FoundRelease = Omit<EditionOffer, 'id' | 'offeredAt' | 'source' | 'match' | 'others' | 'compare'>;

export interface ReleaseMatch {
  /** 0 to 100 */
  match: number;
  plausible: boolean;
  /** The wanted work, whichever edition of it this is. What separates "nothing there" from "only other recordings". */
  sameWork: boolean;
  found: FoundRelease;
  compare: EditionCompareLine[];
}

type NarratorVerdict = 'same' | 'some' | 'different' | 'unknown';

/**
 * How likely a release is the edition somebody picked, and the two side by side.
 *
 * Title and author say whether it is the book at all. For an audiobook the running time then says
 * more than anything else: two readers never take equally long, so the same length is the same
 * recording even under another narrator's name, and a fifth more or less is another one.
 */
export function matchRelease(wanted: Edition, release: ReleaseCandidate): ReleaseMatch {
  const name = readReleaseName(release.title, wanted, release);
  const found = describeRelease(release, name);
  const audio = wanted.kind === 'audiobook';

  const language = languageVerdict(wanted.language, found.language);
  const narrator = audio ? narratorVerdict(wanted.narrators, found.narrators) : 'unknown';
  const drift = audio ? durationDrift(wanted.durationSeconds, found.durationSeconds) : null;
  const sameLength = drift !== null && Math.abs(drift) <= SAME_LENGTH;
  const rightReader = narrator === 'same' || narrator === 'some';
  const recording = audio ? recordingPoints(wanted.recording, found.recording, sameLength) : 0;
  const postedEarly = isPostedEarly(wanted, found.postedAt);

  let points = Math.round((audio ? 40 : 50) * name.titleScore) + authorPoints(name, wanted, audio);
  if (audio) {
    points += narratorPoints(narrator, sameLength) + recording;
    points += Math.max(durationPoints(drift), rightReader && drift !== null ? worstLengthPoints(drift, found.durationEstimated) : -Infinity);
    if (drift === null) points += impliedBitratePoints(wanted.durationSeconds, found.sizeBytes);
    // A recording can't be posted before it is made. Reissues are, and the time or the reader gives those away.
    if (postedEarly && !sameLength && !rightReader) points -= 25;
  } else {
    points += formatPoints(found.format) + ebookEditionPoints(wanted, release, name);
  }
  if (name.pack) points -= 30;
  if (name.computerVoice && !wanted.computerVoice) points -= 40;

  const out =
    language === 'different' ||
    name.author === 'different' ||
    name.titleScore < MIN_TITLE_SCORE ||
    name.aboutTheBook ||
    // By the right reader it may still be the one, with a length somebody typed badly. The points decide.
    (drift !== null && Math.abs(drift) > 0.2 && !rightReader) ||
    isImpossibleSize(wanted.kind, found.sizeBytes);

  const match = Math.max(0, Math.min(out ? IMPLAUSIBLE_CEILING : 100, points));
  return {
    match,
    plausible: match >= PLAUSIBLE_MATCH,
    sameWork: name.titleScore >= MIN_TITLE_SCORE && name.author !== 'different' && !name.aboutTheBook && !name.pack && language !== 'different',
    found,
    compare: compareLines(wanted, found, name, { narrator, drift, language, postedEarly }),
  };
}

/** The best first. Seeders and the format a person prefers decide only between equals. */
export function byMatch<T extends { match: ReleaseMatch }>(preferredFormats: readonly string[]): (left: T, right: T) => number {
  const preferred = (item: T): number => (item.match.found.format && preferredFormats.includes(item.match.found.format) ? 1 : 0);
  return (left, right) =>
    right.match.match - left.match.match ||
    preferred(right) - preferred(left) ||
    (right.match.found.seeders ?? -1) - (left.match.found.seeders ?? -1) ||
    (right.match.found.sizeBytes ?? 0) - (left.match.found.sizeBytes ?? 0);
}

function describeRelease(release: ReleaseCandidate, name: ReleaseName): FoundRelease {
  const bitrateKbps = release.audio?.bitrateKbps ?? name.bitrateKbps;
  const statedSeconds = release.audio?.durationSeconds ?? null;
  const estimatedSeconds = release.sizeBytes && bitrateKbps ? Math.round((release.sizeBytes * 8) / (bitrateKbps * 1000)) : null;
  const stated = (release.narrators ?? []).flatMap(splitNames);
  const narrators = [...stated, ...name.narrators.filter((person) => !stated.some((known) => samePerson(known, person)))];
  const people = narrators.filter((person) => !DRAMA_NARRATOR.test(person));

  return {
    releaseTitle: release.title,
    title: release.bookTitle?.trim() || name.title,
    author: name.authorText ?? release.author?.trim() ?? null,
    narrators: people.slice(0, 20),
    recording: recordingOf(release, name.drama || people.length < narrators.length),
    language: languageSubtagOf(resolveLanguage(release)),
    format: resolveFormat(release),
    bitrateKbps,
    sizeBytes: release.sizeBytes,
    durationSeconds: statedSeconds ?? estimatedSeconds,
    durationEstimated: statedSeconds === null && estimatedSeconds !== null,
    seeders: release.seeders,
    fileCount: release.primaryFileCount ?? release.fileCount ?? null,
    postedAt: release.publishedAt ?? null,
    infoUrl: release.infoUrl ?? null,
  };
}

function recordingOf(release: ReleaseCandidate, drama: boolean): EditionRecording | null {
  if (release.dramatized || drama) return 'dramatized';
  const abridged = releaseIsAbridged(release);
  return abridged === null ? null : abridged ? 'abridged' : 'unabridged';
}

function authorPoints(name: ReleaseName, wanted: Edition, audio: boolean): number {
  switch (name.author) {
    case 'same':
      return (audio ? 15 : 20) + (namesEveryAuthor(name.authorText, wanted.authors) ? 5 : 0);
    case 'doubtful':
      return -15;
    case 'different':
      return -40;
    case 'unknown':
      // Nothing to disagree with. A one-word title without an author is still anybody's book.
      if (wanted.authors.length === 0) return 10;
      return name.titleWords > 1 ? 5 : 0;
  }
}

/** An adaptation and its original share the author and differ in who adapted it. */
function namesEveryAuthor(found: string | null, wanted: string[]): boolean {
  if (!found || wanted.length < 2) return false;
  const people = splitNames(found);
  return wanted.every((author) => people.some((person) => samePerson(person, author)));
}

function narratorVerdict(wanted: string[], found: string[]): NarratorVerdict {
  const people = wanted.filter((person) => !DRAMA_NARRATOR.test(person));
  if (people.length === 0 || found.length === 0) return 'unknown';
  const shared = people.filter((person) => found.some((other) => samePerson(other, person))).length;
  if (shared === 0) return 'different';
  // Nobody lists a cast of eight in full.
  return shared === people.length || shared >= 3 ? 'same' : 'some';
}

function narratorPoints(verdict: NarratorVerdict, sameLength: boolean): number {
  switch (verdict) {
    case 'same':
      return 25;
    case 'some':
      return 18;
    case 'different':
      // Narrators work under several names, and one recording is sold under all of them.
      return sameLength ? -15 : -35;
    case 'unknown':
      return 0;
  }
}

/** How much longer (positive) or shorter the release is, as a share of the wanted running time. */
function durationDrift(wanted: number | null, found: number | null): number | null {
  if (!wanted || !found || wanted < 5 * MINUTE) return null;
  return (found - wanted) / wanted;
}

function durationPoints(drift: number | null): number {
  if (drift === null) return 0;
  const off = Math.abs(drift);
  if (off <= SAME_LENGTH) return 30;
  if (off <= 0.04) return 10;
  if (off <= 0.08) return 0;
  if (off <= 0.12) return -12;
  if (off <= 0.2) return -25;
  return -45;
}

/**
 * How much a wrong length may count against a release by the right reader. Stated bitrates are often
 * wrong, and with them what is worked out from them, and people mistype lengths. A stated length far
 * shorter than the book is no mistake, though: that is the abridged reading.
 */
function worstLengthPoints(drift: number, estimated: boolean): number {
  if (estimated) return -20;
  return drift > -0.35 ? -30 : -45;
}

/**
 * A release that states neither length nor bitrate still has a size. Spread over the wanted running
 * time it gives a bitrate, and one that nobody would record at means the length is another.
 */
function impliedBitratePoints(wantedSeconds: number | null, sizeBytes: number | null): number {
  if (!wantedSeconds || !sizeBytes) return 0;
  const kbps = (sizeBytes * 8) / wantedSeconds / 1000;
  if (USUAL_BITRATES.some((usual) => Math.abs(kbps - usual) / usual <= 0.01)) return 12;
  if (kbps < 20 || kbps > 200) return -25;
  return kbps > 140 ? -10 : -3;
}

function recordingPoints(wanted: EditionRecording | null, found: EditionRecording | null, sameLength: boolean): number {
  if (wanted === null || found === null) return 0;
  if (wanted === found) return wanted === 'dramatized' ? 10 : 5;
  // Sources call a dramatization "unabridged" too, meaning that nothing of the production is missing.
  if (wanted === 'dramatized' && found === 'unabridged') return -8;
  return sameLength ? -15 : -35;
}

function isPostedEarly(wanted: Edition, postedAt: string | null): boolean {
  const posted = postedAt ? Date.parse(postedAt) : NaN;
  const published = Date.parse(wanted.publishedDate ?? (wanted.publishedYear ? `${wanted.publishedYear}-01-01` : ''));
  return Number.isFinite(posted) && Number.isFinite(published) && published - posted > POSTED_EARLY_MS;
}

function formatPoints(format: string | null): number {
  switch (format) {
    case 'epub':
    case 'kepub':
      return 10;
    case 'azw3':
    case 'azw':
    case 'mobi':
      return 6;
    case 'pdf':
      return -5;
    default:
      return 0;
  }
}

function ebookEditionPoints(wanted: Edition, release: ReleaseCandidate, name: ReleaseName): number {
  let points = 0;
  const digits = `${release.isbn ?? ''} ${release.title}`.replace(/[^0-9X]+/gi, ' ');
  if (wanted.isbn13 && digits.includes(wanted.isbn13)) points += 25;
  if (wanted.publisher && release.title.toLowerCase().includes(wanted.publisher.toLowerCase())) points += 5;
  if (wanted.publishedYear && name.year) points += name.year === wanted.publishedYear ? 5 : Math.abs(name.year - wanted.publishedYear) > 5 ? -5 : 0;
  return points;
}

/** Too small to be the book at all: a sample, a cover, or the other medium. */
function isImpossibleSize(kind: Edition['kind'], sizeBytes: number | null): boolean {
  if (!sizeBytes || sizeBytes <= 0) return false;
  return kind === 'audiobook' ? sizeBytes < 5_000_000 : sizeBytes < 10_000;
}

function languageVerdict(wanted: string | null, found: string | null): EditionCompareVerdict {
  if (!wanted || !found) return 'unknown';
  return languagesAgree(wanted, found) ? 'same' : 'different';
}

function compareLines(
  wanted: Edition,
  found: FoundRelease,
  name: ReleaseName,
  verdicts: { narrator: NarratorVerdict; drift: number | null; language: EditionCompareVerdict; postedEarly: boolean },
): EditionCompareLine[] {
  const lines: EditionCompareLine[] = [
    {
      field: 'title',
      verdict: name.titleScore >= 0.95 ? 'same' : name.titleScore >= MIN_TITLE_SCORE ? 'close' : 'different',
      wanted: wanted.title,
      found: found.title,
    },
    {
      field: 'author',
      verdict: name.author === 'doubtful' ? 'different' : name.author,
      wanted: wanted.authors.join(', ') || null,
      found: found.author,
    },
  ];
  if (wanted.kind === 'audiobook') {
    lines.push(
      {
        field: 'narrator',
        verdict: verdicts.narrator === 'some' ? 'close' : verdicts.narrator,
        wanted: wanted.narrators.join(', ') || null,
        found: found.narrators.join(', ') || null,
      },
      {
        field: 'recording',
        verdict: wanted.recording === null || found.recording === null ? 'unknown' : wanted.recording === found.recording ? 'same' : 'different',
        wanted: wanted.recording && RECORDING_TEXT[wanted.recording],
        found: found.recording && RECORDING_TEXT[found.recording],
      },
      {
        field: 'duration',
        verdict:
          verdicts.drift === null
            ? 'unknown'
            : Math.abs(verdicts.drift) <= SAME_LENGTH
              ? 'same'
              : Math.abs(verdicts.drift) <= 0.12
                ? 'close'
                : 'different',
        wanted: durationText(wanted.durationSeconds),
        found: found.durationSeconds === null ? null : `${found.durationEstimated ? 'about ' : ''}${durationText(found.durationSeconds)}`,
      },
    );
  }
  lines.push(
    { field: 'language', verdict: verdicts.language, wanted: languageText(wanted.language), found: languageText(found.language) },
    { field: 'format', verdict: 'unknown', wanted: null, found: formatText(found) },
    yearLine(wanted, found, name.year, verdicts.postedEarly),
  );
  return lines;
}

function yearLine(wanted: Edition, found: FoundRelease, foundYear: number | null, postedEarly: boolean): EditionCompareLine {
  const wantedText = wanted.publishedYear === null ? null : String(wanted.publishedYear);
  if (foundYear !== null) {
    const verdict = wanted.publishedYear === null ? 'unknown' : wanted.publishedYear === foundYear ? 'same' : 'different';
    return { field: 'year', verdict, wanted: wantedText, found: String(foundYear) };
  }
  const posted = found.postedAt?.slice(0, 4);
  if (postedEarly && posted)
    return { field: 'year', verdict: 'different', wanted: wantedText, found: `Posted in ${posted}, before this edition came out` };
  return { field: 'year', verdict: 'unknown', wanted: wantedText, found: posted ? `Posted in ${posted}` : null };
}

export function durationText(seconds: number | null): string | null {
  if (!seconds || seconds <= 0) return null;
  const minutes = Math.max(1, Math.round(seconds / MINUTE));
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return [hours > 0 ? `${hours} h` : null, rest > 0 ? `${rest} min` : null].filter(Boolean).join(' ');
}

export function formatText(found: Pick<FoundRelease, 'format' | 'bitrateKbps'>): string | null {
  return [found.format?.toUpperCase(), found.bitrateKbps ? `${found.bitrateKbps} kbps` : null].filter(Boolean).join(', ') || null;
}

const languageNames = new Intl.DisplayNames(['en'], { type: 'language', fallback: 'code' });

function languageText(code: string | null): string | null {
  if (!code) return null;
  try {
    return languageNames.of(code) ?? code;
  } catch {
    return code;
  }
}
