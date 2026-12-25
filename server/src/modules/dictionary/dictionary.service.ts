import { BadGatewayException, Injectable, Logger, NotFoundException } from '@nestjs/common';
import { languageSubtagOf, type DictionaryResult, type DictionarySource, type WikipediaSummary } from '@bookorbit/types';

import { StatsCache } from '../../common/cache/stats-cache';
import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import { lookUpSource, lookUpWord, type Remember } from './dictionary-lookup';

const CACHE_TTL_MS = 24 * 60 * 60 * 1000;
const CACHE_MAX_PAGES = 2_000;

@Injectable()
export class DictionaryService {
  private readonly logger = new Logger(DictionaryService.name);
  private readonly cache = new StatsCache({ ttlMs: CACHE_TTL_MS, maxEntries: CACHE_MAX_PAGES });

  lookup(word: string, lang?: string): Promise<DictionaryResult>;
  lookup(word: string, lang?: string, source?: DictionarySource): Promise<DictionaryResult | WikipediaSummary>;
  async lookup(word: string, lang?: string, source?: DictionarySource): Promise<DictionaryResult | WikipediaSummary> {
    const language = languageSubtagOf(lang) ?? 'en';
    const result = await this.ask(word, language, source);
    if (!result) throw new NotFoundException({ message: 'No definition found for this word', errorCode: 'DICTIONARY_WORD_NOT_FOUND' });
    return result;
  }

  private async ask(word: string, language: string, source?: DictionarySource): Promise<DictionaryResult | WikipediaSummary | null> {
    const startMs = Date.now();
    const remember: Remember = (dictionary, entry, load) => this.cache.get(dictionary, entry, load);
    try {
      return await (source ? lookUpSource(source, word, language, remember) : lookUpWord(word, language, remember));
    } catch (error) {
      const errorClass = error instanceof Error ? error.constructor.name : 'UnknownError';
      const message = sanitizeLogValue(error instanceof Error ? error.message : String(error));
      this.logger.warn(
        `[dictionary.lookup] [fail] language=${language} source=${source ?? 'any'} durationMs=${Date.now() - startMs} errorClass=${errorClass} error="${message}" - dictionary service could not be reached`,
      );
      throw new BadGatewayException({ message: 'The dictionary service could not be reached', errorCode: 'DICTIONARY_UNAVAILABLE' });
    }
  }
}
