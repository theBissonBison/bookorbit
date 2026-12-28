import { BadRequestException, HttpStatus } from '@nestjs/common';
import { canonicalizeBookRequestIsbn, isBookRequestMediaKind, languageSubtagOf, toRequestLanguage } from '@bookorbit/types';
import type { Edition, EditionRecording } from '@bookorbit/types';

import { htmlToPlainText } from '../../../common/utils/html-to-text.utils';
import type { BookRequestRow } from '../../../db/schema';

const MAX_TITLE = 500;
const MAX_NAME = 255;
const MAX_NAMES = 50;
const MAX_DESCRIPTION = 4_000;
const MAX_URL = 2_048;
const MAX_SECONDS = 5_000 * 3_600;
const RECORDINGS: readonly EditionRecording[] = ['unabridged', 'abridged', 'dramatized'];

/**
 * The edition somebody picked, as their app sends it back. It came from this server and comes from a
 * client, so everything in it is read again: what is no text, number or list becomes nothing, and
 * what is too long is cut. Fields nobody knows are left out rather than refused, because an app may
 * be older or newer than the server.
 */
export function parseEdition(value: unknown): Edition {
  const raw = (typeof value === 'object' && value !== null && !Array.isArray(value) ? value : {}) as Record<string, unknown>;

  const title = text(raw.title, MAX_TITLE);
  if (!title) throw invalid('The edition needs a title');
  const kind = typeof raw.kind === 'string' ? raw.kind : '';
  if (!isBookRequestMediaKind(kind)) throw invalid('The edition has to be an ebook or an audiobook');
  const provider = text(raw.provider, 50);
  const providerId = text(raw.providerId, MAX_NAME);
  if (!provider || !providerId) throw invalid('The edition has to name the catalogue it comes from');

  const publishedDate = date(raw.publishedDate);
  const recording = RECORDINGS.find((name) => name === raw.recording) ?? null;
  const asin = text(raw.asin, 20)?.toUpperCase() ?? null;
  const language = text(raw.language, 40);

  return {
    key: `${provider}:${providerId}`,
    provider,
    providerLabel: text(raw.providerLabel, 100) ?? provider,
    providerId,
    kind,
    title,
    subtitle: text(raw.subtitle, MAX_TITLE),
    authors: names(raw.authors),
    narrators: names(raw.narrators),
    publisher: text(raw.publisher, MAX_NAME),
    publishedYear: whole(raw.publishedYear, 1000, 2200) ?? (publishedDate ? Number(publishedDate.slice(0, 4)) : null),
    publishedDate,
    language: languageSubtagOf(language) ?? toRequestLanguage(language),
    recording,
    computerVoice: raw.computerVoice === true,
    durationSeconds: whole(raw.durationSeconds, 1, MAX_SECONDS),
    pageCount: whole(raw.pageCount, 1, 100_000),
    isbn13: canonicalizeBookRequestIsbn(null, text(raw.isbn13, 20)),
    asin: asin && /^[A-Z0-9]{10}$/.test(asin) ? asin : null,
    seriesName: text(raw.seriesName, MAX_TITLE),
    seriesIndex: text(typeof raw.seriesIndex === 'number' ? String(raw.seriesIndex) : raw.seriesIndex, 20),
    coverUrl: httpsUrl(raw.coverUrl),
    description: typeof raw.description === 'string' ? description(raw.description) : null,
    rating: decimal(raw.rating, 0, 5),
    ratingCount: whole(raw.ratingCount, 0, 1_000_000_000),
    ratingFor: raw.ratingFor === 'edition' || raw.ratingFor === 'book' ? raw.ratingFor : null,
    inLibraryBookId: null,
    requestId: null,
  };
}

/** What a request made on the website or by another app says about the edition it wants, which is less. */
export function editionFromRequest(request: BookRequestRow): Edition {
  const provider = request.providerKey ?? 'request';
  const providerId = request.providerId ?? String(request.id);
  return {
    key: `${provider}:${providerId}`,
    provider,
    providerLabel: request.metadataSources?.find((source) => source.providerKey === provider)?.providerLabel ?? provider,
    providerId,
    kind: request.mediaKind === 'audiobook' ? 'audiobook' : 'ebook',
    title: request.title,
    subtitle: request.subtitle,
    authors: request.authors ?? [],
    narrators: [],
    publisher: null,
    publishedYear: request.publishedYear,
    publishedDate: null,
    language: request.language,
    recording: null,
    computerVoice: false,
    durationSeconds: null,
    pageCount: null,
    isbn13: canonicalizeBookRequestIsbn(request.isbn10, request.isbn13),
    asin: null,
    seriesName: request.seriesName,
    seriesIndex: request.seriesIndex === null ? null : String(request.seriesIndex),
    coverUrl: request.coverUrl?.startsWith('https://') ? request.coverUrl : null,
    description: null,
    rating: null,
    ratingCount: null,
    ratingFor: null,
    inLibraryBookId: null,
    requestId: null,
  };
}

function invalid(message: string): BadRequestException {
  return new BadRequestException({ message, errorCode: 'EDITION_INVALID', statusCode: HttpStatus.BAD_REQUEST });
}

function text(value: unknown, limit: number): string | null {
  if (typeof value !== 'string') return null;
  const cleaned = value
    .slice(0, limit * 4)
    .replace(/\p{C}+/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return cleaned.slice(0, limit).trim() || null;
}

function description(value: string): string | null {
  return (
    htmlToPlainText(value.slice(0, MAX_DESCRIPTION * 2), { preserveLineBreaks: true })
      .slice(0, MAX_DESCRIPTION)
      .trim() || null
  );
}

function names(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  const cleaned = value
    .slice(0, MAX_NAMES)
    .map((name) => text(name, MAX_NAME))
    .filter((name) => name !== null);
  return [...new Set(cleaned)];
}

function decimal(value: unknown, min: number, max: number): number | null {
  return typeof value === 'number' && value >= min && value <= max ? value : null;
}

function whole(value: unknown, min: number, max: number): number | null {
  const number = decimal(value, min, max);
  return number === null ? null : Math.round(number);
}

function date(value: unknown): string | null {
  const day = typeof value === 'string' ? /^(\d{4})-\d{2}-\d{2}/.exec(value)?.[0] : undefined;
  if (!day) return null;
  const parsed = new Date(`${day}T00:00:00Z`);
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().startsWith(day) ? day : null;
}

function httpsUrl(value: unknown): string | null {
  if (typeof value !== 'string' || value.length > MAX_URL) return null;
  try {
    const url = new URL(value);
    return url.protocol === 'https:' && !url.username && !url.password ? url.href : null;
  } catch {
    return null;
  }
}
