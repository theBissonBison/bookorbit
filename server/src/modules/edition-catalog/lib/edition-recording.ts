import type { EditionRecording, MetadataCandidate } from '@bookorbit/types';

type Described = Pick<MetadataCandidate, 'title' | 'subtitle' | 'authors' | 'narrators' | 'abridged'>;

/** What a shop says of a recording beyond the fields every catalogue has. */
export interface RecordingHints {
  /** Audible's `format_type`. */
  format?: string | null;
  /** Audible's `content_type`. */
  content?: string | null;
}

const COMPUTER_NARRATOR =
  /\b(?:virtual voice|ai[- ](?:voice|narrat\w*|generated)|digital(?:ly)? (?:voice|narrat\w*)|synthe\w+ voice|text[- ]to[- ]speech|tts)\b/i;
const COMPUTER_TITLE = /\b(?:ai[- ]narrat\w+|virtual voice|digitally narrated)\b/i;
const FULL_CAST = /\bfull[- ]cast\b/i;
/** "Radio" alone would turn a novel like "Radio Silence" into a play. */
const DRAMATIZED_TITLE =
  /\bdramati[sz]|\bdramatic reading\b|\bfull[- ]cast\b|\b(?:audio|radio|bbc) (?:dramas?|plays?|theatre|theater|adaptation|production)\b|\bradio (?:collection|crimes?|comedy)\b|\bbbc radio\b/i;
const SHORTENED = /\babridged\b|\bhighlights?\b|\bexcerpts?\b|\bcondensed\b/i;
const COMPLETE = /\bunabridged\b/i;
const PERFORMED_CONTENT = new Set(['radio/tv program', 'performance']);

export function hasComputerVoice(book: Described): boolean {
  return Boolean(book.narrators?.some((name) => COMPUTER_NARRATOR.test(name))) || COMPUTER_TITLE.test(`${book.title ?? ''} ${book.subtitle ?? ''}`);
}

export function recordingOf(book: Described, hints: RecordingHints = {}): EditionRecording | null {
  const title = `${book.title ?? ''} ${book.subtitle ?? ''}`;
  const format = hints.format?.trim().toLowerCase().replace(/_/g, ' ') ?? '';

  if (book.narrators?.some((name) => FULL_CAST.test(name)) || DRAMATIZED_TITLE.test(title)) return 'dramatized';
  if (PERFORMED_CONTENT.has(hints.content?.trim().toLowerCase() ?? '')) return 'dramatized';
  if (format === 'original recording') return isOwnLecture(book) ? null : 'dramatized';

  if (format === 'unabridged') return 'unabridged';
  if (SHORTENED.test(format)) return 'abridged';
  if (book.abridged === true) return 'abridged';
  if (book.abridged === false && !format) return 'unabridged';
  if (COMPLETE.test(title)) return 'unabridged';
  return /\babridged\b/i.test(title) ? 'abridged' : null;
}

/** A lecture course is an original recording too, but nobody plays a part in it. */
function isOwnLecture({ authors, narrators }: Described): boolean {
  return Boolean(narrators?.length) && narrators!.every((name) => authors?.includes(name));
}
