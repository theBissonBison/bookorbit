import { Injectable, Logger } from '@nestjs/common';
import { MetadataProviderKey } from '@bookorbit/types';
import type { BookRequestAvailabilityQuery, BookRequestMediaKind, Edition, EditionSearchResult, EditionSource } from '@bookorbit/types';

import type { RequestUser } from '../../common/types/request-user';
import { normalizeAudibleDomain } from '../../common/utils/metadata-provider-hosts.utils';
import { BookRequestService } from '../book-request/book-request.service';
import { ProviderConfigService } from '../metadata-preferences/provider-config.service';
import type { EditionDraft, FoundEdition, SourceAnswer } from './lib/edition-draft';
import { bookKey, learnWork, matchLevel, readSearchText, workTitle, type LearnedWork, type SearchText } from './lib/edition-match';
import { lendBookRatings, mergeAudiobooks, mergeEbooks } from './lib/edition-merge';
import { rankEditions } from './lib/edition-ranking';
import { AudibleEditionsSource } from './sources/audible-editions.source';
import { LibriVoxEditionsSource } from './sources/librivox-editions.source';
import { OpenLibraryEditionsSource, type FoundWork } from './sources/open-library-editions.source';
import { ProviderEditionsSource } from './sources/provider-editions.source';

export interface EditionSearch {
  query: string;
  author?: string;
  kind: BookRequestMediaKind;
  locale: string;
}

const MAX_EDITIONS = 60;

const TOTAL_BUDGET_MS = 10_000;
/** Audible answers within a second; the rest of the budget is for doing without it. */
const AUDIBLE_BUDGET_MS = 4_000;
/** What the others may add once Audible has answered. */
const AUDIOBOOK_EXTRAS_BUDGET_MS = 4_500;
const AUDIOBOOK_FALLBACK_BUDGET_MS = 4_000;
const NAMING_BUDGET_MS = 2_000;
const WORKS_BUDGET_MS = 6_000;
/** For a series or an author, the editions of several books, fewer of each. */
const MAX_BOOKS_LISTED = 4;
/** The same Apple record over and over, told apart by a date only. */
const MAX_WITHOUT_PUBLISHER = 5;

const CACHE_TTL_MS = 5 * 60_000;
/** Shorter when a source failed or was too slow: by then the metadata cache holds its answer. */
const INCOMPLETE_CACHE_TTL_MS = 60_000;
const MAX_CACHED_SEARCHES = 100;

const AUDIBLE_MARKET_LANGUAGES: Readonly<Record<string, string>> = { de: 'de', fr: 'fr', it: 'it', es: 'es', 'co.jp': 'ja' };

interface CatalogAnswer {
  editions: EditionDraft[];
  sources: EditionSource[];
}

interface CachedSearch {
  answer: Promise<CatalogAnswer>;
  /** Unset while the catalogues are being asked. */
  expiresAt?: number;
}

@Injectable()
export class EditionCatalogService {
  private readonly logger = new Logger(EditionCatalogService.name);
  private readonly cache = new Map<string, CachedSearch>();

  constructor(
    private readonly audible: AudibleEditionsSource,
    private readonly librivox: LibriVoxEditionsSource,
    private readonly openLibrary: OpenLibraryEditionsSource,
    private readonly providers: ProviderEditionsSource,
    private readonly providerConfig: ProviderConfigService,
    private readonly bookRequests: BookRequestService,
  ) {}

  /** Concrete editions of the book somebody typed, best match first, marked with what this user already has or ordered. */
  async search(request: EditionSearch, user: RequestUser): Promise<EditionSearchResult> {
    const { editions, sources } = await this.catalog(request);
    return { kind: request.kind, query: request.query, editions: await this.annotate(editions, user), sources };
  }

