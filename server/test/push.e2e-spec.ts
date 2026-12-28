import { createDecipheriv, createECDH, hkdfSync, randomBytes } from 'node:crypto';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { sql } from 'drizzle-orm';

import { PushService } from '../src/modules/push/push.service';
import { PushRepository } from '../src/modules/push/push.repository';
import { closeE2EContext, createE2EContext, type E2EContext } from './e2e/app-harness';

const ecdh = createECDH('prime256v1');
const publicKey = ecdh.generateKeys();
const auth = randomBytes(16);

/** Decrypts a message the way a phone does. */
function read(body: Buffer) {
  const senderKey = body.subarray(21, 86);
  const info = Buffer.concat([Buffer.from('WebPush: info\0'), publicKey, senderKey]);
  const ikm = Buffer.from(hkdfSync('sha256', ecdh.computeSecret(senderKey), auth, info, 32));
  const salt = body.subarray(0, 16);
  const d = createDecipheriv(
    'aes-128-gcm',
    Buffer.from(hkdfSync('sha256', ikm, salt, 'Content-Encoding: aes128gcm\0', 16)),
    Buffer.from(hkdfSync('sha256', ikm, salt, 'Content-Encoding: nonce\0', 12)),
  );
  d.setAuthTag(body.subarray(-16));
  const text = Buffer.concat([d.update(body.subarray(86, -16)), d.final()]);
  return JSON.parse(text.subarray(0, text.lastIndexOf(2)).toString());
}

