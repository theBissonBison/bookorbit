import { Inject, Injectable } from '@nestjs/common';
import type { ConfigType } from '@nestjs/config';

import { isRefusedDestination, safeFetch, type SafeFetchOptions } from '../../common/utils/safe-fetch';
import { pushConfig } from './push.config';

const REQUEST_TIMEOUT_MS = 10_000;
/** The pause before each repeat, when the push service names none. */
const RETRY_PAUSES_MS = [1_000, 4_000];
const MAX_RETRY_AFTER_MS = 15_000;

export interface PushDelivery {
  outcome: 'sent' | 'gone' | 'failed';
  /** An HTTP status or a short reason, for the log. */
  detail: string;
}

type Attempt = PushDelivery & { retryAfterMs?: number | null; mayRetry: boolean };

/**
 * One message to one push service. The address was chosen by a client, so it is treated as hostile:
 * the address that was checked is the one connected to, no redirect is followed and the answer is
 * not read.
 */
@Injectable()
export class PushSender {
  constructor(@Inject(pushConfig.KEY) private readonly config: ConfigType<typeof pushConfig>) {}

  /** What every request to an endpoint, and the check when one is registered, must go by. */
  get destinationOptions(): SafeFetchOptions {
    return { allowPrivate: this.config.allowPrivate, blockLinkLocal: true, pinResolvedAddress: true };
  }

  allowsProtocol(protocol: string): boolean {
    return protocol === 'https:' || (protocol === 'http:' && this.config.allowPrivate);
  }

  async deliver(endpoint: string, headers: Record<string, string>, body: Buffer): Promise<PushDelivery> {
    if (!this.allowsProtocol(new URL(endpoint).protocol)) return { outcome: 'failed', detail: 'not https' };
    for (let attempt = 0; ; attempt++) {
      const { retryAfterMs, mayRetry, ...delivery } = await this.attempt(endpoint, headers, body);
      const pauseMs = retryAfterMs ?? RETRY_PAUSES_MS[attempt];
      if (!mayRetry || attempt >= RETRY_PAUSES_MS.length || pauseMs > MAX_RETRY_AFTER_MS) return delivery;
      await new Promise((resolve) => setTimeout(resolve, pauseMs));
    }
  }

  private async attempt(endpoint: string, headers: Record<string, string>, body: Buffer): Promise<Attempt> {
    try {
      const response = await safeFetch(
        endpoint,
        { method: 'POST', headers, body: new Uint8Array(body), signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS) },
        this.destinationOptions,
      );
      await response.body?.cancel().catch(() => undefined);
      const { status } = response;
      const detail = String(status);
      if (status >= 200 && status < 300) return { outcome: 'sent', detail, mayRetry: false };
      if (status === 404 || status === 410) return { outcome: 'gone', detail, mayRetry: false };
      return {
        outcome: 'failed',
        detail,
        mayRetry: status === 429 || status >= 500,
        retryAfterMs: parseRetryAfterMs(response.headers.get('retry-after')),
      };
    } catch (error) {
      // Only the kind of error: its message can carry the endpoint, which is a secret of the device.
      const detail = error instanceof Error ? (codeOf(error.cause) ?? error.name) : 'Error';
      return { outcome: 'failed', detail, mayRetry: !isRefusedDestination(error) };
    }
  }
}

function parseRetryAfterMs(value: string | null): number | null {
  if (!value?.trim()) return null;
  const seconds = Number(value);
  if (Number.isFinite(seconds)) return Math.max(0, seconds * 1000);
  const at = Date.parse(value);
  return Number.isNaN(at) ? null : Math.max(0, at - Date.now());
}

function codeOf(cause: unknown): string | undefined {
  const code = (cause as { code?: unknown } | undefined)?.code;
  return typeof code === 'string' ? code : undefined;
}
