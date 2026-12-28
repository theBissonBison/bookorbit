import { registerAs } from '@nestjs/config';

/** Loaded with `ConfigModule.forFeature` in the push module, the only place that reads it. */
export const pushConfig = registerAs('push', () => ({
  /** Lets devices name plain http and private addresses, for an ntfy server at home and for tests. */
  allowPrivate: ['true', '1', 'yes', 'on'].includes(process.env.PUSH_ALLOW_PRIVATE?.trim().toLowerCase() ?? ''),
}));
