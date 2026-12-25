import * as cheerio from 'cheerio';
import type { DictionaryDefinition, DictionaryEntry, DictionaryResult, DictionarySource, WikipediaSummary } from '@bookorbit/types';

/**
 * Word lookups for API clients, by the same rules as the web reader's `useDictionary`: Free Dictionary
 * first for English, then Wiktionary, following a word that is only a form of another to its meaning.
 */

const FREE_DICTIONARY_URL = 'https://api.dictionaryapi.dev/api/v2/entries/en/';
// Only the English Wiktionary has this endpoint. Its answers cover words of every language.
const WIKTIONARY_URL = 'https://en.wiktionary.org/api/rest_v1/page/definition/';
const WIKTIONARY_PAGE_URL = 'https://en.wiktionary.org/wiki/';
/** Wikipedias whose address differs from the code of their language. */
const WIKIPEDIA_CODES: Record<string, string> = { nb: 'no', fil: 'tl' };
const REQUEST_HEADERS = { Accept: 'application/json', 'User-Agent': 'BookOrbit (self-hosted, modified version)' };
const REQUEST_TIMEOUT_MS = 8_000;

const MAX_DEFINITIONS_PER_ENTRY = 5;
const MAX_LEMMA_DEPTH = 2;
const MAX_LEMMA_LOOKUPS = 3;
/** A short word such as "a" is spelled the same in more than a hundred languages. */
const MAX_FOREIGN_ENTRIES = 12;

const FILLER_TERMS = new Set(['a', 'an', 'the', 'and', 'or']);

/**
 * Words allowed before "of" in a gloss such as "simple past and past participle of walk". All of them
 * must be grammatical, so that "Informal form of address used by..." is not taken for a pointer.
 */
const GRAMMAR_TERMS = new Set(
  `
  a an the and or ablative abbreviation accusative acronym active adjective adverb alternate alternative aorist
  archaic attributive augmentative capitalized clipping common comparative conditional conjugation construct
  contraction dated dative declension definite diminutive dual elative essive feminine first-person form forms future
  genitive gerund illative imperative imperfect imperfective indefinite indicative infinitive inflected inflection
  inflections initialism instrumental letter-case locative lowercase masculine misspelling neuter nominative
  nonstandard noun obsolete participle particle partitive passive past perfect perfective pluperfect plural positive
  prepositional present preterite second-person simple singular spelling substantive superlative supine tense
  third-person uppercase verb verbal vocative
`
    .trim()
    .split(/\s+/),
);