  private async catalog(request: EditionSearch): Promise<CatalogAnswer> {
    const languages = await this.languagesOf(request.locale);
    const search = readSearchText(request.query, request.author);
    const key = JSON.stringify([request.kind, search.words.join(' '), languages]);

    const cached = this.cache.get(key);
    if (cached && (cached.expiresAt === undefined || cached.expiresAt > Date.now())) return cached.answer;

    const entry: CachedSearch = { answer: this.ask(request.kind, search, languages) };
    this.cache.delete(key);
    this.cache.set(key, entry);
    if (this.cache.size > MAX_CACHED_SEARCHES) this.cache.delete(this.cache.keys().next().value!);
    try {
      const answer = await entry.answer;
      if (answer.editions.length > 0) {
        entry.expiresAt = Date.now() + (answer.sources.every(({ ok }) => ok) ? CACHE_TTL_MS : INCOMPLETE_CACHE_TTL_MS);
      }
      return answer;
    } finally {
      // Nothing found, or an error: the next search asks again.
      if (entry.expiresAt === undefined && this.cache.get(key) === entry) this.cache.delete(key);
    }
  }

  private async ask(kind: BookRequestMediaKind, search: SearchText, languages: string[]): Promise<CatalogAnswer> {
    const startedAt = Date.now();
    const deadline = startedAt + TOTAL_BUDGET_MS;
    const { answers, found } =
      kind === 'audiobook' ? await this.askForAudiobooks(search, languages, deadline) : await this.askForEbooks(search, languages, deadline);

    const ranked = withoutLookalikes(rankEditions(search, found, languages)).slice(0, MAX_EDITIONS);
    const sources = answers.map(({ key, label, ok, found: { length } }) => ({ key, label, ok, count: length }));
    this.logger.log(
      `[editions.search] [end] kind=${kind} durationMs=${Date.now() - startedAt} resultCount=${ranked.length} failed=${
        sources
          .filter(({ ok }) => !ok)
          .map(({ key }) => key)
          .join('|') || 'none'
      } - editions searched`,
    );
    return { editions: lendBookRatings(ranked.map(({ edition }) => edition)), sources };
  }

  private async askForAudiobooks(
    search: SearchText,
    languages: string[],
    deadline: number,
  ): Promise<{ answers: SourceAnswer[]; found: FoundEdition[] }> {
    const audible = await this.audible.search(search.raw, AUDIBLE_BUDGET_MS);
    const inform = (found: readonly FoundEdition[]) => learnWork(search, rankEditions(search, found, languages));

    if (audible.ok) {
      const work = inform(audible.found);
      const budget = Math.min(AUDIOBOOK_EXTRAS_BUDGET_MS, deadline - Date.now());
      const [librivox, others] = await Promise.all([
        this.librivox.search(work?.title ?? search.raw, budget),
        // AudNexus only repeats what Audible lists.
        this.providers.search('audiobook', providerQuery(search, work), [MetadataProviderKey.AUDIBLE, MetadataProviderKey.AUDNEXUS], budget),
      ]);
      const extra = others.flatMap(({ found }) => found);
      return { answers: [audible, librivox, ...others], found: [...mergeAudiobooks(audible.found, extra), ...librivox.found] };
    }

    const others = await this.providers.search('audiobook', providerQuery(search, null), [MetadataProviderKey.AUDIBLE], AUDIOBOOK_FALLBACK_BUDGET_MS);
    const known = mergeAudiobooks(
      [],
      others.flatMap(({ found }) => found),
    );
    const librivox = await this.librivox.search(inform(known)?.title ?? search.raw, deadline - Date.now());
    return { answers: [audible, librivox, ...others], found: [...known, ...librivox.found] };
  }

