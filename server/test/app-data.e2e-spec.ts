import { randomUUID } from 'node:crypto';
import type { AppDataEntry, AppDataPage, AppInfoResponse, CreatedApiKey } from '@bookorbit/types';
import { hash } from 'bcryptjs';
import { eq } from 'drizzle-orm';

import * as schema from '../src/db/schema';
import { closeE2EContext, createE2EContext, type E2EContext } from './e2e/app-harness';

const PASSWORD = 'app-data-pass1';

/** What an app stores for its user has to come back whole, newest first in rank, and to nobody else. */
describe('App data (e2e)', { timeout: 120_000 }, () => {
  let ctx: E2EContext;
  let anna: { id: number; key: string };
  let ben: { id: number; key: string };

  beforeAll(async () => {
    ctx = await createE2EContext({ isolateAppData: true });
    anna = await createReader();
    ben = await createReader();
  });
  afterAll(() => closeE2EContext(ctx));

  async function createReader() {
    const username = `app-data-${randomUUID()}`;
    const [user] = await ctx.db
      .insert(schema.users)
      .values({
        username,
        name: 'Reader',
        email: `${username}@example.com`,
        passwordHash: await hash(PASSWORD, 4),
        isDefaultPassword: false,
        provisioningMethod: 'local',
        isSuperuser: true,
      })
      .returning({ id: schema.users.id });
    const login = await ctx.app.inject({ method: 'POST', url: '/api/v1/auth/login', payload: { username, password: PASSWORD } });
    const headers = { authorization: `Bearer ${login.json<{ accessToken: string }>().accessToken}` };
    const created = await ctx.app.inject({ method: 'POST', url: '/api/v1/api-keys', headers, payload: { name: 'Phone' } });
    return { id: user!.id, key: created.json<CreatedApiKey>().token };
  }

  const save = (key: string, entries: object[]) =>
    ctx.app.inject({ method: 'PATCH', url: '/api/v1/app-data', headers: { 'x-api-key': key }, payload: { entries } });

  async function read(key: string, since?: string): Promise<AppDataPage> {
    const answer = await ctx.app.inject({ method: 'GET', url: `/api/v1/app-data${since ? `?since=${since}` : ''}`, headers: { 'x-api-key': key } });
    expect(answer.statusCode, answer.body).toBe(200);
    return answer.json<AppDataPage>();
  }

  async function readAll(key: string, since?: string): Promise<{ keys: string[]; cursor: string }> {
    const keys: string[] = [];
    let page = await read(key, since);
    for (keys.push(...page.entries.map((entry) => entry.key)); page.hasMore; keys.push(...page.entries.map((entry) => entry.key))) {
      page = await read(key, page.cursor);
    }
    return { keys, cursor: page.cursor };
  }

  const values = (entries: AppDataEntry[]) => Object.fromEntries(entries.map((entry) => [entry.key, entry.value]));

  it('says that it can', async () => {
    const info = await ctx.app.inject({ method: 'GET', url: '/api/v1/app-info', headers: { 'x-api-key': anna.key } });
    expect(info.json<AppInfoResponse>().features).toContain('app-data');
  });

  it('gives everything back, to its owner only', async () => {
    const entries = [
      { key: 'pref:theme', value: { s: 'nord' }, at: 10 },
      { key: 'pref:wallpaper', value: { b: false }, at: 10 },
      { key: 'word:Müßiggang/„x“', value: { meaning: 'idleness', known: true }, at: 10 },
      { key: 'bare', value: false, at: 10 },
    ];
    const saved = await save(anna.key, entries);
    expect(saved.statusCode, saved.body).toBe(204);
    const page = await read(anna.key);
    expect(values(page.entries)).toEqual(values(entries));
    expect(page).toMatchObject({ hasMore: false, total: 4 });
    expect(await read(ben.key)).toMatchObject({ entries: [], total: 0 });
  });

  it('lets the newest change win, whichever arrives last', async () => {
    await save(anna.key, [{ key: 'pref:theme', value: { s: 'dark' }, at: 30 }]);
    await save(anna.key, [{ key: 'pref:theme', value: { s: 'light' }, at: 20 }]);
    expect(values((await read(anna.key)).entries)['pref:theme']).toEqual({ s: 'dark' });
    await save(anna.key, [{ key: 'pref:theme', value: null, at: 40 }]);
    expect((await read(anna.key)).entries).toContainEqual({ key: 'pref:theme', value: null, at: 40 });
  });

  it('hands out many entries in pages, each once', async () => {
    for (let part = 0; part < 6; part++) {
      const entries = Array.from({ length: 200 }, (_, i) => ({ key: `word:${part}-${i}`, value: { n: i }, at: 5 }));
      expect((await save(ben.key, entries)).statusCode).toBe(204);
    }
    const { keys, cursor } = await readAll(ben.key);
    expect(keys).toHaveLength(1200);
    expect(new Set(keys).size).toBe(1200);
    await save(ben.key, [{ key: 'word:later', value: 1, at: 5 }]);
    expect((await readAll(ben.key, cursor)).keys).toContain('word:later');
  });

  it('stays out of the way of the web preferences', async () => {
    const headers = { 'x-api-key': anna.key };
    await ctx.app.inject({ method: 'PUT', url: '/api/v1/user-preferences/locale', headers, payload: { settings: { locale: 'en' } } });
    await save(anna.key, [{ key: 'locale', value: 'mine', at: 5 }]);
    const locale = await ctx.app.inject({ method: 'GET', url: '/api/v1/user-preferences/locale', headers });
    expect(locale.json()).toMatchObject({ settings: { locale: 'en' } });
    expect((await read(anna.key)).entries.filter((entry) => entry.key === 'locale')).toEqual([{ key: 'locale', value: 'mine', at: 5 }]);
  });

  it('refuses what makes no sense', async () => {
    for (const entry of [
      { key: '', value: 1, at: 1 },
      { key: 'a', at: 1 },
      { key: 'a', value: 1, at: 0 },
      { key: 'a', value: 1 },
      { key: 'x'.repeat(301), value: 1, at: 1 },
      { key: 'a\n', value: 1, at: 1 },
    ]) {
      expect((await save(anna.key, [entry])).statusCode, JSON.stringify(entry)).toBe(400);
    }
    expect((await save(anna.key, [])).statusCode).toBe(400);
    const strange = await ctx.app.inject({ method: 'GET', url: '/api/v1/app-data?since=yesterday', headers: { 'x-api-key': anna.key } });
    expect(strange.statusCode).toBe(400);
    const nobody = await ctx.app.inject({ method: 'GET', url: '/api/v1/app-data' });
    expect(nobody.statusCode).toBe(401);
  });

  it('forgets everything with its owner', async () => {
    await ctx.db.delete(schema.users).where(eq(schema.users.id, ben.id));
    expect(await ctx.db.query.userPreferences.findFirst({ where: eq(schema.userPreferences.userId, ben.id) })).toBeUndefined();
  });
});
