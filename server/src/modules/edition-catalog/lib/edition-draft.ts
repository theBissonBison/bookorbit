import { languageSubtagOf, MetadataProviderKey } from '@bookorbit/types';
import type { BookRequestMediaKind, Edition, MetadataCandidate } from '@bookorbit/types';

import { canonicalIsbn13 } from '../../../common/text-match/isbn-normalize';
import { isPublishedDateKey, publishedYearFromDateKey } from '../../../common/utils/published-date.utils';
import { stripHtml } from '../../metadata-fetch/providers/provider-utils';
import { hasComputerVoice, recordingOf } from './edition-recording';

/** An edition before it is looked up in the library and among the orders of whoever asks. */
export type EditionDraft = Omit<Edition, 'inLibraryBookId' | 'requestId'>;

export interface FoundEdition {
  edition: EditionDraft;
  /** The catalogue itself files it under the work that was searched for, so a title in another language still belongs. */
  sameWork?: boolean;
}

/** What one catalogue contributed. */
export interface SourceAnswer {
  key: string;
  label: string;
  /** False when it failed or did not finish in time; what it had by then is still in `found`. */
  ok: boolean;
  found: FoundEdition[];
}

/** Sorts by several criteria: the first number that differs decides, the smaller one first. */
export function compareOrder(a: readonly number[], b: readonly number[]): number {
  for (const [index, value] of a.entries()) {
    if (value !== b[index]) return value - b[index];
  }
  return 0;
}

const MAX_TITLE = 500;
const MAX_NAME = 200;
const MAX_NAMES = 20;
const MAX_DESCRIPTION = 1200;
/** Catalogues give a far future date to what is withdrawn or not planned yet. */
const MAX_YEARS_AHEAD = 3;

/** "Richard Maxwell - introduction", "Klaus Fritz - Übersetzer": somebody who worked on the book without writing it. */
const CONTRIBUTOR_ROLE =
  /\s+[-–—]\s+(?:[\p{L} ]+ and )?(?:translat|übersetz|tradu|vertal|översätt|introduct|foreword|afterword|preface|edit|illustrat|contribut|adapt|annotat|abridg|narrat)[\p{L} ]*$/iu;

export type EditionFacts = Pick<Edition, 'provider' | 'providerLabel' | 'providerId' | 'kind' | 'title'> & {
  [K in Exclude<keyof EditionDraft, 'key' | 'provider' | 'providerLabel' | 'providerId' | 'kind' | 'title' | 'recording' | 'computerVoice'>]?:
    EditionDraft[K] | undefined;
} & Partial<Pick<Edition, 'recording' | 'computerVoice'>>;

/** Fills in what is missing and bounds every text. Null for a record that has no title or id. */
export function editionDraft(facts: EditionFacts): EditionDraft | null {
  const title = text(facts.title, MAX_TITLE);
  if (!title || !facts.providerId) return null;
  const publishedDate = facts.publishedDate && isPublishedDateKey(facts.publishedDate) ? facts.publishedDate : null;
  const year = facts.publishedYear ?? (publishedDate ? publishedYearFromDateKey(publishedDate) : null);
  const planned = year !== null && year <= new Date().getFullYear() + MAX_YEARS_AHEAD;
  const rated = typeof facts.rating === 'number' && facts.rating > 0 && facts.rating <= 5 && facts.ratingCount !== 0;

  return {
    key: `${facts.provider}:${facts.providerId}`,
    provider: facts.provider,
    providerLabel: facts.providerLabel,
    providerId: facts.providerId,
    kind: facts.kind,
    title,
    subtitle: text(facts.subtitle, MAX_TITLE),
    authors: authorsOf(facts.authors),
    narrators: names(facts.narrators),
    publisher: text(facts.publisher, MAX_NAME),
    publishedYear: planned ? year : null,
    // The first of January is how catalogues write a year they know no more of.
    publishedDate: planned && !publishedDate?.endsWith('-01-01') ? publishedDate : null,
    language: languageCode(facts.language),
    recording: facts.recording ?? null,
    computerVoice: facts.computerVoice ?? false,
    durationSeconds: positive(facts.durationSeconds),
    pageCount: positive(facts.pageCount),
    isbn13: canonicalIsbn13(facts.isbn13) ?? null,
    asin: facts.asin ?? null,
    seriesName: text(facts.seriesName, MAX_NAME),
    seriesIndex: facts.seriesIndex ?? null,
    coverUrl: secureUrl(facts.coverUrl),
    description: description(facts.description),
    rating: rated ? Math.round(facts.rating! * 100) / 100 : null,
    ratingCount: rated ? (facts.ratingCount ?? null) : null,
    ratingFor: rated ? (facts.ratingFor ?? 'book') : null,
  };
}

