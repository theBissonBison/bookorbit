import { Injectable, Logger } from '@nestjs/common';
import { MetadataProviderKey } from '@bookorbit/types';

import { readBoundedText } from '../../../common/utils/bounded-response';
import { sanitizeLogValue } from '../../../common/utils/log-sanitize.utils';
import { parsePublishedYear } from '../../../common/utils/published-date.utils';
import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { buildRequestSignal } from '../../metadata-fetch/providers/provider-utils';
import { compareOrder, editionDraft, type EditionDraft, type FoundEdition } from '../lib/edition-draft';
import { matchLevel, type SearchText } from '../lib/edition-match';
import { publisherKey } from '../lib/edition-merge';

const BASE_URL = 'https://openlibrary.org';
const PROVIDER = { provider: MetadataProviderKey.OPEN_LIBRARY, providerLabel: 'Open Library', kind: 'ebook' } as const;
const MAX_WORKS = 20;
const WORK_FIELDS = 'key,title,subtitle,author_name,first_publish_year,edition_count,cover_i,ratings_average,ratings_count';
/** One book is often filed as several works; the largest ones hold nearly every edition. */
const MAX_WORKS_PER_BOOK = 2;
const EDITIONS_PER_WORK = 300;
const MAX_EDITIONS = 25;
const MIN_EDITIONS_PER_BOOK = 6;
const MAX_PER_PUBLISHER = 2;
const MAX_ANSWER_BYTES = 8 * 1024 * 1024;

const NOT_FOR_READING = /audi(?:o|ble)|\bcd\b|cassette|mp3|braille|large[- ]print|thorndike|microform|calendar/i;
/** Houses that print scans of old copies and anything uploaded to them: real editions, but nobody looks for theirs first. */
const PRINT_ON_DEMAND =
  /arkose|palala|wentworth|franklin classics|creative media|nabu|biblio(?:bazaar|life)|kessinger|forgotten books|sagwan|andesite|scholar'?s choice|hard ?press|book on demand|independently published|createspace|lulu|blurb|amazon digital|independent publ/i;

interface SearchDoc {
  key: string;
  title?: string;
  subtitle?: string;
  author_name?: string[];
  first_publish_year?: number;
  edition_count?: number;
  cover_i?: number;
  ratings_average?: number;
  ratings_count?: number;
}

interface WorkEdition {
  key?: string;
  title?: string;
  subtitle?: string;
  publishers?: string[];
  publish_date?: string;
  physical_format?: string;
  languages?: Array<{ key?: string }>;
  isbn_13?: string[];
  isbn_10?: string[];
  number_of_pages?: number;
  covers?: number[];
}

export interface FoundWork {
  key: string;
  editionCount: number;
  /** The book as such: its first year and its rating, and no publisher. */
  book: EditionDraft;
}

/** Open Library: free, without a key, and the one catalogue that lists the editions of a work. */
@Injectable()
export class OpenLibraryEditionsSource {
  private readonly logger = new Logger(OpenLibraryEditionsSource.name);

  async findWorks(search: SearchText, timeoutMs: number): Promise<{ ok: boolean; works: FoundWork[] }> {
    const query = new URLSearchParams({
      q: search.isbn13 ? `isbn:${search.isbn13}` : search.words.join(' '),
      limit: String(MAX_WORKS),
      fields: WORK_FIELDS,
    });
    const body = await this.ask<{ docs?: SearchDoc[] }>('works', `/search.json?${query}`, timeoutMs);
    if (!Array.isArray(body?.docs)) return { ok: false, works: [] };
    return { ok: true, works: body.docs.flatMap(toWork) };
  }

  /** Editions of each of these books, given as the works it is filed under: the ones a reader would recognise first. */
  async listEditions(
    search: SearchText,
    books: ReadonlyArray<readonly FoundWork[]>,
    languages: readonly string[],
    timeoutMs: number,
  ): Promise<{ ok: boolean; found: FoundEdition[] }> {
    const limit = Math.max(MIN_EDITIONS_PER_BOOK, Math.floor(MAX_EDITIONS / books.length));
    const answers = await Promise.all(
      books.map(async (works) => {
        const largest = [...works].sort((a, b) => b.editionCount - a.editionCount).slice(0, MAX_WORKS_PER_BOOK);
        const lists = await Promise.all(
          largest.map(({ key }) => this.ask<{ entries?: WorkEdition[] }>('editions', `${key}/editions.json?limit=${EDITIONS_PER_WORK}`, timeoutMs)),
        );
        const { book } = largest[0];
        const editions = lists.flatMap((list) => list?.entries ?? []).flatMap((entry) => toEdition(entry, book));
        return {
          ok: lists.every((list) => Array.isArray(list?.entries)),
          found: choose(
            editions.filter((edition) => namesTheBook(edition, book, search)),
            languages,
            limit,
          ).map((edition) => ({ edition, sameWork: true })),
        };
      }),
    );
    return { ok: answers.every(({ ok }) => ok), found: answers.flatMap(({ found }) => found) };
  }

