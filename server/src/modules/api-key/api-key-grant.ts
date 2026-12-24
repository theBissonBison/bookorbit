import { API_KEY_FULL_ACCESS } from '@bookorbit/types';

import type { ApiKeyRecord } from './api-key.repository';

/** A full access key acts as its owner on every request, whatever else its row says. */
export function hasFullAccess(key: Pick<ApiKeyRecord, 'permissions'>): boolean {
  return key.permissions.includes(API_KEY_FULL_ACCESS);
}
