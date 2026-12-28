import { createDecipheriv, createECDH, createPublicKey, hkdfSync, randomBytes, verify } from 'node:crypto';

import { encryptMessage, generateVapidKeys, MAX_PLAINTEXT_BYTES, parseSubscriptionKeys, pushTopic, VapidSigner } from './web-push';

const b64 = (value: string) => Buffer.from(value, 'base64url');

/** RFC 8291, section 5 and appendix A. */
const RFC = {
  plaintext: 'When I grow up, I want to be a watermelon',
  senderPrivate: 'yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw',
  devicePublic: 'BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4',
  devicePrivate: 'q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94',
  salt: 'DGv6ra1nlYgDCS1FRnbzlw',
  auth: 'BTBZMqHH6r4Tts7J_aSIgg',
  body:
    'DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml' +
    'mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT' +
    'pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN',
};

/** The receiving side, written from the RFC rather than from the code under test. */
function decrypt(body: Buffer, devicePrivate: Buffer, devicePublic: Buffer, auth: Buffer): Buffer {
  const salt = body.subarray(0, 16);
  const keyLength = body.readUInt8(20);
  const senderPublic = body.subarray(21, 21 + keyLength);
  const record = body.subarray(21 + keyLength);
  const device = createECDH('prime256v1');
  device.setPrivateKey(devicePrivate);
  const info = Buffer.concat([Buffer.from('WebPush: info\0'), devicePublic, senderPublic]);
  const ikm = Buffer.from(hkdfSync('sha256', device.computeSecret(senderPublic), auth, info, 32));
  const key = Buffer.from(hkdfSync('sha256', ikm, salt, 'Content-Encoding: aes128gcm\0', 16));
  const nonce = Buffer.from(hkdfSync('sha256', ikm, salt, 'Content-Encoding: nonce\0', 12));
  const decipher = createDecipheriv('aes-128-gcm', key, nonce);
  decipher.setAuthTag(record.subarray(-16));
  const padded = Buffer.concat([decipher.update(record.subarray(0, -16)), decipher.final()]);
  expect(padded.at(-1)).toBe(2);
  return padded.subarray(0, -1);
}

describe('encryptMessage', () => {
  it('produces the body of the example in RFC 8291', () => {
    const body = encryptMessage(
      Buffer.from(RFC.plaintext),
      { p256dh: RFC.devicePublic, auth: RFC.auth },
      { salt: b64(RFC.salt), privateKey: b64(RFC.senderPrivate) },
    );
    expect(body.toString('base64url')).toBe(RFC.body);
    expect(decrypt(body, b64(RFC.devicePrivate), b64(RFC.devicePublic), b64(RFC.auth)).toString()).toBe(RFC.plaintext);
  });

  it('is readable by the device it is for and by no other', () => {
    const device = createECDH('prime256v1');
    const publicKey = device.generateKeys();
    const auth = randomBytes(16);
    const keys = { p256dh: publicKey.toString('base64url'), auth: auth.toString('base64url') };
    const text = JSON.stringify({ title: 'Früher: "Bleak House"', text: 'x'.repeat(2900) });

    const body = encryptMessage(Buffer.from(text), keys);

    expect(body.length).toBeLessThanOrEqual(4096);
    expect(decrypt(body, device.getPrivateKey(), publicKey, auth).toString()).toBe(text);
    expect(() => decrypt(body, device.getPrivateKey(), publicKey, randomBytes(16))).toThrow();
    expect(encryptMessage(Buffer.from(text), keys).equals(body)).toBe(false);
  });

  it('fills a body of exactly 4096 bytes and refuses one byte more', () => {
    const keys = { p256dh: RFC.devicePublic, auth: RFC.auth };
    expect(encryptMessage(Buffer.alloc(MAX_PLAINTEXT_BYTES), keys)).toHaveLength(4096);
    expect(() => encryptMessage(Buffer.alloc(MAX_PLAINTEXT_BYTES + 1), keys)).toThrow(/larger than/);
  });
});

describe('parseSubscriptionKeys', () => {
  it('takes base64url with and without padding', () => {
    expect(parseSubscriptionKeys({ p256dh: `${RFC.devicePublic}=`, auth: `${RFC.auth}==` })?.auth).toEqual(b64(RFC.auth));
  });

  it.each([
    ['a short key', RFC.devicePublic.slice(0, 40), RFC.auth],
    ['a point off the curve', Buffer.concat([Buffer.from([4]), Buffer.alloc(64, 7)]).toString('base64url'), RFC.auth],
    ['a short secret', RFC.devicePublic, 'BTBZMqHH'],
  ])('refuses %s', (_case, p256dh, auth) => {
    expect(parseSubscriptionKeys({ p256dh, auth })).toBeNull();
  });
});

describe('VapidSigner', () => {
  afterEach(() => vi.useRealTimers());

  it('signs a token for the origin of the endpoint that verifies with the published key', () => {
    const keys = generateVapidKeys();
    const header = new VapidSigner(keys, 'https://books.example').authorization('https://push.example:8443/send/secret?x=1');

    const [, token, published] = /^vapid t=([^,]+), k=(.+)$/.exec(header)!;
    expect(published).toBe(keys.publicKey);
    const point = b64(published);
    expect(point).toHaveLength(65);

    const [head, claims, signature] = token.split('.');
    expect(JSON.parse(b64(head).toString())).toEqual({ typ: 'JWT', alg: 'ES256' });
    const { aud, sub, exp } = JSON.parse(b64(claims).toString()) as { aud: string; sub: string; exp: number };
    expect(aud).toBe('https://push.example:8443');
    expect(sub).toBe('https://books.example');
    const lifetime = exp - Date.now() / 1000;
    expect(lifetime).toBeGreaterThan(3600);
    expect(lifetime).toBeLessThan(24 * 3600);

    const key = createPublicKey({
      format: 'jwk',
      key: { kty: 'EC', crv: 'P-256', x: point.subarray(1, 33).toString('base64url'), y: point.subarray(33).toString('base64url') },
    });
    const check = (text: string) => verify('sha256', Buffer.from(text), { key, dsaEncoding: 'ieee-p1363' }, b64(signature));
    expect(check(`${head}.${claims}`)).toBe(true);
    expect(check(`${head}.${claims}x`)).toBe(false);
  });

  it('uses a token again until it is about to run out', () => {
    vi.useFakeTimers();
    const signer = new VapidSigner(generateVapidKeys(), 'https://books.example');
    const first = signer.authorization('https://push.example/a');
    expect(signer.authorization('https://push.example/b')).toBe(first);
    expect(signer.authorization('https://other.example/a')).not.toBe(first);
    vi.advanceTimersByTime(11.5 * 3600 * 1000);
    expect(signer.authorization('https://push.example/a')).not.toBe(first);
  });
});

describe('pushTopic', () => {
  it('keeps a valid topic and hashes any other to 32 valid characters', () => {
    expect(pushTopic('offer-12')).toBe('offer-12');
    for (const topic of ['x'.repeat(33), 'offer 12', 'offer/é', '']) expect(pushTopic(topic)).toMatch(/^[A-Za-z0-9_-]{32}$/);
    expect(pushTopic('x'.repeat(33))).not.toBe(pushTopic('x'.repeat(34)));
  });
});
