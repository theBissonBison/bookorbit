import {
  createCipheriv,
  createECDH,
  createHash,
  createPrivateKey,
  generateKeyPairSync,
  hkdfSync,
  randomBytes,
  sign,
  type KeyObject,
} from 'node:crypto';

/** Web Push on `node:crypto` alone: message encryption (RFC 8291 over RFC 8188) and server identification (RFC 8292). */

const CURVE = 'prime256v1';
const RECORD_SIZE = 4096;
/** Salt 16, record size 4, key length 1, key 65. */
const HEADER_BYTES = 86;
const TAG_BYTES = 16;
/** What push services take as a whole body, less the header, the tag and the delimiter. */
export const MAX_PLAINTEXT_BYTES = 4096 - HEADER_BYTES - TAG_BYTES - 1;
const LAST_RECORD_DELIMITER = Buffer.from([2]);

export interface PushSubscriptionKeys {
  /** The device's public key: an uncompressed P-256 point, base64url. */
  p256dh: string;
  /** The secret the device shared at registration: 16 bytes, base64url. */
  auth: string;
}

export interface VapidKeys {
  /** Uncompressed P-256 point, base64url. */
  publicKey: string;
  /** The 32 byte scalar, base64url. */
  privateKey: string;
}

export function parseSubscriptionKeys(keys: PushSubscriptionKeys): { publicKey: Buffer; auth: Buffer } | null {
  const publicKey = Buffer.from(keys.p256dh, 'base64url');
  const auth = Buffer.from(keys.auth, 'base64url');
  if (publicKey.length !== 65 || publicKey[0] !== 4 || auth.length !== 16) return null;
  try {
    const probe = createECDH(CURVE);
    probe.generateKeys();
    probe.computeSecret(publicKey);
  } catch {
    // Not a point on the curve.
    return null;
  }
  return { publicKey, auth };
}

/** `fixed` replaces what is random, for checking against the example in the RFC. */
export function encryptMessage(plaintext: Buffer, keys: PushSubscriptionKeys, fixed?: { salt: Buffer; privateKey: Buffer }): Buffer {
  const device = parseSubscriptionKeys(keys);
  if (!device) throw new Error('Invalid push subscription keys');
  if (plaintext.length > MAX_PLAINTEXT_BYTES) throw new Error(`Push message larger than ${MAX_PLAINTEXT_BYTES} bytes`);

  const sender = createECDH(CURVE);
  if (fixed) sender.setPrivateKey(fixed.privateKey);
  else sender.generateKeys();
  const senderKey = sender.getPublicKey();
  const salt = fixed?.salt ?? randomBytes(16);

  const keyInfo = Buffer.concat([Buffer.from('WebPush: info\0'), device.publicKey, senderKey]);
  const secret = derive(sender.computeSecret(device.publicKey), device.auth, keyInfo, 32);
  const contentKey = derive(secret, salt, Buffer.from('Content-Encoding: aes128gcm\0'), 16);
  const nonce = derive(secret, salt, Buffer.from('Content-Encoding: nonce\0'), 12);

  const header = Buffer.alloc(21);
  salt.copy(header, 0);
  header.writeUInt32BE(RECORD_SIZE, 16);
  header.writeUInt8(senderKey.length, 20);

  const cipher = createCipheriv('aes-128-gcm', contentKey, nonce);
  return Buffer.concat([header, senderKey, cipher.update(plaintext), cipher.update(LAST_RECORD_DELIMITER), cipher.final(), cipher.getAuthTag()]);
}

function derive(input: Buffer, salt: Buffer, info: Buffer, length: number): Buffer {
  return Buffer.from(hkdfSync('sha256', input, salt, info, length));
}

export function generateVapidKeys(): VapidKeys {
  const { privateKey } = generateKeyPairSync('ec', { namedCurve: CURVE });
  const { x, y, d } = privateKey.export({ format: 'jwk' }) as { x: string; y: string; d: string };
  const point = Buffer.concat([Buffer.from([4]), Buffer.from(x, 'base64url'), Buffer.from(y, 'base64url')]);
  return { publicKey: point.toString('base64url'), privateKey: d };
}

/** Push services refuse tokens that live longer than 24 hours. */
const TOKEN_LIFETIME_S = 12 * 60 * 60;
const TOKEN_RENEW_BEFORE_S = 60 * 60;
const MAX_CACHED_TOKENS = 100;

/** Signs the `Authorization` header that tells a push service which server is asking. One token serves an origin for hours. */
export class VapidSigner {
  private readonly key: KeyObject;
  private readonly tokens = new Map<string, { token: string; expiresAt: number }>();

  constructor(
    private readonly keys: VapidKeys,
    private readonly subject: string,
  ) {
    const point = Buffer.from(keys.publicKey, 'base64url');
    this.key = createPrivateKey({
      format: 'jwk',
      key: {
        kty: 'EC',
        crv: 'P-256',
        x: point.subarray(1, 33).toString('base64url'),
        y: point.subarray(33).toString('base64url'),
        d: keys.privateKey,
      },
    });
  }

  authorization(endpoint: string): string {
    return `vapid t=${this.tokenFor(new URL(endpoint).origin)}, k=${this.keys.publicKey}`;
  }

  private tokenFor(audience: string): string {
    const now = Math.floor(Date.now() / 1000);
    const cached = this.tokens.get(audience);
    if (cached && cached.expiresAt - TOKEN_RENEW_BEFORE_S > now) return cached.token;

    const expiresAt = now + TOKEN_LIFETIME_S;
    const content = `${jsonPart({ typ: 'JWT', alg: 'ES256' })}.${jsonPart({ aud: audience, exp: expiresAt, sub: this.subject })}`;
    const signature = sign('sha256', Buffer.from(content), { key: this.key, dsaEncoding: 'ieee-p1363' }).toString('base64url');
    const token = `${content}.${signature}`;

    this.tokens.delete(audience);
    if (this.tokens.size >= MAX_CACHED_TOKENS) this.tokens.delete(this.tokens.keys().next().value!);
    this.tokens.set(audience, { token, expiresAt });
    return token;
  }
}

function jsonPart(value: object): string {
  return Buffer.from(JSON.stringify(value)).toString('base64url');
}

const TOPIC = /^[A-Za-z0-9_-]{1,32}$/;

/** RFC 8030 takes at most 32 characters of the base64url alphabet; anything else becomes a hash of itself. */
export function pushTopic(topic: string): string {
  return TOPIC.test(topic) ? topic : createHash('sha256').update(topic).digest('base64url').slice(0, 32);
}