  private async askForEbooks(search: SearchText, languages: string[], deadline: number): Promise<{ answers: SourceAnswer[]; found: FoundEdition[] }> {
    const { openLibrary } = await this.providerConfig.getConfig();
    const askingForWorks = openLibrary.enabled ? this.openLibrary.findWorks(search, WORKS_BUDGET_MS) : null;
    const rankedWorks = async () => {
      const works = (await askingForWorks)?.works ?? [];
      // A book says nothing of the ISBNs of its editions, but these are the ones that have it.
      if (search.isbn13) return works;
      const found = works.map(({ book }) => ({ edition: book }));
      return rankEditions(search, found, languages).map(({ edition }) => works.find(({ book }) => book === edition)!);
    };

    // The others want title and author apart, and which word is which takes a catalogue that knows
    // the book. Audible's answers at once; Open Library's is waited for only when Audible's does not help.
    const named = search.isbn13 ? [] : (await this.audible.search(search.raw, NAMING_BUDGET_MS, { homeOnly: true })).found;
    const work =
      learnWork(search, rankEditions(search, named, languages)) ??
      learnWork(
        search,
        (await rankedWorks()).map(({ book }) => ({ edition: book })),
      );

    const [listed, others] = await Promise.all([
      rankedWorks().then((works) => {
        const books = booksToList(search, works);
        return books.length > 0 ? this.openLibrary.listEditions(search, books, languages, deadline - Date.now()) : null;
      }),
      this.providers.search('ebook', providerQuery(search, work), [MetadataProviderKey.OPEN_LIBRARY], deadline - Date.now()),
    ]);

    const answers = [...others];
    if (askingForWorks) {
      const { ok } = await askingForWorks;
      answers.unshift({ key: MetadataProviderKey.OPEN_LIBRARY, label: 'Open Library', ok: ok && (listed?.ok ?? true), found: listed?.found ?? [] });
    }
    return { answers, found: mergeEbooks(answers.flatMap(({ found }) => found)) };
  }

  private async annotate(editions: readonly EditionDraft[], user: RequestUser): Promise<Edition[]> {
    if (editions.length === 0) return [];
    // A library names the book, not the edition: "Bleak House (AmazonClassics Edition)" is looked up as "Bleak House" too.
    const lookups = editions.flatMap((edition, index) =>
      [...new Set([edition.title, workTitle(edition.title)])].map((title) => ({ index, query: availabilityQuery(edition, title) })),
    );
    const states = await this.bookRequests.checkAvailability(
      lookups.map(({ query }) => query),
      user,
    );
    const known = editions.map(() => ({ inLibraryBookId: null as number | null, requestId: null as number | null }));
    for (const [position, { index }] of lookups.entries()) {
      const { ownedBookId, existingRequestId, alreadySubscribed } = states[position];
      known[index].inLibraryBookId ??= ownedBookId;
      if (alreadySubscribed) known[index].requestId ??= existingRequestId;
    }
    return editions.map((edition, index) => ({ ...edition, ...known[index] }));
  }

  /** The languages that are not put behind: that of whoever asks, and that of the shop this server is set to. */
  private async languagesOf(locale: string): Promise<string[]> {
    const { audible } = await this.providerConfig.getConfig();
    const market = AUDIBLE_MARKET_LANGUAGES[normalizeAudibleDomain(audible.domain)] ?? 'en';
    return [...new Set([locale.split('-')[0].toLowerCase(), market])];
  }
}

function providerQuery(search: SearchText, work: LearnedWork | null) {
  if (search.isbn13) return { isbn: search.isbn13 };
  return work ? { title: work.typedTitle, author: work.author } : { title: search.raw };
}

/** The works to list the editions of, grouped by book: the one that was typed, or the first few of a series or an author. */
function booksToList(search: SearchText, ranked: readonly FoundWork[]): FoundWork[][] {
  const books = new Map<string, FoundWork[]>();
  for (const work of ranked) books.set(bookKey(work.book), [...(books.get(bookKey(work.book)) ?? []), work]);
  const isTyped = search.isbn13 !== null || (ranked.length > 0 && matchLevel(search, ranked[0].book) === 'exact');
  return [...books.values()].slice(0, isTyped ? 1 : MAX_BOOKS_LISTED);
}

function withoutLookalikes(ranked: readonly FoundEdition[]): FoundEdition[] {
  let left = MAX_WITHOUT_PUBLISHER;
  return ranked.filter(({ edition }) => edition.kind === 'audiobook' || edition.publisher || left-- > 0);
}

function availabilityQuery(edition: EditionDraft, title: string): BookRequestAvailabilityQuery {
  return {
    title,
    mediaKind: edition.kind,
    author: edition.authors[0],
    isbn13: edition.isbn13 ?? undefined,
    providerKey: edition.provider,
    providerId: edition.providerId,
  };
}
