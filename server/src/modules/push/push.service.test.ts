import { createDecipheriv, createECDH, hkdfSync, randomBytes } from 'node:crypto';
import { createServer, type IncomingHttpHeaders, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { BadRequestException, Logger } from '@nestjs/common';
import type { PushPayload } from '@bookorbit/types';

import type { RequestUser } from '../../common/types/request-user';
import { forgetDispatchers } from '../../common/utils/safe-fetch';
import type { NewPushDevice, PushDeviceRow, PushRepository } from './push.repository';
import { PushSender } from './push.sender';
import { PushService } from './push.service';

/** A phone and its push service in one: keeps what arrives and can read it. */
class Phone {
  readonly received: Array<{ path: string; headers: IncomingHttpHeaders; body: Buffer }> = [];
  answers: Array<{ status: number; headers?: Record<string, string> }> = [];
  private readonly ecdh = createECDH('prime256v1');
  private readonly publicKey = this.ecdh.generateKeys();
  private readonly auth = randomBytes(16);
  private server: Server;

  async start(): Promise<void> {
    this.server = createServer((req, res) => {
      const chunks: Buffer[] = [];
      req.on('data', (chunk: Buffer) => chunks.push(chunk));
      req.on('end', () => {
        this.received.push({ path: req.url!, headers: req.headers, body: Buffer.concat(chunks) });
        const answer = this.answers.shift() ?? { status: 201 };
        res.writeHead(answer.status, answer.headers).end('x'.repeat(100_000));
      });
    });
    await new Promise<void>((resolve) => this.server.listen(0, '127.0.0.1', resolve));
  }

  async stop(): Promise<void> {
    forgetDispatchers();
    this.server.closeAllConnections();
    await new Promise((resolve) => this.server.close(resolve));
  }

  get origin(): string {
    return `http://127.0.0.1:${(this.server.address() as AddressInfo).port}`;
  }

  device(id: number, overrides: Partial<PushDeviceRow> = {}): PushDeviceRow {
    const now = new Date();
    return {
      id,
      userId: 5,
      endpoint: `${this.origin}/up/secret-${id}`,
      p256dh: this.publicKey.toString('base64url'),
      auth: this.auth.toString('base64url'),
      label: 'Phone',
      apiKeyId: null,
      sessionId: null,
      failures: 0,
      createdAt: now,
      updatedAt: now,
      ...overrides,
    };
  }

  read(body: Buffer): PushPayload {
    const senderKey = body.subarray(21, 86);
    const info = Buffer.concat([Buffer.from('WebPush: info\0'), this.publicKey, senderKey]);
    const ikm = Buffer.from(hkdfSync('sha256', this.ecdh.computeSecret(senderKey), this.auth, info, 32));
    const salt = body.subarray(0, 16);
    const decipher = createDecipheriv(
      'aes-128-gcm',
      Buffer.from(hkdfSync('sha256', ikm, salt, 'Content-Encoding: aes128gcm\0', 16)),
      Buffer.from(hkdfSync('sha256', ikm, salt, 'Content-Encoding: nonce\0', 12)),
    );
    decipher.setAuthTag(body.subarray(-16));
    const text = Buffer.concat([decipher.update(body.subarray(86, -16)), decipher.final()]);
    return JSON.parse(text.subarray(0, text.lastIndexOf(2)).toString()) as PushPayload;
  }
}

function makeRepo(devices: PushDeviceRow[] = []) {
  return {
    listReachable: vi.fn().mockResolvedValue(devices),
    save: vi.fn<(device: NewPushDevice) => Promise<number>>().mockResolvedValue(3),
    remove: vi.fn().mockResolvedValue(true),
    removeById: vi.fn().mockResolvedValue(undefined),
    countFailure: vi.fn().mockResolvedValue(undefined),
    clearFailures: vi.fn().mockResolvedValue(undefined),
    keepKeys: vi.fn((make: () => unknown) => Promise.resolve(make())),
  };
}

function makeService(repo: ReturnType<typeof makeRepo>, { allowPrivate = true, appUrl = 'http://localhost:5173' } = {}) {
  const app = { appUrl } as ConstructorParameters<typeof PushService>[2];
  return new PushService(repo as unknown as PushRepository, new PushSender({ allowPrivate }), app);
}

const PAYLOAD: PushPayload = {
  v: 1,
  type: 'offer',
  requestId: 12,
  offerId: 'o1',
  title: 'Bleak House',
  text: 'Found: read by Miriam Margolyes, 43 h',
  kind: 'audiobook',
  compare: [{ field: 'narrator', verdict: 'same', wanted: 'Miriam Margolyes', found: 'Miriam Margolyes' }],
  match: 91,
};

const user = (overrides: Partial<RequestUser> = {}) => ({ id: 5, ...overrides }) as RequestUser;

describe('PushService', () => {
  const phone = new Phone();
  let warnings: string[];

  beforeAll(() => phone.start());
  afterAll(() => phone.stop());
  beforeEach(() => {
    phone.received.length = 0;
    phone.answers = [];
    warnings = [];
    vi.spyOn(Logger.prototype, 'log').mockImplementation(() => undefined);
    vi.spyOn(Logger.prototype, 'warn').mockImplementation((message: string) => void warnings.push(message));
  });
  afterEach(() => vi.restoreAllMocks());

  describe('send', () => {
    it('reaches every device with a message only the device can read', async () => {
      const repo = makeRepo([phone.device(1), phone.device(2, { failures: 4 })]);
      const service = makeService(repo, { appUrl: 'https://books.example/app' });

      await expect(service.send(5, PAYLOAD, { urgency: 'high', topic: 'order-12', ttlSeconds: 259_200 })).resolves.toEqual({ sent: 2, failed: 0 });

      expect(repo.listReachable).toHaveBeenCalledWith(5);
      expect(phone.received.map(({ path }) => path).sort()).toEqual(['/up/secret-1', '/up/secret-2']);
      const { headers, body } = phone.received[0];
      expect(headers).toMatchObject({ ttl: '259200', urgency: 'high', topic: 'order-12', 'content-encoding': 'aes128gcm' });
      expect(body.includes('Margolyes')).toBe(false);
      expect(phone.read(body)).toEqual(PAYLOAD);

      const [, claims] = /^vapid t=[^.]+\.([^.]+)\./.exec(headers.authorization!)!;
      expect(JSON.parse(Buffer.from(claims, 'base64url').toString())).toMatchObject({ aud: phone.origin, sub: 'https://books.example' });
      expect(headers.authorization).toContain(`k=${await service.publicKey()}`);
      expect(repo.clearFailures).toHaveBeenCalledWith([1, 2]);
    });

    it('names the project, not a person or an address, when the server has no https address', async () => {
      const service = makeService(makeRepo([phone.device(1)]));
      await service.send(5, PAYLOAD);
      const claims = phone.received[0].headers.authorization!.split('.')[1];
      expect((JSON.parse(Buffer.from(claims, 'base64url').toString()) as { sub: string }).sub).toBe('https://github.com/bookorbit');
    });

    it('forgets a device its push service no longer knows and counts other failures', async () => {
      const repo = makeRepo([phone.device(1)]);
      const service = makeService(repo);
      phone.answers = [{ status: 410 }];
      await expect(service.send(5, PAYLOAD)).resolves.toEqual({ sent: 0, failed: 1 });
      expect(repo.removeById).toHaveBeenCalledWith(1);

      repo.removeById.mockClear();
      phone.answers = [{ status: 403 }];
      await expect(service.send(5, PAYLOAD)).resolves.toEqual({ sent: 0, failed: 1 });
      expect(repo.removeById).not.toHaveBeenCalled();
      expect(repo.countFailure).toHaveBeenLastCalledWith([1]);
      expect(warnings.join()).toContain('error="403"');
      expect(warnings.join()).not.toContain('secret');
    });

    it('does not follow a redirect', async () => {
      phone.answers = [{ status: 307, headers: { location: `${phone.origin}/elsewhere` } }];
      await expect(makeService(makeRepo([phone.device(1)])).send(5, PAYLOAD)).resolves.toEqual({ sent: 0, failed: 1 });
      expect(phone.received.map(({ path }) => path)).toEqual(['/up/secret-1']);
    });

    it('never connects to a private address unless the server allows it', async () => {
      const repo = makeRepo([phone.device(1), phone.device(2, { endpoint: phone.origin.replace('http:', 'https:') })]);
      await expect(makeService(repo, { allowPrivate: false }).send(5, PAYLOAD)).resolves.toEqual({ sent: 0, failed: 2 });
      expect(phone.received).toHaveLength(0);
    });

    it('is not stopped by one broken device', async () => {
      const repo = makeRepo([phone.device(1, { p256dh: 'broken' }), phone.device(2, { endpoint: 'not an address' }), phone.device(3)]);
      await expect(makeService(repo).send(5, PAYLOAD)).resolves.toEqual({ sent: 1, failed: 2 });
    });

    it('never throws, whatever the database does', async () => {
      const repo = makeRepo([phone.device(1)]);
      repo.clearFailures.mockRejectedValue(new Error('gone away'));
      await expect(makeService(repo).send(5, PAYLOAD)).resolves.toEqual({ sent: 1, failed: 0 });
      repo.listReachable.mockRejectedValue(new Error('gone away'));
      await expect(makeService(repo).send(5, PAYLOAD)).resolves.toEqual({ sent: 0, failed: 0 });
      await expect(makeService(repo).hasDevices(5)).resolves.toBe(false);
    });

    it('sends nothing and makes no keys for a user without devices', async () => {
      const repo = makeRepo();
      await expect(makeService(repo).send(5, PAYLOAD)).resolves.toEqual({ sent: 0, failed: 0 });
      await expect(makeService(repo).hasDevices(5)).resolves.toBe(false);
      expect(repo.keepKeys).not.toHaveBeenCalled();
    });
  });

  it('asks for its keys again after they could not be loaded', async () => {
    const repo = makeRepo();
    const service = makeService(repo);
    repo.keepKeys.mockRejectedValueOnce(new Error('gone away'));
    await expect(service.publicKey()).rejects.toThrow('gone away');
    const key = await service.publicKey();
    expect(Buffer.from(key, 'base64url')).toHaveLength(65);
    await expect(service.publicKey()).resolves.toBe(key);
    expect(repo.keepKeys).toHaveBeenCalledTimes(2);
  });

  describe('register', () => {
    const dto = (overrides = {}) => {
      const { p256dh, auth } = phone.device(1);
      return { endpoint: 'https://93.184.215.14/up/abc', p256dh, auth, label: 'Pixel', ...overrides };
    };

    it('stores the device with the sign-in it came with', async () => {
      const repo = makeRepo();
      const service = makeService(repo, { allowPrivate: false });
      const key = { kind: 'api_key', keyId: 8 } as RequestUser['credential'];
      await expect(service.register(user({ credential: key }), dto())).resolves.toBe(3);
      expect(repo.save).toHaveBeenLastCalledWith({ userId: 5, ...dto(), apiKeyId: 8, sessionId: null });
      await service.register(user({ credential: { kind: 'session', sessionId: 4 } }), dto());
      expect(repo.save).toHaveBeenLastCalledWith(expect.objectContaining({ apiKeyId: null, sessionId: 4 }));
    });

    it.each([
      ['plain http', { endpoint: 'http://93.184.215.14/up' }],
      ['this machine', { endpoint: 'https://127.0.0.1/up' }],
      ['the home network', { endpoint: 'https://192.168.1.4/up' }],
      ['the metadata service', { endpoint: 'https://169.254.169.254/latest' }],
      ['a password in the address', { endpoint: 'https://a:b@93.184.215.14/up' }],
      ['a key off the curve', { p256dh: Buffer.concat([Buffer.from([4]), Buffer.alloc(64, 7)]).toString('base64url') }],
    ])('refuses %s', async (_case, overrides) => {
      const repo = makeRepo();
      await expect(makeService(repo, { allowPrivate: false }).register(user(), dto(overrides))).rejects.toBeInstanceOf(BadRequestException);
      expect(repo.save).not.toHaveBeenCalled();
    });

    it('takes a server at home where private addresses are allowed, but never the metadata service', async () => {
      const service = makeService(makeRepo());
      await expect(service.register(user(), dto({ endpoint: 'http://192.168.1.4:8773/upX' }))).resolves.toBe(3);
      await expect(service.register(user(), dto({ endpoint: 'http://169.254.169.254/latest' }))).rejects.toBeInstanceOf(BadRequestException);
    });
  });

  it('removes only by the user and the exact address', async () => {
    const repo = makeRepo();
    await expect(makeService(repo).unregister(5, ' https://PUSH.example/Abc ')).resolves.toBe(true);
    expect(repo.remove).toHaveBeenCalledWith(5, 'https://push.example/Abc');
    await expect(makeService(repo).unregister(5, 'nonsense')).resolves.toBe(false);
  });
});
