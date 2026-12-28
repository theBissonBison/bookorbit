import { registerAs } from '@nestjs/config';

/** Loaded with `ConfigModule.forFeature` in the edition catalogue module, the only place that reads it. */
export const editionCatalogConfig = registerAs('editionCatalog', () => ({
  /** Asked instead of `https://api.audible.<domain>`: a stand-in catalogue for tests. */
  audibleUrl: process.env.EDITIONS_AUDIBLE_URL?.trim().replace(/\/+$/, '') || undefined,
}));
