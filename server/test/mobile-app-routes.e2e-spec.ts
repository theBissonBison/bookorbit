import { METHOD_METADATA } from '@nestjs/common/constants';
import { ModulesContainer } from '@nestjs/core';
import type { CreatedApiKey } from '@bookorbit/types';
import { io } from 'socket.io-client';

import { API_SOCKET_IO_PATH } from '../src/common/adapters/api-socket-io.adapter';
import { OFFICIAL_APP_ROUTE_KEY } from '../src/modules/app-attest/app-attest.guard';
import { androidChain } from '../src/modules/app-attest/test-fixtures/android-attestation-test-helpers';
import { closeE2EContext, createE2EContext, type E2EContext } from './e2e/app-harness';

const TIMEOUT = 120_000;
const ID = '0b6c1f0e-8d3a-4c43-9f0f-2a5f2f1d7c11';
const SOCKET_SETTLE_MS = 750;

type Route = [method: string, path: string];

/** Every route upstream answers only for the official mobile apps. */
const OFFICIAL_APP_ROUTES: Route[] = [
  ['GET', '/notebook/entries'],
  ['GET', '/notebook/overview'],
  ['GET', '/notebook/books'],
  ['GET', '/notebook/review'],
  ['GET', '/notebook/on-this-day'],
  ['POST', '/dashboard/refresh'],
  ['GET', '/dashboard/widgets/reading-goal'],
  ['GET', '/dashboard/widgets/currently-reading'],
  ['GET', '/dashboard/widgets/reading-streak'],
  ['GET', '/dashboard/widgets/highlight-of-the-day'],
  ['GET', '/dashboard/widgets/highlights'],
  ['GET', '/dashboard/widgets/monthly-challenge'],
  ['GET', '/dashboard/widgets/year-projection'],
  ['GET', '/dashboard/widgets/reading-rhythm'],
  ['GET', '/user-statistics/activity-overview'],
  ['GET', '/user-statistics/activity-calendar/2026'],
  ['GET', '/user-statistics/activity-days/2026-11-05'],
  ['GET', '/user-statistics/activity-details/session-patterns'],
  ['GET', '/user-statistics/activity-details/completion-speed'],
  ['GET', '/user-statistics/activity-details/genre-time'],
  ['GET', '/user-statistics/activity-details/pace'],
  ['GET', '/smart-scopes/1/books'],
  ['GET', '/books/1/journal'],
  ['POST', '/books/1/journal'],
  ['PATCH', `/books/1/journal/${ID}`],
  ['DELETE', `/books/1/journal/${ID}`],
  ['POST', `/books/1/journal/${ID}/restore`],
  ['DELETE', `/books/1/journal/${ID}/permanent`],
  ['GET', '/user-preferences/annotation-colors'],
  ['PUT', '/user-preferences/annotation-colors'],
  ['POST', '/achievements/celebrations/claim'],
  ['POST', `/achievements/celebrations/${ID}/acknowledge`],
  ['POST', '/tts/synthesize/captioned'],
  ['POST', '/watch-downloads'],
  ['POST', '/watch-downloads/media-overlay'],
  ['POST', '/mobile/books/files/1/locate-text'],
  ['GET', '/mobile/year-review/2026'],
  ['POST', '/mobile/visual-match'],
  ['POST', '/mobile/shelf-match'],
  ['GET', '/mobile/books/1/story-edits'],
  ['PUT', `/mobile/books/1/story-edits/${ID}`],
  ['GET', '/mobile/books/files/1/story-guide?format=1'],
  ['GET', '/mobile/books/files/1/story-guide/fixes'],
  ['PUT', `/mobile/books/files/1/story-guide/fixes/${ID}`],
  ['POST', '/mobile/vision-scan'],
  ['POST', '/mobile/reading-help'],
];

