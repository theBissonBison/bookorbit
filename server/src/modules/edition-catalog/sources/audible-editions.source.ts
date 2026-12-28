import { Inject, Injectable, Logger } from '@nestjs/common';
import type { ConfigType } from '@nestjs/config';
import { MetadataProviderKey } from '@bookorbit/types';

import { sanitizeLogValue } from '../../../common/utils/log-sanitize.utils';
import { audibleApiOrigin, normalizeAudibleDomain } from '../../../common/utils/metadata-provider-hosts.utils';
import { fetchWithThrottle } from '../../metadata-fetch/fetch-with-throttle';
import { ProviderThrottleError } from '../../metadata-fetch/provider-throttle.error';
import { ProviderThrottleTracker } from '../../metadata-fetch/provider-throttle.tracker';
import { mapAudibleProduct } from '../../metadata-fetch/providers/audible/audible.mapper';
import type { AudibleProduct } from '../../metadata-fetch/providers/audible/audible.types';
import { buildRequestSignal } from '../../metadata-fetch/providers/provider-utils';
import { ProviderConfigService } from '../../metadata-preferences/provider-config.service';
import { editionCatalogConfig } from '../edition-catalog.config';
import { draftFromCandidate, type FoundEdition, type SourceAnswer } from '../lib/edition-draft';
import { mergeAudiobooks } from '../lib/edition-merge';
import { recordingOf } from '../lib/edition-recording';

const MAX_PRODUCTS = 50;
const RESPONSE_GROUPS = 'product_desc,product_extended_attrs,media,product_attrs,series,rating';
/** Podcasts and their episodes are listed among the books. */
const NOT_A_BOOK = /podcast|periodical|newspaper|magazine/i;

type CatalogProduct = AudibleProduct & { content_type?: string; content_delivery_type?: string };

/** Every shop Audible has, those in English first. Each sells versions the others don't, and lists podcasts of its own. */
const SHOPS: ReadonlyArray<readonly [domain: string, label: string]> = [
  ['com', 'Audible US'],
  ['co.uk', 'Audible UK'],
  ['com.au', 'Audible Australia'],
  ['ca', 'Audible Canada'],
  ['in', 'Audible India'],
  ['de', 'Audible Germany'],
  ['fr', 'Audible France'],
  ['it', 'Audible Italy'],
  ['es', 'Audible Spain'],
  ['co.jp', 'Audible Japan'],
  ['com.br', 'Audible Brazil'],
];
/** They answer within two seconds. The first shop alone has most of what there is, so nobody waits longer for the rest. */
const OTHER_SHOPS_BUDGET_MS = 3_000;
const DEFAULT_THROTTLE_S = 60;

export interface AudibleSearchOptions {
  /** Only the shop this server is set to, where the question is which book is meant and not which versions there are. */
  homeOnly?: boolean;
}

/**
 * Audible's public catalogue, asked for every version of a book. The metadata provider of the same
 * name keeps ten hits and drops how a recording was made, which is the very thing to choose by here.
 * It is asked whether or not that provider is switched on: that switch is about filling in metadata.
 */
@Injectable()
export class AudibleEditionsSource {
  private readonly logger = new Logger(AudibleEditionsSource.name);
  /** The other shops by domain, and until when each wants to be left alone. */
  private readonly throttledUntil = new Map<string, number>();

  constructor(
    private readonly providerConfig: ProviderConfigService,
    private readonly throttleTracker: ProviderThrottleTracker,
    @Inject(editionCatalogConfig.KEY) private readonly config: ConfigType<typeof editionCatalogConfig>,
  ) {}

  /** The shop this server is set to leads. What another shop lists of the same recording only fills gaps. */
  async search(query: string, timeoutMs: number, { homeOnly = false }: AudibleSearchOptions = {}): Promise<SourceAnswer> {
    const home = normalizeAudibleDomain((await this.providerConfig.getConfig()).audible.domain);
    // A stand-in has one catalogue, and asking it eleven times says nothing new.
    const others = homeOnly || this.config.audibleUrl ? [] : SHOPS.filter(([domain]) => domain !== home);
    const [leading, ...rest] = await Promise.all([
      this.ask(home, 'Audible', query, timeoutMs, true),
      ...others.map(([domain, label]) => this.ask(domain, label, query, Math.min(timeoutMs, OTHER_SHOPS_BUDGET_MS), false)),
    ]);

    const answered = rest.filter((found) => found !== null);
    return {
      key: MetadataProviderKey.AUDIBLE,
      label: 'Audible',
      ok: leading !== null || answered.length > 0,
      found: answered.reduce<FoundEdition[]>((known, found) => mergeAudiobooks(known, found), leading ?? []),
    };
  }

  /** What one shop lists, or null when it did not answer. */
  private async ask(domain: string, label: string, query: string, timeoutMs: number, home: boolean): Promise<FoundEdition[] | null> {
    if (this.isThrottled(domain, home)) return null;
    const startedAt = Date.now();
    try {
      const url = new URL('/1.0/catalog/products', this.config.audibleUrl ?? audibleApiOrigin(domain));
      url.searchParams.set('num_results', String(MAX_PRODUCTS));
      url.searchParams.set('keywords', query);
      url.searchParams.set('response_groups', RESPONSE_GROUPS);
      url.searchParams.set('image_sizes', '500,1024');
      const response = await fetchWithThrottle(url, { signal: buildRequestSignal(timeoutMs) });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const body = (await response.json()) as { products?: CatalogProduct[] };
      if (!Array.isArray(body.products)) throw new Error('answer without products');

      if (home) this.throttleTracker.clearOnSuccess(MetadataProviderKey.AUDIBLE);
      const found = body.products.flatMap((product) => toEdition(product, label));
      this.logger.log(
        `[editions.audible] [end] shop=${domain} resultCount=${found.length} durationMs=${Date.now() - startedAt} - catalogue answered`,
      );
      return found;
    } catch (err) {
      if (err instanceof ProviderThrottleError) this.throttle(domain, home, err.retryAfterSeconds);
      const errorClass = err instanceof Error ? err.name : 'Error';
      const error = err instanceof Error ? err.message : String(err);
      this.logger.warn(
        `[editions.audible] [fail] shop=${domain} durationMs=${Date.now() - startedAt} errorClass=${errorClass} error="${sanitizeLogValue(error)}" - catalogue did not answer`,
      );
      return null;
    }
  }

  /** The metadata provider asks the same shop and goes by the same tracker. The others are only asked here. */
  private isThrottled(domain: string, home: boolean): boolean {
    return home ? this.throttleTracker.isThrottled(MetadataProviderKey.AUDIBLE) : (this.throttledUntil.get(domain) ?? 0) > Date.now();
  }

  private throttle(domain: string, home: boolean, retryAfterSeconds: number | undefined): void {
    if (home) this.throttleTracker.record(MetadataProviderKey.AUDIBLE, retryAfterSeconds);
    else this.throttledUntil.set(domain, Date.now() + (retryAfterSeconds ?? DEFAULT_THROTTLE_S) * 1000);
  }
}

function toEdition(product: CatalogProduct, providerLabel: string): FoundEdition[] {
  if (NOT_A_BOOK.test(`${product.content_type ?? ''} ${product.content_delivery_type ?? ''}`)) return [];
  const candidate = mapAudibleProduct(product);
  const edition = draftFromCandidate(candidate, {
    kind: 'audiobook',
    providerLabel,
    ratingFor: 'edition',
    recording: recordingOf(candidate, { format: product.format_type, content: product.content_type }),
  });
  return edition ? [{ edition }] : [];
}
