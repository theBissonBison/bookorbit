import { Injectable } from '@nestjs/common';
import { BUILT_IN_METADATA_PROVIDER_LABELS, isBuiltInMetadataProviderKey, MetadataProviderKey } from '@bookorbit/types';
import type { BookRequestMediaKind } from '@bookorbit/types';
import { ignoreElements, lastValueFrom, takeUntil, tap, timer } from 'rxjs';

import { MetadataFetchService } from '../../metadata-fetch/metadata-fetch.service';
import { ProviderRegistry } from '../../metadata-fetch/provider-registry';
import type { MetadataSearchParams } from '../../metadata-fetch/providers/metadata-search-params';
import { ProviderConfigService } from '../../metadata-preferences/provider-config.service';
import { draftFromCandidate, type SourceAnswer } from '../lib/edition-draft';

/** The most Google Books gives in one answer; the others take it as an upper bound. */
const RESULTS_PER_PROVIDER = 40;
/** Their ratings are about the very record; everybody else's are about the book in all its editions. */
const RATES_THE_EDITION: ReadonlySet<string> = new Set([
  MetadataProviderKey.AUDIBLE,
  MetadataProviderKey.GOOGLE,
  MetadataProviderKey.ITUNES,
  MetadataProviderKey.KOBO,
  MetadataProviderKey.LIBROFM,
]);

/** The metadata providers this server has switched on, asked through the metadata search and its cache. */
@Injectable()
export class ProviderEditionsSource {
  constructor(
    private readonly metadataFetch: MetadataFetchService,
    private readonly registry: ProviderRegistry,
    private readonly providerConfig: ProviderConfigService,
  ) {}

  async search(
    kind: BookRequestMediaKind,
    params: Pick<MetadataSearchParams, 'title' | 'author' | 'isbn'>,
    skip: readonly MetadataProviderKey[],
    timeoutMs: number,
  ): Promise<SourceAnswer[]> {
    const keys = await this.enabledKeys(kind, skip);
    if (keys.length === 0) return [];
    const audio = kind === 'audiobook';
    const answers = new Map<MetadataProviderKey, SourceAnswer>(keys.map((key) => [key, { key, label: this.labelOf(key), ok: false, found: [] }]));

    const events = this.metadataFetch.search(
      { ...params, isAudiobook: audio, mediaKind: kind, includeAudiobookProviders: audio, resultsPerProvider: RESULTS_PER_PROVIDER },
      keys,
      { directive: { policy: 'default', allowFallback: true } },
    );
    const failed = new Set<MetadataProviderKey>();
    await lastValueFrom(
      events.pipe(
        tap((event) => {
          if (event.kind === 'status') failed.add(event.status.provider);
          else if (event.kind === 'run') answers.get(event.run.provider)!.ok = !failed.has(event.run.provider);
          else {
            const { candidate } = event;
            if (candidate.mediaKind && candidate.mediaKind !== kind) return;
            const answer = answers.get(candidate.provider);
            const edition = draftFromCandidate(candidate, {
              kind,
              providerLabel: answer?.label ?? candidate.provider,
              ratingFor: RATES_THE_EDITION.has(candidate.provider) ? 'edition' : 'book',
            });
            if (edition) answer?.found.push({ edition });
          }
        }),
        ignoreElements(),
        // A provider that has not finished by then keeps `ok: false`.
        takeUntil(timer(timeoutMs)),
      ),
      { defaultValue: undefined },
    );
    return [...answers.values()];
  }

  private async enabledKeys(kind: BookRequestMediaKind, skip: readonly MetadataProviderKey[]): Promise<MetadataProviderKey[]> {
    const config = await this.providerConfig.getConfig();
    const enabled = this.registry
      .all()
      .map(({ key }) => key)
      .filter((key) => !skip.includes(key) && config[key]?.enabled !== false);
    const serving = this.registry.keysForMediaKind(enabled, kind);
    // Of the providers for everything, only these can tell an audiobook from the printed book.
    return kind === 'ebook'
      ? serving
      : serving.filter((key) => this.registry.find(key)?.mediaKinds?.includes('audiobook') || this.registry.editionFollowsMedium(key));
  }

  private labelOf(key: MetadataProviderKey): string {
    return isBuiltInMetadataProviderKey(key) ? BUILT_IN_METADATA_PROVIDER_LABELS[key] : (this.registry.find(key)?.label ?? key);
  }
}