/** Routes the apps share with the web client that used to refuse every API key. */
const BUILD_AND_JOB_ROUTES: Route[] = [
  ['GET', '/books/1/story-guide'],
  ['POST', '/books/1/story-guide'],
  ['DELETE', '/books/1/story-guide'],
  ['POST', '/books/1/story-guide/retry'],
  ['POST', '/books/1/story-guide/cancel'],
  ['POST', '/books/1/story-guide/match'],
  ['POST', '/books/generation/story-guides'],
  ['POST', '/books/generation/story-guides/preview'],
  ['GET', '/ai/jobs'],
  ['POST', '/ai/jobs/actions'],
  ['GET', '/jobs'],
  ['GET', '/jobs/summary'],
  ['POST', '/jobs/actions'],
  ['GET', '/admin/ai/features/story-guides'],
  ['GET', '/admin/ai/features/story-guides/guides'],
  ['GET', '/admin/ai/features/story-guides/history'],
  ['POST', '/admin/ai/features/story-guides/delete-all'],
  ['GET', '/admin/ai/features/story-guides/speeds'],
  ['POST', '/admin/ai/features/story-guides/speeds/reset'],
];

const ACCOUNT_ROUTES: Route[] = [
  ['GET', '/auth/me'],
  ['GET', '/auth/sessions'],
  ['POST', '/auth/change-password'],
  ['GET', '/auth/oidc/identities'],
  ['GET', '/auth/magic-links'],
  ['PATCH', '/users/me'],
  ['GET', '/api-keys'],
  ['GET', '/api-keys/settings'],
  ['GET', '/admin/ai'],
];

const SOCKET_NAMESPACES = [
  '/notifications',
  '/jobs',
  '/ai-jobs',
  '/story-guides',
  '/book-requests',
  '/read-aloud',
  '/book-dock',
  '/scan',
  '/authors-enrichment',
  '/book-metadata-fetch',
  '/migration',
];

