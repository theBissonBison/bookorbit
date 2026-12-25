import type { AppInfoResponse, CreatedApiKey, DictionaryResult, TtsVoice, WikipediaSummary } from '@bookorbit/types';

import { closeE2EContext, createE2EContext, type E2EContext } from './e2e/app-harness';

const TIMEOUT = 120_000;
const VOICE_SERVICE = 'http://voices.test:8880';
const SPEECH = Buffer.from('spoken words');

const PAGES: Record<string, unknown> = {
  'https://api.dictionaryapi.dev/api/v2/entries/en/lamp': [
    { word: 'lamp', phonetic: '/læmp/', meanings: [{ partOfSpeech: 'noun', definitions: [{ definition: 'A source of light.' }] }] },
  ],
  'https://en.wiktionary.org/api/rest_v1/page/definition/Hund': {
    de: [{ partOfSpeech: 'Noun', definitions: [{ definition: '<b>dog</b>', examples: ['Der <i>Hund</i> bellt.'] }] }],
  },
  'https://en.wiktionary.org/api/rest_v1/page/definition/lamp': {
    en: [{ partOfSpeech: 'Noun', language: 'English', definitions: [{ definition: 'A device that gives light.' }] }],
    nl: [{ partOfSpeech: 'Noun', language: 'Dutch', definitions: [{ definition: 'lamp' }] }],
  },
  'https://en.wikipedia.org/api/rest_v1/page/summary/lamp': {
    title: 'Lamp',
    extract: 'Lamp may refer to a source of light.',
    content_urls: { desktop: { page: 'https://en.wikipedia.org/wiki/Lamp' } },
  },
  [`${VOICE_SERVICE}/v1/audio/voices`]: { voices: [{ id: 'af_heart', name: 'af_heart' }] },
  [`${VOICE_SERVICE}/dev/captioned_speech`]: {
    audio: SPEECH.toString('base64'),
    audio_format: 'mp3',
    timestamps: [{ word: 'Hello', start_time: 0, end_time: 0.4 }],
  },
};