const POINTER_PATTERN = /^(?:\([^)]*\)\s*)?([\p{L}\p{M}/ -]+?)\s+of\s+([\p{L}\p{M}][\p{L}\p{M}'’-]*)\s*[.:;,]?$/u;

interface SenseBlock {
  partOfSpeech: string;
  /** English name of the language, where the dictionary covers more than one. */
  language?: string;
  definitions: DictionaryDefinition[];
}

export interface ProviderPayload {
  word: string;
  phonetic: string | null;
  blocks: SenseBlock[];
  /** Senses of words in other languages that are spelled the same way. */
  foreign?: SenseBlock[];
}

type PayloadFetcher = (word: string) => Promise<ProviderPayload | null>;

/** Answers from what a dictionary said before, or loads it. A load that fails must not be remembered. */
export type Remember = <T>(dictionary: string, word: string, load: () => Promise<T | null>) => Promise<T | null>;

/** Null when neither dictionary knows the word. Rejects when one that might know it could not be asked. */
export async function lookUpWord(word: string, language: string, remember: Remember): Promise<DictionaryResult | null> {
  const askFreeDictionary = freeDictionary(remember);
  const askWiktionary = wiktionary(language, remember);

  let freeDictionaryError: Error | null = null;
  if (language === 'en') {
    try {
      const payload = await askFreeDictionary(word);
      if (payload) return toResult(payload, 'free-dictionary', askFreeDictionary);
    } catch (error) {
      freeDictionaryError = error instanceof Error ? error : new Error(String(error));
    }
  }

  const payload = await inEitherCase(word, askWiktionary);
  if (payload && payload.blocks.length > 0) return toResult(payload, 'wiktionary', askWiktionary);
  if (freeDictionaryError) throw freeDictionaryError;
  return null;
}

/** What one source alone says. Null when it does not know the word. */
export async function lookUpSource(
  source: DictionarySource,
  word: string,
  language: string,
  remember: Remember,
): Promise<DictionaryResult | WikipediaSummary | null> {
  if (source === 'wikipedia') return remember(`wikipedia:${language}`, word, () => fetchWikipedia(word, language));
  if (source === 'wiktionary') {
    const askWiktionary = wiktionary(language, remember);
    const payload = await inEitherCase(word, askWiktionary);
    if (!payload) return null;
    const result = await toResult(payload, 'wiktionary', askWiktionary, true);
    const foreign = (payload.foreign ?? []).slice(0, MAX_FOREIGN_ENTRIES).map((block) => toEntry(block, payload.word, true));
    return { ...result, entries: [...result.entries, ...foreign], url: WIKTIONARY_PAGE_URL + encodeURIComponent(payload.word) };
  }
  // Free Dictionary knows only English.
  if (language !== 'en') return null;
  const askFreeDictionary = freeDictionary(remember);
  const payload = await askFreeDictionary(word);
  return payload && toResult(payload, 'free-dictionary', askFreeDictionary);
}

function freeDictionary(remember: Remember): PayloadFetcher {
  return (word) => remember('free-dictionary', word, () => fetchFreeDictionary(word));
}

/** A word that only other languages have is answered with `foreign` senses and no `blocks`. */
function wiktionary(language: string, remember: Remember): PayloadFetcher {
  return (word) => remember(`wiktionary:${language}`, word, () => fetchWiktionary(word, language));
}

/** Wiktionary keeps "Mist" and "mist" apart, but a word that starts a sentence has a capital either way. */
async function inEitherCase(word: string, fetchWord: PayloadFetcher): Promise<ProviderPayload | null> {
  const asWritten = await fetchWord(word);
  const lowered = word.toLowerCase();
  if (asWritten?.blocks.length || lowered === word) return asWritten;
  const inLowerCase = await fetchWord(lowered);
  return inLowerCase?.blocks.length ? inLowerCase : (asWritten ?? inLowerCase);
}

async function toResult(
  payload: ProviderPayload,
  provider: DictionaryResult['provider'],
  fetchWord: PayloadFetcher,
  withLanguage = false,
): Promise<DictionaryResult> {
  const { word, phonetic } = payload;
  // Free Dictionary still names recordings, but its host no longer has them, and an app is to need no
  // address outside this server. A client can speak the word with a voice from `/tts` instead.
  return { word, phonetic, audioUrl: null, entries: await expandPointers(payload, fetchWord, withLanguage), provider };
}

function toEntry(block: SenseBlock, sourceWord: string, withLanguage: boolean): DictionaryEntry {
  const { partOfSpeech, definitions, language } = block;
  const entry: DictionaryEntry = { partOfSpeech, definitions: definitions.slice(0, MAX_DEFINITIONS_PER_ENTRY), sourceWord };
  return withLanguage && language ? { ...entry, language } : entry;
}

async function fetchJson(url: string): Promise<unknown> {
  const response = await fetch(url, { headers: REQUEST_HEADERS, signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS) });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`${new URL(url).hostname} answered ${response.status}`);
  return response.json();
}

async function fetchFreeDictionary(word: string): Promise<ProviderPayload | null> {
  const [entry] = recordsOf(await fetchJson(FREE_DICTIONARY_URL + encodeURIComponent(word)));
  if (!entry) return null;

  const blocks = mergeBlocks(
    recordsOf(entry.meanings).map((meaning) => ({
      partOfSpeech: textOf(meaning.partOfSpeech),
      definitions: recordsOf(meaning.definitions).map((sense) => ({ definition: textOf(sense.definition), example: textOf(sense.example) || null })),
    })),
  );
  if (blocks.length === 0) return null;

  const phonetics = recordsOf(entry.phonetics);
  const spoken = phonetics.find((phonetic) => textOf(phonetic.audio));
  return {
    word: textOf(entry.word) || word,
    phonetic: textOf(spoken?.text) || textOf(entry.phonetic) || textOf(phonetics.find((phonetic) => textOf(phonetic.text))?.text) || null,
    blocks,
  };
}

async function fetchWiktionary(word: string, language: string): Promise<ProviderPayload | null> {
  // One page covers every language that spells the word this way.
  const page = recordOf(await fetchJson(WIKTIONARY_URL + encodeURIComponent(word)));
  if (!page) return null;
  const blocks = wiktionaryBlocks(page[language]);
  const foreign = Object.keys(page)
    .filter((code) => code !== language)
    .flatMap((code) => wiktionaryBlocks(page[code]));
  return blocks.length + foreign.length > 0 ? { word, phonetic: null, blocks, foreign } : null;
}

