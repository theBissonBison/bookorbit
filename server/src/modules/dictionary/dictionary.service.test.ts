import { BadGatewayException, NotFoundException } from '@nestjs/common';

import { DictionaryService } from './dictionary.service';

const FREE_DICTIONARY = 'https://api.dictionaryapi.dev/api/v2/entries/en/';
const WIKTIONARY = 'https://en.wiktionary.org/api/rest_v1/page/definition/';

function ok(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
}

/** One Wiktionary page of English noun senses. */
function noun(...definitions: string[]) {
  return { en: [{ partOfSpeech: 'Noun', definitions: definitions.map((definition) => ({ definition, examples: [] })) }] };
}

const HELLO = [
  {
    word: 'hello',
    phonetic: '/top/',
    phonetics: [{ text: '/hɛˈloʊ/' }, { text: '/həˈləʊ/', audio: 'https://outside.example/hello.mp3' }],
    meanings: [
      { partOfSpeech: 'noun', definitions: [{ definition: 'A greeting.', example: 'She said hello.' }] },
      { partOfSpeech: 'verb', definitions: [{ definition: 'To greet.' }] },
      { partOfSpeech: 'noun', definitions: [{ definition: 'A call for attention.' }] },
    ],
  },
];

describe('DictionaryService', () => {
  let service: DictionaryService;
  let fetchMock: ReturnType<typeof vi.fn<(url: string) => Promise<Response>>>;

  beforeEach(() => {
    service = new DictionaryService();
    fetchMock = vi.fn<(url: string) => Promise<Response>>();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  /** Answers each address from the pages given, and 404 for every other. */
  function serve(pages: Record<string, unknown>) {
    fetchMock.mockImplementation((url: string) =>
      Promise.resolve(url in pages ? ok(pages[url]) : new Response(JSON.stringify({ title: 'Not found' }), { status: 404 })),
    );
  }

  function wiktionary(pages: Record<string, unknown>) {
    serve(Object.fromEntries(Object.entries(pages).map(([word, page]) => [WIKTIONARY + encodeURIComponent(word), page])));
  }

  const requested = () => fetchMock.mock.calls.map(([url]) => url);

  it('answers an English word from Free Dictionary, one entry per part of speech and no outside address', async () => {
    serve({ [`${FREE_DICTIONARY}hello`]: HELLO });
    await expect(service.lookup('hello')).resolves.toEqual({
      word: 'hello',
      phonetic: '/həˈləʊ/',
      audioUrl: null,
      provider: 'free-dictionary',
      entries: [
        {
          partOfSpeech: 'noun',
          sourceWord: 'hello',
          definitions: [
            { definition: 'A greeting.', example: 'She said hello.' },
            { definition: 'A call for attention.', example: null },
          ],
        },
        { partOfSpeech: 'verb', sourceWord: 'hello', definitions: [{ definition: 'To greet.', example: null }] },
      ],
    });
    expect(requested()).toEqual([`${FREE_DICTIONARY}hello`]);
  });

  it.each([
    ['does not know the word', () => new Response('{}', { status: 404 })],
    ['is failing', () => new Response('', { status: 500 })],
    ['answers nothing useful', () => ok([])],
  ])('asks Wiktionary when Free Dictionary %s', async (_name, freeDictionary) => {
    fetchMock.mockImplementation((url: string) => Promise.resolve(url.startsWith(FREE_DICTIONARY) ? freeDictionary() : ok(noun('A greeting.'))));
    await expect(service.lookup('hello', 'en-US')).resolves.toMatchObject({ provider: 'wiktionary', phonetic: null });
  });

  it.each(['pt', 'pt-BR', 'por', ' Portuguese '])('reads only the section of the language asked for, given as %j', async (lang) => {
    wiktionary({
      nada: {
        es: [{ partOfSpeech: 'Pronoun', definitions: [{ definition: 'Spanish sense.' }] }],
        pt: [{ partOfSpeech: 'Pronoun', definitions: [{ definition: '<a href="/wiki/nothing">nothing</a>', examples: ['Não há <b>nada</b>.'] }] }],
      },
    });
    const result = await service.lookup('nada', lang);
    expect(result.entries).toEqual([
      { partOfSpeech: 'Pronoun', sourceWord: 'nada', definitions: [{ definition: 'nothing', example: 'Não há nada.' }] },
    ]);
    expect(requested()).toEqual([`${WIKTIONARY}nada`]);
  });

  it('reads English when the language is unknown', async () => {
    wiktionary({ hello: noun('A greeting.') });
    await service.lookup('hello', 'some-unknown-language');
    expect(requested()).toEqual([`${FREE_DICTIONARY}hello`, `${WIKTIONARY}hello`]);
  });

  it('turns markup into plain text and drops scripts, styles and empty senses', async () => {
    wiktionary({
      fare: {
        fr: [
          null,
          { partOfSpeech: 'Verb', definitions: 'none' },
          {
            partOfSpeech: 'Verb',
            definitions: [
              {
                definition: 'To go<style>.a{color:red}</style> &amp;\n\n come<script>alert(1)</script>.',
                examples: [{ text: 42 }, { text: '<i>Go</i> on.' }],
              },
              { definition: '<span> </span>' },
              { definition: 42 },
            ],
          },
        ],
      },
    });
    const result = await service.lookup('fare', 'fr');
    expect(result.entries[0].definitions).toEqual([{ definition: 'To go & come.', example: 'Go on.' }]);
  });

  it('puts the word into the address safely', async () => {
    wiktionary({ 'coração/ação?#': { pt: [{ partOfSpeech: 'Noun', definitions: [{ definition: 'A sense.' }] }] } });
    await service.lookup('coração/ação?#', 'pt');
    expect(requested()).toEqual([`${WIKTIONARY}cora%C3%A7%C3%A3o%2Fa%C3%A7%C3%A3o%3F%23`]);
  });

  it('shows at most five senses for each part of speech', async () => {
    wiktionary({ mouse: noun('1.', '2.', '3.', '4.', '5.', '6.') });
    expect((await service.lookup('mouse')).entries[0].definitions).toHaveLength(5);
  });

  describe('a word that is a form of another', () => {
    it('is followed to the word that carries the meaning', async () => {
      wiktionary({ candelabras: noun('plural of candelabra'), candelabra: noun('plural of candelabrum'), candelabrum: noun('A candle holder.') });
      expect((await service.lookup('candelabras')).entries.map((entry) => entry.sourceWord)).toEqual(['candelabras', 'candelabra', 'candelabrum']);
    });

    it.each(['simple past and past participle of walk', 'Alternative spelling of walk.', '(informal) plural of walk'])(
      'is recognised by %j',
      async (gloss) => {
        wiktionary({ probe: noun(gloss), walk: noun('To move on foot.') });
        expect((await service.lookup('probe')).entries.map((entry) => entry.sourceWord)).toEqual(['probe', 'walk']);
      },
    );

    it.each(['Informal form of address used by juniors.', 'An act of running.', 'One of the two halves of a whole.', 'plural of ice cream'])(
      'is not seen in the real definition %j',
      async (definition) => {
        wiktionary({ probe: noun(definition) });
        expect((await service.lookup('probe')).entries).toHaveLength(1);
      },
    );

    it('stops at loops, at two steps, and at three other words', async () => {
      wiktionary({ alpha: noun('plural of beta'), beta: noun('plural of alpha') });
      expect((await service.lookup('alpha')).entries).toHaveLength(2);

      wiktionary({ one: noun('plural of two'), two: noun('plural of three'), three: noun('plural of four'), four: noun('Too far.') });
      expect((await service.lookup('one')).entries.map((entry) => entry.sourceWord)).toEqual(['one', 'two', 'three']);

      const pointers = ['ant', 'bat', 'cat', 'dog'];
      wiktionary({
        many: { en: pointers.map((word) => ({ partOfSpeech: word, definitions: [{ definition: `plural of ${word}` }] })) },
        ...Object.fromEntries(pointers.map((word) => [word, noun('An animal.')])),
      });
      expect((await service.lookup('many')).entries.map((entry) => entry.sourceWord)).toEqual([
        ...Array<string>(4).fill('many'),
        'ant',
        'bat',
        'cat',
      ]);
    });

    it('is still answered when the other word cannot be fetched, which is tried again next time', async () => {
      fetchMock.mockImplementation((url: string) =>
        url === `${WIKTIONARY}mice` ? Promise.resolve(ok(noun('plural of mouse'))) : Promise.reject(new Error('down')),
      );
      expect((await service.lookup('mice')).entries.map((entry) => entry.sourceWord)).toEqual(['mice']);

      fetchMock.mockClear();
      wiktionary({ mouse: noun('A small rodent.') });
      expect((await service.lookup('mice')).entries.map((entry) => entry.sourceWord)).toEqual(['mice', 'mouse']);
      expect(requested()).not.toContain(`${WIKTIONARY}mice`);
    });
  });

  it('answers 404 for a word nobody knows, and remembers it', async () => {
    serve({});
    await expect(service.lookup('zzzz')).rejects.toBeInstanceOf(NotFoundException);
    await expect(service.lookup('zzzz')).rejects.toMatchObject({ response: { errorCode: 'DICTIONARY_WORD_NOT_FOUND' } });
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('asks for a word once for every reader who looks it up', async () => {
    serve({ [`${FREE_DICTIONARY}hello`]: HELLO });
    await Promise.all([service.lookup('hello'), service.lookup('hello', 'eng')]);
    await service.lookup('hello', 'en-GB');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('answers 502, and forgets it, when a dictionary that might know the word is down', async () => {
    fetchMock.mockImplementation((url: string) =>
      url.startsWith(FREE_DICTIONARY) ? Promise.reject(new Error('down')) : Promise.resolve(new Response('', { status: 404 })),
    );
    const failed = service.lookup('hello');
    await expect(failed).rejects.toBeInstanceOf(BadGatewayException);
    await expect(failed).rejects.toMatchObject({ response: { errorCode: 'DICTIONARY_UNAVAILABLE' } });

    serve({ [`${FREE_DICTIONARY}hello`]: HELLO });
    await expect(service.lookup('hello')).resolves.toMatchObject({ word: 'hello' });
  });

  describe('when one source is asked for by name', () => {
    const WIKIPEDIA = 'https://en.wikipedia.org/api/rest_v1/page/summary/';
    const sense = (definition: string) => [{ definition }];

    it('asks only Free Dictionary, and only for English', async () => {
      serve({ [`${WIKTIONARY}hello`]: noun('A greeting.') });
      await expect(service.lookup('hello', 'en', 'free-dictionary')).rejects.toBeInstanceOf(NotFoundException);
      await expect(service.lookup('hallo', 'de', 'free-dictionary')).rejects.toBeInstanceOf(NotFoundException);
      expect(requested()).toEqual([`${FREE_DICTIONARY}hello`]);
    });

    it('asks only Wiktionary, and names each language with the wanted one first', async () => {
      serve({
        [`${FREE_DICTIONARY}mist`]: HELLO,
        [`${WIKTIONARY}mist`]: {
          da: [{ partOfSpeech: 'Verb', language: 'Danish', definitions: sense('imperative of miste') }],
          en: [
            { partOfSpeech: 'Noun', language: 'English', definitions: sense('Fine drops in the air.') },
            { partOfSpeech: 'Verb', language: 'English', definitions: sense('To form mist.') },
          ],
          other: [
            { partOfSpeech: 'Noun', language: 'Middle English', definitions: sense('mist') },
            { partOfSpeech: 'Noun', language: 'Old English', definitions: sense('gloom') },
          ],
        },
      });
      const result = await service.lookup('mist', 'en', 'wiktionary');
      expect(result).toMatchObject({ word: 'mist', provider: 'wiktionary', url: 'https://en.wiktionary.org/wiki/mist' });
      expect('entries' in result && result.entries.map((entry) => `${entry.partOfSpeech}, ${entry.language}`)).toEqual([
        'Noun, English',
        'Verb, English',
        'Verb, Danish',
        'Noun, Middle English',
        'Noun, Old English',
      ]);
      expect(requested()).toEqual([`${WIKTIONARY}mist`]);
    });

    it('explains a foreign word in an English book, which the plain lookup does not', async () => {
      wiktionary({ merci: { fr: [{ partOfSpeech: 'Interjection', language: 'French', definitions: sense('thank you') }] } });
      await expect(service.lookup('merci', 'en', 'wiktionary')).resolves.toMatchObject({ entries: [{ language: 'French' }] });
      await expect(service.lookup('merci', 'en')).rejects.toBeInstanceOf(NotFoundException);
    });

    it('finds a word with the capital of a sentence', async () => {
      wiktionary({
        Mist: { de: [{ partOfSpeech: 'Noun', language: 'German', definitions: sense('manure') }] },
        mist: { en: [{ partOfSpeech: 'Noun', language: 'English', definitions: sense('Fine drops in the air.') }] },
      });
      await expect(service.lookup('Mist', 'en', 'wiktionary')).resolves.toMatchObject({ word: 'mist', entries: [{ language: 'English' }] });
      await expect(service.lookup('Mist', 'de', 'wiktionary')).resolves.toMatchObject({ word: 'Mist', entries: [{ language: 'German' }] });
    });

    it('limits how many other languages it lists', async () => {
      wiktionary({
        a: { other: Array.from({ length: 150 }, (_, i) => ({ partOfSpeech: 'Letter', language: `Language ${i}`, definitions: sense('A.') })) },
      });
      const result = await service.lookup('a', 'en', 'wiktionary');
      expect('entries' in result && result.entries).toHaveLength(12);
    });

    it('answers the opening of a Wikipedia article in the language of the word', async () => {
      const article = (title: string, page: string) => ({ title, extract: ` ${title} is weather. `, content_urls: { desktop: { page } } });
      serve({
        [`${WIKIPEDIA}candles`]: article('Candle', 'https://en.wikipedia.org/wiki/Candle'),
        'https://de.wikipedia.org/api/rest_v1/page/summary/Nebel': article('Nebel', 'https://de.wikipedia.org/wiki/Nebel'),
      });
      await expect(service.lookup('candles', undefined, 'wikipedia')).resolves.toEqual({
        title: 'Candle',
        extract: 'Candle is weather.',
        url: 'https://en.wikipedia.org/wiki/Candle',
        provider: 'wikipedia',
      });
      await expect(service.lookup('Nebel', 'German', 'wikipedia')).resolves.toMatchObject({ url: 'https://de.wikipedia.org/wiki/Nebel' });
    });

    it.each([undefined, 'https://outside.example/Fog', 42])('never links outside Wikipedia, given %j', async (page) => {
      serve({ [`${WIKIPEDIA}fog`]: { title: 'Fog bank', extract: 'Fog.', content_urls: { desktop: { page } } } });
      await expect(service.lookup('fog', 'en', 'wikipedia')).resolves.toMatchObject({ url: 'https://en.wikipedia.org/wiki/Fog%20bank' });
    });

    it('answers 404 for an article that does not exist or says nothing, and 502 when Wikipedia is down', async () => {
      serve({ [`${WIKIPEDIA}empty`]: { title: 'Empty', extract: '' } });
      await expect(service.lookup('zzzz', 'en', 'wikipedia')).rejects.toBeInstanceOf(NotFoundException);
      await expect(service.lookup('empty', 'en', 'wikipedia')).rejects.toBeInstanceOf(NotFoundException);
      fetchMock.mockRejectedValue(new Error('down'));
      await expect(service.lookup('fog', 'en', 'wikipedia')).rejects.toBeInstanceOf(BadGatewayException);
    });
  });
});