describe('push devices', { timeout: 120_000 }, () => {
  let ctx: E2EContext;
  let server: Server;
  let origin: string;
  const received: Array<{ path: string; body: Buffer }> = [];
  const call = (method: string, url: string, payload?: object, headers: Record<string, string> = { authorization: `Bearer ${ctx.adminToken}` }) =>
    ctx.app.inject({ method: method as 'GET', url: `/api/v1${url}`, headers, ...(payload ? { payload } : {}) });
  const device = (name: string) => ({
    endpoint: `${origin}/up/${name}`,
    p256dh: publicKey.toString('base64url'),
    auth: auth.toString('base64url'),
    label: 'Phone',
  });
  const count = async () => Number((await ctx.db.execute(sql`select count(*) as n from push_devices`)).rows[0].n);

  beforeAll(async () => {
    server = createServer((req, res) => {
      const chunks: Buffer[] = [];
      req.on('data', (c: Buffer) => chunks.push(c));
      req.on('end', () => {
        received.push({ path: req.url!, body: Buffer.concat(chunks) });
        res.writeHead(req.url!.includes('gone') ? 410 : 201).end();
      });
    });
    await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
    origin = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
    process.env.PUSH_ALLOW_PRIVATE = 'true';
    const real = globalThis.fetch;
    vi.stubGlobal('fetch', (input: string | URL, init?: RequestInit) =>
      String(input).startsWith(origin) ? real(input, init) : Promise.reject(new TypeError('offline')),
    );
    ctx = await createE2EContext({ isolateAppData: true });
  });
  afterAll(async () => {
    vi.unstubAllGlobals();
    if (ctx) await closeE2EContext(ctx);
    server.closeAllConnections();
    server.close();
  });

  it('registers devices, reaches them, and forgets the ones that are gone', async () => {
    expect((await call('GET', '/push/key', undefined, {})).statusCode).toBe(401);
    const key = (await call('GET', '/push/key')).json();
    expect(Buffer.from(key.publicKey, 'base64url')).toHaveLength(65);
    const put = await call('PUT', '/push/devices', device('a'));
    expect(put.statusCode, put.body).toBe(200);
    expect((await call('PUT', '/push/devices', device('a'))).json()).toEqual(put.json());
    expect((await call('PUT', '/push/devices', device('gone'))).statusCode).toBe(200);
    const test = await call('POST', '/push/test');
    expect(test.statusCode, test.body).toBe(200);
    expect(test.json()).toEqual({ sent: 1, failed: 1 });
    expect(read(received.find(({ path }) => path === '/up/a')!.body)).toMatchObject({ v: 1, type: 'test', requestId: null });
    expect(await count()).toBe(1);
    expect((await call('DELETE', '/push/devices', { endpoint: device('b').endpoint })).json()).toEqual({ removed: false });
    expect((await call('PUT', '/push/devices', { ...device('c'), endpoint: 'http://169.254.169.254/x' })).statusCode).toBe(400);
    expect((await call('PUT', '/push/devices', { ...device('c'), p256dh: 'AAAA' })).statusCode).toBe(400);
  });

  it('keeps its key when it starts again, also twice at once', async () => {
    const again = new PushRepository(ctx.db as never);
    await Promise.all([again.onModuleInit(), new PushRepository(ctx.db as never).onModuleInit()]);
    const { publicKey: stored } = await again.keepKeys(() => {
      throw new Error('must not be called');
    });
    expect((await call('GET', '/push/key')).json().publicKey).toBe(stored);
  });

  it('takes a full access key, and refuses a limited one', async () => {
    const make = async (payload: object) => (await call('POST', '/api-keys', payload)).json();
    const full = await make({ name: 'app' });
    const limited = await make({ name: 'script', access: 'write', permissions: [] });
    expect((await call('GET', '/push/key', undefined, { 'x-api-key': limited.token })).statusCode).toBe(403);
    expect((await call('PUT', '/push/devices', device('k'), { 'x-api-key': full.token })).statusCode).toBe(200);
    const service = ctx.app.get(PushService);
    const admin = (await ctx.db.execute(sql`select user_id as id from push_devices limit 1`)).rows[0].id as number;
    expect(await service.hasDevices(admin)).toBe(true);
    received.length = 0;
    expect((await call('POST', '/push/test')).json()).toEqual({ sent: 2, failed: 0 });
    const id = full.key?.id ?? full.id;
    const revoked = await call('DELETE', `/api-keys/${id}`);
    expect(revoked.statusCode, revoked.body).toBeLessThan(300);
    received.length = 0;
    expect((await call('POST', '/push/test')).json()).toEqual({ sent: 1, failed: 0 });
    expect(received.map(({ path }) => path)).toEqual(['/up/a']);
    expect(await count()).toBe(1);
  });

  it('moves a device to who signs in on it, and drops it with the sign-in or the account', async () => {
    await ctx.db.execute(sql`insert into users (username, name, password_hash) values ('second', 'Second', 'x')`);
    const second = (await ctx.db.execute(sql`select id from users where username = 'second'`)).rows[0].id as number;
    const service = ctx.app.get(PushService);
    const dto = (name: string) => device(name) as never;
    const user = { id: second } as never;
    const moved = await service.register(user, dto('a'));
    expect(moved).toBeGreaterThan(0);
    expect((await call('POST', '/push/test')).json()).toEqual({ sent: 0, failed: 0 });
    expect((await call('DELETE', '/push/devices', { endpoint: device('a').endpoint })).json()).toEqual({ removed: false });
    for (let i = 0; i < 22; i++) await service.register(user, dto(`n${i}`));
    expect(await count()).toBe(20);
    expect((await ctx.db.execute(sql`select count(*) as n from push_devices where endpoint like '%/n2' or endpoint like '%/n21'`)).rows[0].n).toBe(
      '2',
    );
    expect((await ctx.db.execute(sql`select count(*) as n from push_devices where endpoint like '%/a' or endpoint like '%/n0'`)).rows[0].n).toBe('0');
    received.length = 0;
    expect(await service.sendTest(second)).toEqual({ sent: 20, failed: 0 });
    await ctx.db.execute(sql`update users set active = false where id = ${second}`);
    expect(await service.sendTest(second)).toEqual({ sent: 0, failed: 0 });
    await ctx.db.execute(sql`delete from users where id = ${second}`);
    expect(await count()).toBe(0);
    await call('PUT', '/push/devices', device('s'));
    expect((await call('POST', '/push/test')).json()).toEqual({ sent: 1, failed: 0 });
    await ctx.db.execute(sql`update auth_sessions set revoked_at = now()`);
    const admin = (await ctx.db.execute(sql`select user_id as id from push_devices limit 1`)).rows[0].id as number;
    expect(await service.sendTest(admin)).toEqual({ sent: 0, failed: 0 });
    expect(await count()).toBe(0);
    await ctx.db.execute(sql`update auth_sessions set revoked_at = null`);
  });
});
