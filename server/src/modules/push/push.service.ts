import { BadRequestException, Inject, Injectable, Logger } from '@nestjs/common';
import type { ConfigType } from '@nestjs/config';
import type { PushPayload } from '@bookorbit/types';

import type { RequestUser } from '../../common/types/request-user';
import { mapWithConcurrency } from '../../common/utils/batch.utils';
import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import { ensureSafeUrl } from '../../common/utils/ssrf.utils';
import { appConfig } from '../../config/config';
import type { RegisterPushDeviceDto } from './dto/push-device.dto';
import { encodePushPayload } from './push-payload';
import { PushRepository, type PushDeviceRow } from './push.repository';
import { PushSender, type PushDelivery } from './push.sender';
import { encryptMessage, generateVapidKeys, parseSubscriptionKeys, pushTopic, VapidSigner, type VapidKeys } from './web-push';

export interface PushOptions {
  urgency?: 'normal' | 'high';
  /** A later message with the same topic replaces one that was not delivered yet. */
  topic?: string;
  ttlSeconds?: number;
}

const DEFAULT_TTL_S = 3 * 24 * 60 * 60;
const SEND_CONCURRENCY = 5;
/** Names the software, never a person, for a server without a public https address. */
const FALLBACK_SUBJECT = 'https://github.com/bookorbit';

@Injectable()
export class PushService {
  private readonly logger = new Logger(PushService.name);
  private identity: Promise<{ keys: VapidKeys; signer: VapidSigner }> | null = null;

  constructor(
    private readonly repo: PushRepository,
    private readonly sender: PushSender,
    @Inject(appConfig.KEY) private readonly app: ConfigType<typeof appConfig>,
  ) {}

  async publicKey(): Promise<string> {
    return (await this.loadIdentity()).keys.publicKey;
  }

  async register(user: RequestUser, dto: RegisterPushDeviceDto): Promise<number> {
    const url = parseEndpoint(dto.endpoint);
    if (!url || !this.sender.allowsProtocol(url.protocol) || url.username || url.password) {
      throw new BadRequestException('The push endpoint must be an https address');
    }
    await ensureSafeUrl(url.href, this.sender.destinationOptions);
    const keys = parseSubscriptionKeys(dto);
    if (!keys) throw new BadRequestException('The push keys are not valid');

    const id = await this.repo.save({
      userId: user.id,
      endpoint: url.href,
      p256dh: keys.publicKey.toString('base64url'),
      auth: keys.auth.toString('base64url'),
      label: dto.label,
      apiKeyId: user.credential?.kind === 'api_key' ? user.credential.keyId : null,
      sessionId: user.credential?.kind === 'session' ? user.credential.sessionId : null,
    });
    this.logger.log(`[push.register] [end] userId=${user.id} deviceId=${id} service="${sanitizeLogValue(url.host)}" - push device registered`);
    return id;
  }

  async unregister(userId: number, endpoint: string): Promise<boolean> {
    const url = parseEndpoint(endpoint);
    return url ? this.repo.remove(userId, url.href) : false;
  }

  sendTest(userId: number): Promise<{ sent: number; failed: number }> {
    return this.send(
      userId,
      {
        v: 1,
        type: 'test',
        requestId: null,
        offerId: null,
        title: 'BookOrbit',
        text: 'Notifications from your server reach this device.',
        kind: null,
        compare: null,
        match: null,
      },
      { urgency: 'high', topic: 'test', ttlSeconds: 5 * 60 },
    );
  }

