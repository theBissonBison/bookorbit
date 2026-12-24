import { SetMetadata } from '@nestjs/common';

export const OFFICIAL_APP_ROUTE_KEY = 'appAttest:officialAppRoute';

type RequireAppAttestOptions =
  { unsignedOutsideProduction?: boolean; releaseOnly?: never } | { releaseOnly: true; unsignedOutsideProduction?: never };

/**
 * Marks a route that only the official mobile apps call. Upstream answers it only for a genuine copy
 * of those apps; here it answers any signed-in session or API key, and assertion headers are ignored.
 * The name and options stay as upstream has them, so routes merged from there open the same way.
 */
export const RequireAppAttest: (options?: RequireAppAttestOptions) => ClassDecorator & MethodDecorator = () =>
  SetMetadata(OFFICIAL_APP_ROUTE_KEY, true);
