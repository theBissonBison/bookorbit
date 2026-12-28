import { Inject, Injectable, Logger } from '@nestjs/common';
import type { ConfigType } from '@nestjs/config';
import { MetadataProviderKey } from '@bookorbit/types';

import { sanitizeLogValue } from '../../../common/utils/log-sanitize.utils';
import { audibleApiOrigin } from '../../../common/utils/metadata-provider-hosts.utils';
import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { ProviderThrottleError } from '../../metadata-fetch/provider-throttle.error';
import { ProviderThrottleTracker } from '../../metadata-fetch/provider-throttle.tracker';
import { mapAudibleProduct } from '../../metadata-fetch/providers/audible/audible.mapper';
import type { AudibleProduct } from '../../metadata-fetch/providers/audible/audible.types';
import { buildRequestSignal } from '../../metadata-fetch/providers/provider-utils';
import { ProviderConfigService } from '../../metadata-preferences/provider-config.service';
import { editionCatalogConfig } from '../edition-catalog.config';
import { draftFromCandidate, type FoundEdition, type SourceAnswer } from '../lib/edition-draft';
import { recordingOf } from '../lib/edition-recording';

const MAX_PRODUCTS = 50;
const RESPONSE_GROUPS = 'product_desc,product_extended_attrs,media,product_attrs,series,rating';
/** Podcasts and their episodes are listed among the books. */
const NOT_A_BOOK = /podcast|periodical|newspaper|magazine/i;

type CatalogProduct = AudibleProduct & { content_type?: string; content_delivery_type?: string };

/**
 * Audible's public catalogue, asked for every version of a book. The metadata provider of the same
 * name keeps ten hits and drops how a recording was made, which is the very thing to choose by here.
 * It is asked whether or not that provider is switched on: that switch is about filling in metadata.
 */
@Injectable()
export class AudibleEditionsSource {
  private readonly logger = new Logger(AudibleEditionsSource.name);

  constructor(
    private readonly providerConfig: ProviderConfigService,
    private readonly throttleTracker: ProviderThrottleTracker,
    @Inject(editionCatalogConfig.KEY) private readonly config: ConfigType<typeof editionCatalogConfig>,
  ) {}

  async search(query: string, timeoutMs: number): Promise<SourceAnswer> {
    const answer = { key: MetadataProviderKey.AUDIBLE, label: 'Audible' };
    if (this.throttleTracker.isThrottled(MetadataProviderKey.AUDIBLE)) return { ...answer, ok: false, found: [] };

    const startedAt = Date.now();
    try {
      const url = new URL('/1.0/catalog/products', await this.origin());
      url.searchParams.set('num_results', String(MAX_PRODUCTS));
      url.searchParams.set('keywords', query);
      url.searchParams.set('response_groups', RESPONSE_GROUPS);
      url.searchParams.set('image_sizes', '500,1024');
      const response = await fetchWithThrottle(url, { signal: buildRequestSignal(timeoutMs) });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const body = (await response.json()) as { products?: CatalogProduct[] };
      if (!Array.isArray(body.products)) throw new Error('answer without products');

      this.throttleTracker.clearOnSuccess(MetadataProviderKey.AUDIBLE);
      const found = body.products.flatMap(toEdition);
      this.logger.log(`[editions.audible] [end] resultCount=${found.length} durationMs=${Date.now() - startedAt} - catalogue answered`);
      return { ...answer, ok: true, found };
    } catch (err) {
      if (err instanceof ProviderThrottleError) this.throttleTracker.record(MetadataProviderKey.AUDIBLE, err.retryAfterSeconds);
      const errorClass = err instanceof Error ? err.name : 'Error';
      const error = err instanceof Error ? err.message : String(err);
      this.logger.warn(
        `[editions.audible] [fail] durationMs=${Date.now() - startedAt} errorClass=${errorClass} error="${sanitizeLogValue(error)}" - catalogue did not answer`,
      );
      return { ...answer, ok: false, found: [] };
    }
  }

  private async origin(): Promise<string> {
    return this.config.audibleUrl ?? audibleApiOrigin((await this.providerConfig.getConfig()).audible.domain);
  }
}

function toEdition(product: CatalogProduct): FoundEdition[] {
  if (NOT_A_BOOK.test(`${product.content_type ?? ''} ${product.content_delivery_type ?? ''}`)) return [];
  const candidate = mapAudibleProduct(product);
  const edition = draftFromCandidate(candidate, {
    kind: 'audiobook',
    providerLabel: 'Audible',
    ratingFor: 'edition',
    recording: recordingOf(candidate, { format: product.format_type, content: product.content_type }),
  });
  return edition ? [{ edition }] : [];
}