/** What an app needs beyond the library itself, asked for with nothing but the server address and a key. */
describe('Dictionary and voices with an API key (e2e)', { timeout: TIMEOUT }, () => {
  let ctx: E2EContext;
  let fullKey: string;
  let readKey: string;

  beforeAll(async () => {
    ctx = await createE2EContext({ isolateAppData: true });
    fullKey = await createKey({ name: 'Mobile app' });
    readKey = await createKey({ name: 'Script', access: 'read' });
    vi.stubGlobal('fetch', (input: string | URL) => {
      const url = String(input);
      if (url === `${VOICE_SERVICE}/v1/audio/speech`) return Promise.resolve(new Response(new Uint8Array(SPEECH)));
      if (url.endsWith('/unreachable')) return Promise.reject(new Error('connection refused'));
      return Promise.resolve(url in PAGES ? Response.json(PAGES[url]) : new Response('{}', { status: 404 }));
    });
  });

  afterAll(async () => {
    vi.unstubAllGlobals();
    await closeE2EContext(ctx);
  });

  async function createKey(payload: object): Promise<string> {
    const headers = { authorization: `Bearer ${ctx.adminToken}` };
    const created = await ctx.app.inject({ method: 'POST', url: '/api/v1/api-keys', headers, payload });
    expect(created.statusCode, created.body).toBe(201);
    return created.json<CreatedApiKey>().token;
  }

  function lookUp(query: string, key: string | null = fullKey) {
    return ctx.app.inject({ method: 'GET', url: `/api/v1/dictionary${query}`, headers: key ? { 'x-api-key': key } : {} });
  }

  it('says that it has a dictionary', async () => {
    const info = await ctx.app.inject({ method: 'GET', url: '/api/v1/app-info', headers: { 'x-api-key': fullKey } });
    expect(info.json<AppInfoResponse>().features).toEqual(expect.arrayContaining(['dictionary', 'dictionary-sources']));
  });

  it('asks one source by name', async () => {
    const wiktionary = await lookUp('?word=lamp&source=wiktionary');
    expect(wiktionary.statusCode, wiktionary.body).toBe(200);
    expect(wiktionary.json<DictionaryResult>()).toMatchObject({
      provider: 'wiktionary',
      url: 'https://en.wiktionary.org/wiki/lamp',
      entries: [{ language: 'English' }, { language: 'Dutch' }],
    });

    const wikipedia = await lookUp('?word=lamp&source=wikipedia', readKey);
    expect(wikipedia.statusCode, wikipedia.body).toBe(200);
    expect(wikipedia.json<WikipediaSummary>()).toEqual({
      title: 'Lamp',
      extract: 'Lamp may refer to a source of light.',
      url: 'https://en.wikipedia.org/wiki/Lamp',
      provider: 'wikipedia',
    });
  });

  it('looks words up for a full access key and for a read key', async () => {
    const english = await lookUp('?word=%20lamp%20');
    expect(english.statusCode, english.body).toBe(200);
    expect(english.json<DictionaryResult>()).toEqual({
      word: 'lamp',
      phonetic: '/læmp/',
      audioUrl: null,
      provider: 'free-dictionary',
      entries: [{ partOfSpeech: 'noun', sourceWord: 'lamp', definitions: [{ definition: 'A source of light.', example: null }] }],
    });

    const german = await lookUp('?word=Hund&lang=de-DE', readKey);
    expect(german.statusCode, german.body).toBe(200);
    expect(german.json<DictionaryResult>()).toMatchObject({
      provider: 'wiktionary',
      entries: [{ definitions: [{ definition: 'dog', example: 'Der Hund bellt.' }] }],
    });
  });

  it.each([
    ['a word nobody knows', '?word=zzzz', 404, 'DICTIONARY_WORD_NOT_FOUND'],
    ['a dictionary that is down', '?word=unreachable', 502, 'DICTIONARY_UNAVAILABLE'],
    ['no word', '', 400, undefined],
    ['an empty word', '?word=%20', 400, undefined],
    ['a source it does not have', '?word=lamp&source=other', 400, undefined],
    ['a whole paragraph', `?word=${'a'.repeat(101)}`, 400, undefined],
  ])('answers %s with a clear status', async (_name, query, status, errorCode) => {
    const response = await lookUp(query);
    expect(response.statusCode, response.body).toBe(status);
    expect(response.json<{ errorCode?: string }>().errorCode).toBe(errorCode);
  });

  it('answers nobody without a credential', async () => {
    expect((await lookUp('?word=lamp', null)).statusCode).toBe(401);
  });

  it('adds a voice service, lists its voices, and speaks with word times', async () => {
    const send = (method: 'GET' | 'POST', path: string, payload?: object) =>
      ctx.app.inject({ method, url: `/api/v1/tts${path}`, headers: { 'x-api-key': fullKey }, ...(payload ? { payload } : {}) });

    const added = await send('POST', '/admin/providers', { name: 'Voices', baseUrl: `${VOICE_SERVICE}/v1`, defaultModel: 'kokoro' });
    expect(added.statusCode, added.body).toBe(201);

    const [voice] = (await send('GET', '/voices')).json<TtsVoice[]>();
    expect(voice).toMatchObject({ id: 'af_heart', locale: 'en-US', providerName: 'Voices' });

    const request = { text: 'Hello', voiceId: voice.id, providerId: voice.providerId, speed: 1 };
    const speech = await send('POST', '/synthesize', request);
    expect(speech.statusCode, speech.body).toBe(201);
    expect(speech.headers['content-type']).toBe('audio/mpeg');
    expect(speech.rawPayload).toEqual(SPEECH);

    const captioned = await send('POST', '/synthesize/captioned', request);
    expect(captioned.statusCode, captioned.body).toBe(200);
    expect(captioned.json()).toMatchObject({ audio: SPEECH.toString('base64') });
    expect(captioned.body).toContain('"Hello"');
  });
});
