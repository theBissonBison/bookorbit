import { Injectable, Logger } from '@nestjs/common';

import { normalizeTitleText } from '../../../common/text-match/title-match';
import { readBoundedText } from '../../../common/utils/bounded-response';
import { sanitizeLogValue } from '../../../common/utils/log-sanitize.utils';
import { parsePublishedDateKey, parsePublishedYear } from '../../../common/utils/published-date.utils';
import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { buildRequestSignal } from '../../metadata-fetch/providers/provider-utils';
import { editionDraft, type FoundEdition, type SourceAnswer } from '../lib/edition-draft';
import { workTitle, withoutArticle } from '../lib/edition-match';

const SEARCH_URL = 'https://librivox.org/api/feed/audiobooks/';
const ARCHIVE_SEARCH_URL = 'https://archive.org/advancedsearch.php';
const MAX_RECORDINGS = 20;
/** The extended answer lists every chapter of every recording. */
const MAX_ANSWER_BYTES = 8 * 1024 * 1024;
const MAX_NAMED_READERS = 5;
const VERSION_NOTE = /\s*\((?:version|dramatic reading)[^)]*\)/gi;
const LIFE_DATES = /\s*\(\d{4}\s*[-–][^)]*\)\s*$/;

interface LibriVoxPerson {
  first_name?: string | null;
  last_name?: string | null;
}

interface LibriVoxBook {
  id?: string | number;
  title?: string;
  description?: string | null;
  language?: string | null;
  totaltimesecs?: number | string | null;
  url_iarchive?: string | null;
  authors?: LibriVoxPerson[] | null;
  sections?: Array<{ readers?: Array<{ display_name?: string | null }> | null }> | null;
}

/** LibriVox: public domain books read by volunteers, free to download. */
@Injectable()
export class LibriVoxEditionsSource {
  private readonly logger = new Logger(LibriVoxEditionsSource.name);

  /** `title` is the title of the book alone: the catalogue compares it with the start of its own titles. */
  async search(title: string, timeoutMs: number): Promise<SourceAnswer> {
    const answer = { key: 'librivox', label: 'LibriVox' };
    const wanted = withoutArticle(workTitle(title));
    if (!wanted) return { ...answer, ok: true, found: [] };

    const startedAt = Date.now();
    const deadline = startedAt + timeoutMs;
    try {
      const url = new URL(SEARCH_URL);
      url.searchParams.set('title', `^${wanted}`);
      url.searchParams.set('format', 'json');
      url.searchParams.set('extended', '1');
      url.searchParams.set('limit', String(MAX_RECORDINGS));
      const response = await fetchWithThrottle(url, { signal: buildRequestSignal(timeoutMs) });
      // Its way of saying that it has no such book.
      if (response.status === 404) return { ...answer, ok: true, found: [] };
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const body = JSON.parse(await readBoundedText(response, MAX_ANSWER_BYTES)) as { books?: LibriVoxBook[] };
      if (!Array.isArray(body.books)) throw new Error('answer without books');

      // An entry without a length is a recording still in the making.
      const finished = body.books.filter((book) => Number(book.totaltimesecs) > 0);
      const dates = await this.recordingDates(
        finished.flatMap((book) => archiveIdOf(book) ?? []),
        deadline - Date.now(),
      );
      const found = finished.flatMap((book) => toEdition(book, title, dates));
      this.logger.log(`[editions.librivox] [end] resultCount=${found.length} durationMs=${Date.now() - startedAt} - catalogue answered`);
      return { ...answer, ok: true, found };
    } catch (err) {
      const errorClass = err instanceof Error ? err.name : 'Error';
      const error = err instanceof Error ? err.message : String(err);
      this.logger.warn(
        `[editions.librivox] [fail] durationMs=${Date.now() - startedAt} errorClass=${errorClass} error="${sanitizeLogValue(error)}" - catalogue did not answer`,
      );
      return { ...answer, ok: false, found: [] };
    }
  }

  /**
   * LibriVox states the year of the text it was read from. When the recording came out is known to
   * the Internet Archive, which hosts it and tells for all of them at once. Nice to have, no more.
   */
  private async recordingDates(archiveIds: string[], timeoutMs: number): Promise<Map<string, string>> {
    if (archiveIds.length === 0 || timeoutMs < 200) return new Map();
    try {
      const url = new URL(ARCHIVE_SEARCH_URL);
      url.searchParams.set('q', `identifier:(${archiveIds.join(' OR ')})`);
      url.searchParams.append('fl[]', 'identifier');
      url.searchParams.append('fl[]', 'date');
      url.searchParams.set('rows', String(MAX_RECORDINGS));
      url.searchParams.set('output', 'json');
      const response = await fetchWithThrottle(url, { signal: buildRequestSignal(timeoutMs) });
      if (!response.ok) return new Map();
      const body = JSON.parse(await readBoundedText(response, MAX_ANSWER_BYTES)) as {
        response?: { docs?: Array<{ identifier?: string; date?: string }> };
      };
      return new Map((body.response?.docs ?? []).flatMap(({ identifier, date }) => (identifier && date ? [[identifier, date] as const] : [])));
    } catch {
      return new Map();
    }
  }
}

function toEdition(book: LibriVoxBook, askedTitle: string, dates: ReadonlyMap<string, string>): FoundEdition[] {
  const stated = book.title ?? '';
  const title = stated.replace(VERSION_NOTE, '').trim();
  // It files "The Count of Monte Cristo" without its article.
  const printed = workTitle(askedTitle);
  const sameTitle = normalizeTitleText(withoutArticle(printed)) === normalizeTitleText(withoutArticle(title));
  const archiveId = archiveIdOf(book);
  const recordedAt = archiveId ? dates.get(archiveId) : undefined;

  const edition = editionDraft({
    provider: 'librivox',
    providerLabel: 'LibriVox',
    providerId: String(book.id ?? ''),
    kind: 'audiobook',
    title: sameTitle ? printed : title,
    authors: (book.authors ?? []).map(({ first_name, last_name }) => [first_name, last_name].filter(Boolean).join(' ')),
    narrators: readersOf(book),
    publisher: 'LibriVox',
    publishedDate: parsePublishedDateKey(recordedAt?.slice(0, 10)),
    publishedYear: parsePublishedYear(recordedAt?.slice(0, 10)),
    language: book.language,
    recording: /dramatic reading/i.test(stated) ? 'dramatized' : 'unabridged',
    durationSeconds: Number(book.totaltimesecs),
    coverUrl: archiveId ? `https://archive.org/services/img/${archiveId}` : null,
    description: book.description,
  });
  return edition ? [{ edition }] : [];
}

function readersOf(book: LibriVoxBook): string[] {
  const readers = (book.sections ?? [])
    .flatMap((section) => section.readers ?? [])
    .map((reader) => (reader.display_name ?? '').replace(LIFE_DATES, '').trim());
  const distinct = [...new Set(readers.filter(Boolean))];
  return distinct.length > MAX_NAMED_READERS ? ['Various readers'] : distinct;
}

function archiveIdOf(book: LibriVoxBook): string | null {
  return /archive\.org\/details\/([A-Za-z0-9._-]+)/.exec(book.url_iarchive ?? '')?.[1] ?? null;
}