/** Goodreads and others file recordings among the printed editions. */
const AUDIO_PUBLISHER = /\baudi(?:o\w*|ble)\b/i;

/** A metadata candidate as an edition of `kind`. */
export function draftFromCandidate(
  candidate: MetadataCandidate,
  options: { kind: BookRequestMediaKind; providerLabel: string; ratingFor: 'edition' | 'book' } & Partial<Pick<EditionFacts, 'recording'>>,
): EditionDraft | null {
  const { kind } = options;
  const title = (candidate.title ?? '').replace(/\s*[([](?:un)?abridged[)\]]\s*$/i, '');
  const audio = kind === 'audiobook';
  // Of a recording only what it says about the book is of use to somebody who wants to read.
  const isRecording = !audio && AUDIO_PUBLISHER.test(candidate.publisher ?? '');
  return editionDraft({
    provider: candidate.provider,
    providerLabel: options.providerLabel,
    providerId: candidate.providerId,
    kind,
    title,
    subtitle: candidate.subtitle,
    authors: candidate.provider === MetadataProviderKey.ITUNES ? candidate.authors?.flatMap(splitArtists) : candidate.authors,
    narrators: audio ? candidate.narrators : [],
    publisher: isRecording ? null : candidate.publisher,
    publishedYear: isRecording ? null : candidate.publishedYear,
    publishedDate: isRecording ? null : candidate.publishedDate,
    language: candidate.language,
    recording: audio ? (options.recording ?? recordingOf(candidate)) : null,
    computerVoice: audio && hasComputerVoice(candidate),
    durationSeconds: audio ? candidate.durationSeconds : null,
    pageCount: audio || isRecording ? null : candidate.pageCount,
    isbn13: isRecording ? null : (canonicalIsbn13(candidate.isbn13) ?? canonicalIsbn13(candidate.isbn10)),
    asin: candidate.audibleId,
    seriesName: candidate.seriesName,
    seriesIndex: candidate.seriesIndex,
    coverUrl: candidate.coverUrl,
    description: candidate.description,
    rating: candidate.communityRating,
    ratingCount: candidate.communityRatingCount,
    ratingFor: options.ratingFor,
  });
}

/** ISO 639-1 for a tag, a three-letter code or a name, "mandarin_chinese" included. */
export function languageCode(value: string | null | undefined): string | null {
  const name = value?.replace(/_/g, ' ').trim();
  if (!name) return null;
  const code = languageSubtagOf(name) ?? languageSubtagOf(name.split(' ').at(-1));
  return code?.length === 2 ? code : null;
}

/** Apple credits everybody in one text: "Charles Dickens, Michael Slater & Nicola Bradbury". */
function splitArtists(credit: string): string[] {
  return credit.split(/\s*&\s*|\s*,(?!\s*(?:jr|sr|ph\.?d|m\.?d|esq|i{2,3}|iv)\b)\s*/i);
}

function authorsOf(values: readonly string[] | null | undefined): string[] {
  const all = names(values);
  const writers = all.filter((name) => !CONTRIBUTOR_ROLE.test(name));
  return writers.length > 0 ? writers : all;
}

function names(values: readonly string[] | null | undefined): string[] {
  return [...new Set((values ?? []).flatMap((value) => text(value, MAX_NAME) ?? []))].slice(0, MAX_NAMES);
}

function text(value: string | null | undefined, max: number): string | null {
  const clean = value?.replace(/\s+/g, ' ').trim();
  return clean ? clean.slice(0, max) : null;
}

function description(value: string | null | undefined): string | null {
  const clean = value ? stripHtml(value) : '';
  if (clean.length <= MAX_DESCRIPTION) return clean || null;
  const cut = clean.slice(0, MAX_DESCRIPTION - 1);
  const lastSpace = cut.lastIndexOf(' ');
  return `${(lastSpace > MAX_DESCRIPTION / 2 ? cut.slice(0, lastSpace) : cut).replace(/[\s,;:]+$/, '')}…`;
}

/** Google Books writes http addresses for pictures it also has under https, and phones refuse the former. */
function secureUrl(value: string | null | undefined): string | null {
  return value && /^https?:\/\//i.test(value) ? value.replace(/^http:/i, 'https:') : null;
}

function positive(value: number | null | undefined): number | null {
  return typeof value === 'number' && Number.isFinite(value) && value > 0 ? Math.round(value) : null;
}
