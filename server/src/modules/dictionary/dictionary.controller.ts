import { Controller, Get, Query } from '@nestjs/common';
import { Throttle } from '@nestjs/throttler';
import type { DictionaryResult, WikipediaSummary } from '@bookorbit/types';

import { DictionaryService } from './dictionary.service';
import { DictionaryQueryDto } from './dto/dictionary-query.dto';

/** The dictionaries behind this route are free public services, so one client may not flood them. */
const LOOKUP_THROTTLE = { default: { limit: 60, ttl: 60_000 } };

@Controller('dictionary')
export class DictionaryController {
  constructor(private readonly dictionary: DictionaryService) {}

  /** What a word means, in the shape the web reader's own dictionary uses. 404 when no dictionary knows it. */
  @Get()
  @Throttle(LOOKUP_THROTTLE)
  lookup(@Query() query: DictionaryQueryDto): Promise<DictionaryResult | WikipediaSummary> {
    return this.dictionary.lookup(query.word, query.lang, query.source);
  }
}