  private async ask<T>(op: string, path: string, timeoutMs: number): Promise<T | null> {
    const startedAt = Date.now();
    try {
      const response = await fetchWithThrottle(`${BASE_URL}${path}`, { signal: buildRequestSignal(timeoutMs) });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const body = JSON.parse(await readBoundedText(response, MAX_ANSWER_BYTES)) as T;
      this.logger.log(`[editions.open_library] [end] op=${op} durationMs=${Date.now() - startedAt} - catalogue answered`);
      return body;
    } catch (err) {
      const errorClass = err instanceof Error ? err.name : 'Error';
      const error = err instanceof Error ? err.message : String(err);
      this.logger.warn(
        `[editions.open_library] [fail] op=${op} durationMs=${Date.now() - startedAt} errorClass=${errorClass} error="${sanitizeLogValue(error)}" - catalogue did not answer`,
      );
      return null;
    }
  }
}

function toWork(doc: SearchDoc): FoundWork[] {
  if (!/^\/works\/OL\d+W$/.test(doc.key)) return [];
  const book = editionDraft({
    ...PROVIDER,
    providerId: idOf(doc.key)!,
    title: tidy(doc.title) ?? '',
    subtitle: tidy(doc.subtitle),
    authors: doc.author_name,
    publishedYear: doc.first_publish_year,
    coverUrl: coverUrl(doc.cover_i),
    rating: doc.ratings_average,
    ratingCount: doc.ratings_count,
    ratingFor: 'book',
  });
  return book ? [{ key: doc.key, editionCount: doc.edition_count ?? 0, book }] : [];
}

function toEdition(entry: WorkEdition, work: EditionDraft): EditionDraft[] {
  if (NOT_FOR_READING.test(`${entry.physical_format ?? ''} ${entry.title ?? ''} ${entry.publishers?.[0] ?? ''}`)) return [];
  const publishedYear = parsePublishedYear(entry.publish_date);
  // Without a publisher and a year it can't be told from the next one.
  if (!entry.publishers?.[0] || !publishedYear) return [];
  const edition = editionDraft({
    ...PROVIDER,
    providerId: idOf(entry.key) ?? '',
    title: tidy(entry.title) ?? work.title,
    subtitle: tidy(entry.subtitle),
    authors: work.authors,
    publisher: tidy(entry.publishers[0]),
    publishedYear,
    language: entry.languages?.length === 1 ? idOf(entry.languages[0].key) : null,
    pageCount: entry.number_of_pages,
    isbn13: isbnOf([...(entry.isbn_13 ?? []), ...(entry.isbn_10 ?? [])]),
    coverUrl: coverUrl(entry.covers?.find((cover) => cover > 0)),
    rating: work.rating,
    ratingCount: work.ratingCount,
    ratingFor: 'book',
  });
  return edition ? [edition] : [];
}

/** Volumes of "Works of Charles Dickens" are filed here too; a translation rightly has another title. */
function namesTheBook(edition: EditionDraft, book: EditionDraft, search: SearchText): boolean {
  if (edition.language && edition.language !== 'en') return true;
  return matchLevel(search, { ...edition, subtitle: null }) !== 'none' || edition.title.toLowerCase().includes(book.title.toLowerCase());
}

/** A few editions out of hundreds: known houses before print on demand, recent before old, not all from one publisher. */
function choose(editions: readonly EditionDraft[], languages: readonly string[], limit: number): EditionDraft[] {
  const readable = (edition: EditionDraft) => !edition.language || languages.includes(edition.language);
  const order = (edition: EditionDraft) => [
    PRINT_ON_DEMAND.test(edition.publisher ?? '') ? 1 : 0,
    edition.isbn13 ? 0 : 1,
    -[edition.coverUrl, edition.pageCount, edition.language].filter(Boolean).length,
    -(edition.publishedYear ?? 0),
  ];
  const sorted = editions.map((edition) => ({ edition, order: order(edition) })).sort((a, b) => compareOrder(a.order, b.order));

  const perPublisher = new Map<string, number>();
  let foreignLeft = Math.floor(limit / 4);
  const chosen: EditionDraft[] = [];
  for (const { edition } of sorted) {
    if (chosen.length >= limit) break;
    const publisher = publisherKey(edition.publisher);
    const known = perPublisher.get(publisher) ?? 0;
    if (known >= MAX_PER_PUBLISHER || (!readable(edition) && foreignLeft === 0)) continue;
    perPublisher.set(publisher, known + 1);
    if (!readable(edition)) foreignLeft -= 1;
    chosen.push(edition);
  }
  return chosen;
}

/** Library records end titles with the punctuation of a catalogue card. */
function tidy(value: string | undefined): string | undefined {
  return value?.replace(/[\s:;,/.]+$/, '').trim() || undefined;
}

function idOf(key: string | undefined): string | undefined {
  return key?.split('/').at(-1) || undefined;
}

function isbnOf(values: readonly string[] | undefined): string | undefined {
  return values?.find((value) => value.replace(/\D/g, '').length === 13) ?? values?.[0];
}

function coverUrl(id: number | undefined): string | undefined {
  return id && id > 0 ? `https://covers.openlibrary.org/b/id/${id}-L.jpg` : undefined;
}
