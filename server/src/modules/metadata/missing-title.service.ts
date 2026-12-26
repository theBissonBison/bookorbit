import { Injectable, Logger, OnApplicationBootstrap } from '@nestjs/common';

import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import { MetadataService } from './metadata.service';

/**
 * Names the books that were added without a title, before the scanner took it from the file. It looks at every start,
 * because it is one cheap query that finds nothing once all books have a title, and a failure only leaves them as they were.
 */
@Injectable()
export class MissingTitleService implements OnApplicationBootstrap {
  private readonly logger = new Logger(MissingTitleService.name);

  constructor(private readonly metadataService: MetadataService) {}

  async onApplicationBootstrap(): Promise<void> {
    const event = 'metadata.missing_titles';
    const startedAt = Date.now();
    try {
      const named = await this.metadataService.fillMissingTitles();
      if (named > 0) this.logger.log(`[${event}] [end] durationMs=${Date.now() - startedAt} named=${named} - untitled books named after their files`);
    } catch (err) {
      const errorClass = err instanceof Error ? err.name : 'Error';
      const errorMessage = sanitizeLogValue(err instanceof Error ? err.message : String(err));
      this.logger.warn(
        `[${event}] [fail] durationMs=${Date.now() - startedAt} errorClass=${errorClass} error="${errorMessage}" - untitled books keep no title`,
      );
    }
  }
}