function wiktionaryBlocks(section: unknown): SenseBlock[] {
  return mergeBlocks(
    recordsOf(section).map((entry) => ({
      partOfSpeech: textOf(entry.partOfSpeech),
      language: textOf(entry.language) || undefined,
      definitions: recordsOf(entry.definitions)
        .map((sense) => ({ definition: plainText(textOf(sense.definition)), example: firstExample(sense.examples) }))
        .filter((sense) => sense.definition),
    })),
  );
}

/** The opening of the article of that name in the Wikipedia of that language. */
async function fetchWikipedia(word: string, language: string): Promise<WikipediaSummary | null> {
  const origin = `https://${WIKIPEDIA_CODES[language] ?? language}.wikipedia.org`;
  const page = recordOf(await fetchJson(`${origin}/api/rest_v1/page/summary/${encodeURIComponent(word)}`));
  const extract = textOf(page?.extract).trim();
  if (!page || !extract) return null;
  const title = textOf(page.title) || word;
  const address = textOf(recordOf(recordOf(page.content_urls)?.desktop)?.page);
  return {
    title,
    extract,
    url: address.startsWith(`${origin}/`) ? address : `${origin}/wiki/${encodeURIComponent(title)}`,
    provider: 'wikipedia',
  };
}

function firstExample(examples: unknown): string | null {
  if (!Array.isArray(examples)) return null;
  const texts = examples.map((example) => (typeof example === 'string' ? example : textOf(recordOf(example)?.text)));
  const first = texts.find((text) => text);
  return first ? plainText(first) : null;
}

function plainText(html: string): string {
  const $ = cheerio.load(html);
  // Wiktionary puts whole style blocks inside some senses.
  $('script, style').remove();
  return $.root().text().replace(/\s+/g, ' ').trim();
}

/** Both dictionaries split a word into one block per origin; a reader wants one per part of speech. */
function mergeBlocks(blocks: SenseBlock[]): SenseBlock[] {
  const merged = new Map<string, SenseBlock>();
  for (const { partOfSpeech, language, definitions } of blocks) {
    if (definitions.length === 0) continue;
    const key = `${language ?? ''}:${partOfSpeech}`;
    const existing = merged.get(key);
    if (existing) existing.definitions.push(...definitions);
    else merged.set(key, { partOfSpeech, language, definitions: [...definitions] });
  }
  return [...merged.values()];
}

/**
 * The entries of a word and of the words it is a form of ("candelabras", "candelabra", "candelabrum").
 * Only the first sense of a block is followed: a pointer further down is trivia.
 */
async function expandPointers(root: ProviderPayload, fetchWord: PayloadFetcher, withLanguage: boolean): Promise<DictionaryEntry[]> {
  const entries: DictionaryEntry[] = [];
  const visited = new Set([root.word.toLowerCase()]);
  const queue = [{ word: root.word, blocks: root.blocks, depth: 0 }];
  let lookups = 0;

  for (let current = queue.shift(); current; current = queue.shift()) {
    for (const block of current.blocks) entries.push(toEntry(block, current.word, withLanguage));
    if (current.depth >= MAX_LEMMA_DEPTH) continue;

    for (const block of current.blocks) {
      const lemma = pointerLemma(block.definitions[0].definition);
      if (!lemma || visited.has(lemma) || lookups >= MAX_LEMMA_LOOKUPS) continue;
      visited.add(lemma);
      lookups += 1;
      // The word itself was found, so a form that cannot be resolved is left out, not an error.
      const found = await fetchWord(lemma).catch(() => null);
      if (found) queue.push({ word: lemma, blocks: found.blocks, depth: current.depth + 1 });
    }
  }
  return entries;
}

/** The word a definition only points at ("plural of candelabra"), or null for a real definition. */
function pointerLemma(definition: string): string | null {
  const match = POINTER_PATTERN.exec(definition.trim());
  if (!match) return null;
  const terms = match[1]
    .toLowerCase()
    .split(/[\s/]+/)
    .filter(Boolean);
  if (!terms.every((term) => GRAMMAR_TERMS.has(term)) || terms.every((term) => FILLER_TERMS.has(term))) return null;
  return match[2].toLowerCase();
}

function textOf(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function recordOf(value: unknown): Record<string, unknown> | null {
  return typeof value === 'object' && value !== null ? (value as Record<string, unknown>) : null;
}

function recordsOf(value: unknown): Record<string, unknown>[] {
  return Array.isArray(value) ? value.map(recordOf).filter((record) => record !== null) : [];
}