  /** To every device this user is signed in on. Never throws: a phone that can't be reached must not stop the work it reports on. */
  async send(userId: number, payload: PushPayload, options: PushOptions = {}): Promise<{ sent: number; failed: number }> {
    const startedAt = Date.now();
    try {
      const devices = await this.repo.listReachable(userId);
      if (devices.length === 0) return { sent: 0, failed: 0 };

      const { signer } = await this.loadIdentity();
      const message = Buffer.from(encodePushPayload(payload));
      const deliveries = await mapWithConcurrency(devices, SEND_CONCURRENCY, (device) => this.deliver(device, message, signer, options));
      const idsOf = (outcome: PushDelivery['outcome']) => devices.filter((_, index) => deliveries[index].outcome === outcome).map(({ id }) => id);
      const sent = idsOf('sent');
      const failed = idsOf('failed');
      const gone = idsOf('gone');

      await Promise.all([this.repo.clearFailures(sent), this.repo.countFailure(failed), ...gone.map((id) => this.repo.removeById(id))]).catch(
        (err: unknown) => this.logFailure(userId, payload, startedAt, err),
      );
      this.logger.log(
        `[push.send] [end] userId=${userId} type=${payload.type} durationMs=${Date.now() - startedAt} sent=${sent.length} failed=${failed.length} removed=${gone.length} - push sent`,
      );
      return { sent: sent.length, failed: devices.length - sent.length };
    } catch (err) {
      this.logFailure(userId, payload, startedAt, err);
      return { sent: 0, failed: 0 };
    }
  }

  async hasDevices(userId: number): Promise<boolean> {
    try {
      return (await this.repo.listReachable(userId)).length > 0;
    } catch (err) {
      const error = err instanceof Error ? err.message : String(err);
      this.logger.warn(`[push.devices] [fail] userId=${userId} error="${sanitizeLogValue(error)}" - push devices not read`);
      return false;
    }
  }

  private async deliver(device: PushDeviceRow, message: Buffer, signer: VapidSigner, options: PushOptions): Promise<PushDelivery> {
    let delivery: PushDelivery;
    try {
      const headers: Record<string, string> = {
        Authorization: signer.authorization(device.endpoint),
        'Content-Encoding': 'aes128gcm',
        'Content-Type': 'application/octet-stream',
        TTL: String(Math.max(0, Math.floor(options.ttlSeconds ?? DEFAULT_TTL_S))),
        Urgency: options.urgency ?? 'normal',
      };
      if (options.topic) headers.Topic = pushTopic(options.topic);
      delivery = await this.sender.deliver(device.endpoint, headers, encryptMessage(message, device));
    } catch (err) {
      delivery = { outcome: 'failed', detail: err instanceof Error ? err.name : 'Error' };
    }
    if (delivery.outcome !== 'sent') {
      // The host only: whoever knows the whole endpoint can write to the device.
      const service = sanitizeLogValue(parseEndpoint(device.endpoint)?.host ?? 'unknown');
      this.logger.warn(
        `[push.deliver] [fail] userId=${device.userId} deviceId=${device.id} service="${service}" failures=${device.failures + 1} removed=${delivery.outcome === 'gone'} error="${sanitizeLogValue(delivery.detail)}" - push not delivered`,
      );
    }
    return delivery;
  }

  private loadIdentity(): Promise<{ keys: VapidKeys; signer: VapidSigner }> {
    this.identity ??= this.repo
      .keepKeys(generateVapidKeys)
      .then((keys) => ({ keys, signer: new VapidSigner(keys, this.subject()) }))
      .catch((err: unknown) => {
        this.identity = null;
        throw err;
      });
    return this.identity;
  }

  private subject(): string {
    const url = parseEndpoint(this.app.appUrl);
    return url?.protocol === 'https:' ? url.origin : FALLBACK_SUBJECT;
  }

  private logFailure(userId: number, payload: PushPayload, startedAt: number, err: unknown): void {
    const errorClass = err instanceof Error ? err.name : 'Error';
    const error = err instanceof Error ? err.message : String(err);
    this.logger.warn(
      `[push.send] [fail] userId=${userId} type=${payload.type} durationMs=${Date.now() - startedAt} errorClass=${errorClass} error="${sanitizeLogValue(error)}" - push failed`,
    );
  }
}

/** The one spelling an endpoint is stored, looked up and logged under. */
function parseEndpoint(value: string): URL | null {
  try {
    return new URL(value.trim());
  } catch {
    return null;
  }
}
