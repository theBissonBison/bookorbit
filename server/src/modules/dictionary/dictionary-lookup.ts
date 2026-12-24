import * as cheerio from 'cheerio';
import type { DictionaryDefinition, DictionaryEntry, DictionaryResult } from '@bookorbit/types';

/**
 * Word lookups for API clients, by the same rules as the web reader's `useDictionary`: Free Dictionary
 * first for English, then Wiktionary, following a word that is only a form of another to its meaning.
 */

const FREE_DICTIONARY_URL = 'https://api.dictionaryapi.dev/api/v2/entries/en/';
// Only the English Wiktionary has this endpoint. Its answers cover words of every language.
const WIKTIONARY_URL = 'https://en.wiktionary.org/api/rest_v1/page/definition/';
const REQUEST_HEADERS = { Accept: 'application/json', 'User-Agent': 'BookOrbit (self-hosted, modified version)' };
const REQUEST_TIMEOUT_MS = 8_000;

const MAX_DEFINITIONS_PER_ENTRY = 5;
const MAX_LEMMA_DEPTH = 2;
const MAX_LEMMA_LOOKUPS = 3;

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
  definitions: DictionaryDefinition[];
}

export interface ProviderPayload {
  word: string;
  phonetic: string | null;
  blocks: SenseBlock[];
}

type PayloadFetcher = (word: string) => Promise<ProviderPayload | null>;

/** Answers from what a dictionary said before, or loads it. A load that fails must not be remembered. */
export type RememberPayload = (dictionary: string, word: string, load: () => Promise<ProviderPayload | null>) => Promise<ProviderPayload | null>;

/** Null when neither dictionary knows the word. Rejects when one that might know it could not be asked. */
export async function lookUpWord(word: string, language: string, remember: RememberPayload): Promise<DictionaryResult | null> {
  const askFreeDictionary: PayloadFetcher = (candidate) => remember('free-dictionary', candidate, () => fetchFreeDictionary(candidate));
  const askWiktionary: PayloadFetcher = (candidate) => remember(`wiktionary:${language}`, candidate, () => fetchWiktionary(candidate, language));

  let freeDictionaryError: Error | null = null;
  if (language === 'en') {
    try {
      const payload = await askFreeDictionary(word);
      if (payload) return toResult(payload, 'free-dictionary', askFreeDictionary);
    } catch (error) {
      freeDictionaryError = error instanceof Error ? error : new Error(String(error));
    }
  }

  const payload = await askWiktionary(word);
  if (payload) return toResult(payload, 'wiktionary', askWiktionary);
  if (freeDictionaryError) throw freeDictionaryError;
  return null;
}

async function toResult(payload: ProviderPayload, provider: DictionaryResult['provider'], fetchWord: PayloadFetcher): Promise<DictionaryResult> {
  const { word, phonetic } = payload;
  // Free Dictionary still names recordings, but its host no longer has them, and an app is to need no
  // address outside this server. A client can speak the word with a voice from `/tts` instead.
  return { word, phonetic, audioUrl: null, entries: await expandPointers(payload, fetchWord), provider };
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
  // One page covers every language that spells the word this way; only the requested one is wanted.
  const page = recordOf(await fetchJson(WIKTIONARY_URL + encodeURIComponent(word)));
  const blocks = mergeBlocks(
    recordsOf(page?.[language]).map((entry) => ({
      partOfSpeech: textOf(entry.partOfSpeech),
      definitions: recordsOf(entry.definitions)
        .map((sense) => ({ definition: plainText(textOf(sense.definition)), example: firstExample(sense.examples) }))
        .filter((sense) => sense.definition),
    })),
  );
  return blocks.length > 0 ? { word, phonetic: null, blocks } : null;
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
  for (const { partOfSpeech, definitions } of blocks) {
    if (definitions.length === 0) continue;
    const existing = merged.get(partOfSpeech);
    if (existing) existing.definitions.push(...definitions);
    else merged.set(partOfSpeech, { partOfSpeech, definitions: [...definitions] });
  }
  return [...merged.values()];
}

/**
 * The entries of a word and of the words it is a form of ("candelabras", "candelabra", "candelabrum").
 * Only the first sense of a block is followed: a pointer further down is trivia.
 */
async function expandPointers(root: ProviderPayload, fetchWord: PayloadFetcher): Promise<DictionaryEntry[]> {
  const entries: DictionaryEntry[] = [];
  const visited = new Set([root.word.toLowerCase()]);
  const queue = [{ word: root.word, blocks: root.blocks, depth: 0 }];
  let lookups = 0;

  for (let current = queue.shift(); current; current = queue.shift()) {
    for (const { partOfSpeech, definitions } of current.blocks) {
      entries.push({ partOfSpeech, definitions: definitions.slice(0, MAX_DEFINITIONS_PER_ENTRY), sourceWord: current.word });
    }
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