describe('Mobile app routes (e2e)', { timeout: TIMEOUT }, () => {
  let ctx: E2EContext;
  let fullKey: string;
  let limitedKey: string;

  beforeAll(async () => {
    ctx = await createE2EContext({ isolateAppData: true, appAttestNodeEnv: 'production' });
    fullKey = await createKey({ name: 'Mobile app' });
    limitedKey = await createKey({ name: 'Limited', access: 'write', admin: true });
  });

  afterAll(async () => {
    await closeE2EContext(ctx);
  });

  async function createKey(payload: object): Promise<string> {
    const created = await ctx.app.inject({ method: 'POST', url: '/api/v1/api-keys', headers: session(), payload });
    expect(created.statusCode, created.body).toBe(201);
    return created.json<CreatedApiKey>().token;
  }

  function session(): Record<string, string> {
    return { authorization: `Bearer ${ctx.adminToken}` };
  }

  async function send(method: string, path: string, headers: Record<string, string>) {
    const hasBody = method !== 'GET' && method !== 'DELETE';
    const response = await ctx.app.inject({
      method: method as 'GET',
      url: `/api/v1${path}`,
      headers: { ...(hasBody ? { 'content-type': 'application/json' } : {}), ...headers },
      ...(hasBody ? { payload: '{}' } : {}),
    });
    const isJson = String(response.headers['content-type']).includes('json') && response.body !== '';
    const errorCode = isJson ? (response.json<{ errorCode?: string } | null>()?.errorCode ?? '') : '';
    return { status: response.statusCode, errorCode };
  }

  async function mismatches(routes: Route[], headers: Record<string, string>): Promise<string[]> {
    const found: string[] = [];
    for (const [method, path] of routes) {
      const expected = await send(method, path, session());
      const actual = await send(method, path, headers);
      const refused = actual.status === 401 || actual.status === 403;
      if (refused || actual.status >= 500 || actual.status !== expected.status || actual.errorCode !== expected.errorCode) {
        found.push(`${method} ${path} -> ${actual.status} ${actual.errorCode}, a session gets ${expected.status} ${expected.errorCode}`);
      }
    }
    return found;
  }

  it.each([
    ['X-Api-Key', () => ({ 'x-api-key': fullKey })],
    ['Authorization', () => ({ authorization: `Bearer ${fullKey}` })],
  ])('answers a full access key in %s exactly as it answers a signed-in session', async (_name, headers) => {
    expect(await mismatches([...OFFICIAL_APP_ROUTES, ...BUILD_AND_JOB_ROUTES, ...ACCOUNT_ROUTES], headers())).toEqual([]);
  });

  it('answers a limited key on every app route its limits allow', async () => {
    expect(await mismatches([...OFFICIAL_APP_ROUTES, ...BUILD_AND_JOB_ROUTES], { 'x-api-key': limitedKey })).toEqual([]);
  });

  it('ignores assertion headers instead of checking them', async () => {
    const forged = {
      'x-api-key': fullKey,
      'x-bookorbit-attest-key': 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=',
      'x-bookorbit-attest-assertion': 'AAAA',
      'x-bookorbit-attest-time': String(Date.now()),
    };
    expect(await mismatches(OFFICIAL_APP_ROUTES, forged)).toEqual([]);
  });

  it('covers every route upstream keeps for the official apps', () => {
    let marked = 0;
    for (const module of ctx.app.get(ModulesContainer).values()) {
      for (const wrapper of module.controllers.values()) {
        const prototype = wrapper.metatype?.prototype as Record<string, unknown> | undefined;
        if (!prototype || !wrapper.metatype) continue;
        const classMarked = Reflect.getMetadata(OFFICIAL_APP_ROUTE_KEY, wrapper.metatype) === true;
        for (const name of Object.getOwnPropertyNames(prototype)) {
          const handler = prototype[name];
          if (typeof handler !== 'function' || Reflect.getMetadata(METHOD_METADATA, handler) === undefined) continue;
          if (classMarked || Reflect.getMetadata(OFFICIAL_APP_ROUTE_KEY, handler) === true) marked++;
        }
      }
    }
    expect(marked).toBe(OFFICIAL_APP_ROUTES.length);
  });

  it('serves every live update channel to a key under the API path', async () => {
    await ctx.app.listen(0, '127.0.0.1');
    const origin = await ctx.app.getUrl();
    const outcome = (namespace: string, token: string) =>
      new Promise<string>((resolve) => {
        const socket = io(`${origin}${namespace}`, {
          path: API_SOCKET_IO_PATH,
          transports: ['websocket'],
          auth: { token },
          reconnection: false,
          forceNew: true,
        });
        const finish = (result: string) => {
          clearTimeout(timer);
          resolve(`${namespace} ${result}`);
          socket.close();
        };
        let timer = setTimeout(() => finish('timeout'), 5_000);
        socket.on('connect', () => {
          clearTimeout(timer);
          timer = setTimeout(() => finish('open'), SOCKET_SETTLE_MS);
        });
        socket.on('disconnect', () => finish('closed'));
        socket.on('connect_error', (error) => finish(`error ${error.message}`));
      });

    expect(await Promise.all(SOCKET_NAMESPACES.map((namespace) => outcome(namespace, fullKey)))).toEqual(
      SOCKET_NAMESPACES.map((namespace) => `${namespace} open`),
    );
    expect(await outcome('/notifications', 'bok_invalid')).toBe('/notifications closed');
  });
});

describe('Official app registration (e2e)', { timeout: TIMEOUT }, () => {
  let ctx: E2EContext;

  beforeAll(async () => {
    ctx = await createE2EContext({ isolateAppData: true, appAttestNodeEnv: 'development' });
  });

  afterAll(async () => {
    await closeE2EContext(ctx);
  });

  it('still registers an attestation key, so the official apps keep working', async () => {
    const challenge = (
      await ctx.app.inject({ method: 'POST', url: '/api/v1/app-attest/challenges', headers: { authorization: `Bearer ${ctx.adminToken}` } })
    ).json() as {
      challenge: string;
    };
    // A server outside production takes the debug build's software attestation, as the emulator makes it.
    const chain = androidChain({
      challenge: Buffer.from(challenge.challenge),
      packageName: 'app.bookorbit.reader.debug',
      securityLevel: 0,
      softwareOnly: true,
    });
    const registration = await ctx.app.inject({
      method: 'POST',
      url: '/api/v1/app-attest/android-keys',
      headers: { authorization: `Bearer ${ctx.adminToken}`, 'content-type': 'application/json' },
      payload: { keyId: chain.keyId, certificateChain: chain.chain.map((der) => der.toString('base64')), challenge: challenge.challenge },
    });
    expect(registration.statusCode).toBe(201);
    expect(registration.json()).toEqual({ keyId: chain.keyId, environment: 'development' });
  });
});
