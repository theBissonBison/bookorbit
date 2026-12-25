export interface DictionaryDefinition {
  definition: string;
  example?: string | null;
}

export interface DictionaryEntry {
  partOfSpeech: string;
  definitions: DictionaryDefinition[];
  /**
   * The word these senses actually define. Differs from the looked-up word when
   * the lookup followed an inflection pointer ("plural of candelabra") to reach
   * a word that carries a real definition.
   */
  sourceWord: string;
  /** English name of the language these senses belong to. Only when one source was asked for by name. */
  language?: string;
}

export interface DictionaryResult {
  word: string;
  phonetic: string | null;
  audioUrl: string | null;
  entries: DictionaryEntry[];
  provider: "free-dictionary" | "wiktionary";
  /** The page the answer comes from. Only when one source was asked for by name and it has such a page. */
  url?: string;
}

/** What `GET /dictionary` answers for `source=wikipedia`: the opening of an article instead of senses. */
export interface WikipediaSummary {
  title: string;
  extract: string;
  url: string;
  provider: "wikipedia";
}

/** Asked for by name, a source answers alone. Left out, Free Dictionary and then Wiktionary are asked. */
export const DICTIONARY_SOURCES = ["free-dictionary", "wiktionary", "wikipedia"] as const;
export type DictionarySource = (typeof DICTIONARY_SOURCES)[number];
