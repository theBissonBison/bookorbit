import type { Edition } from '@bookorbit/types';

import type { ReleaseCandidate } from '../../book-request/indexers/indexer-adapter';
import { edition } from '../testing/edition';
import { byMatch, durationText, matchRelease, PLAUSIBLE_MATCH } from './match-release';

const minutes = (value: number): number => value * 60;

function release(title: string, sizeBytes: number | null, posted: string, overrides: Partial<ReleaseCandidate> = {}): ReleaseCandidate {
  return {
    indexerId: 1,
    guid: `${title}:${sizeBytes}`,
    title,
    sizeBytes,
    seeders: 1,
    leechers: 0,
    publishedAt: `${posted}T00:00:00.000Z`,
    ...overrides,
  };
}

function audio(durationSeconds: number | null, bitrateKbps: number | null = null): Pick<ReleaseCandidate, 'audio'> {
  return { audio: { durationSeconds, bitrateKbps, bitrateMode: null, channels: null, samplingRateHz: null, chapterCount: null } };
}

/** What one source lists for "Bleak House", as it lists it. */
const LISTED = {
  audibleOriginal: release('Bleak House - Charles Dickens, Marty Ross [M4B] [128 Kbps]', 440_129_290, '2024-10-02'),
  bbcCollection: release('Bleak House (BBC Radio Collection) - Charles Dickens [MP3] [64 Kbps]', 153_427_640, '2019-08-05'),
  bbc1998: release('BBC Bleak House (1998) - Charles Dickens [MP3] [32 Kbps]', 68_797_071, '2019-06-23'),
  thirtyFiveHours: release('Bleak House - Charles Dickens [MP3] [64 Kbps]', 1_016_300_830, '2019-02-02'),
  whitfield: release('Bleak House - Charles Dickens [MP3] [64 Kbps]', 952_033_607, '2015-09-18', {
    narrators: ['Robert Whitfield'],
    abridged: false,
    ...audio(minutes(1978)),
  }),
  posted2008: release('Bleak House - Charles Dickens [MP3]', 507_751_956, '2008-11-12'),
  posted2012: release('Bleak house - Charles Dickens [MP3]', 1_016_300_830, '2012-02-22'),
};

/** Recordings of the same book, as a catalogue describes them. */
const BARRETT = edition({
  narrators: ['Sean Barrett', 'Teresa Gallagher'],
  durationSeconds: minutes(2114),
  publisher: 'Naxos AudioBooks',
  publishedDate: '2010-12-26',
  publishedYear: 2010,
});
const ORIGINAL_2024 = edition({
  authors: ['Charles Dickens', 'Marty Ross'],
  narrators: ['Thandiwe Newton', 'Ambika Mod', 'Mackenzie Crook', 'Mark Strong'],
  durationSeconds: minutes(461),
  publisher: 'Audible Originals',
  publishedDate: '2024-09-26',
  publishedYear: 2024,
  recording: 'dramatized',
});
const VANCE = edition({ narrators: ['Simon Vance'], durationSeconds: minutes(1977), publishedDate: '2000-12-27', publishedYear: 2000 });
const MARGOLYES = edition({
  narrators: ['Miriam Margolyes'],
  subtitle: 'The Audible Dickens Collection',
  durationSeconds: minutes(2592),
  publisher: 'Audible Studios',
  publishedDate: '2018-04-17',
  publishedYear: 2018,
});
const BBC_DRAMA = edition({
  title: 'Bleak House (Dramatised)',
  narrators: ['full cast'],
  durationSeconds: minutes(306),
  publisher: 'BBC Audio',
  publishedDate: '2006-11-29',
  publishedYear: 2006,
  recording: 'dramatized',
});

function ranking(wanted: Edition): Array<{ name: string; match: number; plausible: boolean; sameWork: boolean }> {
  return Object.entries(LISTED)
    .map(([name, candidate]) => ({ name, match: matchRelease(wanted, candidate) }))
    .sort(byMatch([]))
    .map(({ name, match }) => ({ name, match: match.match, plausible: match.plausible, sameWork: match.sameWork }));
}

const plausible = (wanted: Edition): string[] =>
  ranking(wanted)
    .filter((entry) => entry.plausible)
    .map((entry) => entry.name);

describe('matchRelease on what a source really lists', () => {
  it('finds a recording by its running time where nobody names the narrator', () => {
    const [first] = ranking(BARRETT);

    expect(first).toMatchObject({ name: 'thirtyFiveHours', plausible: true });
    expect(first!.match).toBeGreaterThanOrEqual(80);
    // The same size without a bitrate comes second, and other recordings are not even offered.
    expect(plausible(BARRETT)).toEqual(['thirtyFiveHours', 'posted2012']);
  });

  it('offers the one release of a new production and nothing else', () => {
    expect(ranking(ORIGINAL_2024)[0]!.match).toBeGreaterThanOrEqual(85);
    expect(plausible(ORIGINAL_2024)).toEqual(['audibleOriginal']);
  });

  it('takes the same running time for the same recording although the narrator goes by another name', () => {
    const [first] = ranking(VANCE);

    expect(first!.name).toBe('whitfield');
    expect(first!.match).toBeGreaterThanOrEqual(65);
    expect(first!.match).toBeLessThanOrEqual(80);
  });

  it('does not take another reader for the same one because both need about as long', () => {
    const keeble = release('Bleak House - Charles Dickens [MP3] [64 Kbps]', 981_452_800, '2018-01-10', {
      narrators: ['Peter John Keeble'],
      abridged: false,
      ...audio(minutes(2045)),
    });
    const match = matchRelease(VANCE, keeble);
    expect(match.plausible).toBe(false);
    expect(match.compare.find((line) => line.field === 'duration')?.verdict).toBe('close');
  });

  it('offers nothing where only other recordings turned up, and still knows the book', () => {
    const entries = ranking(MARGOLYES);

    expect(entries.filter((entry) => entry.plausible)).toEqual([]);
    expect(entries.every((entry) => entry.sameWork)).toBe(true);
  });

  it('prefers a radio play for a radio play', () => {
    expect(plausible(BBC_DRAMA)).toEqual(['bbcCollection', 'bbc1998']);
  });
});

describe('matchRelease on titles', () => {
  const DUNE = edition({ title: 'Dune', authors: ['Frank Herbert'], seriesName: 'Dune', seriesIndex: '1' });
  const at = (wanted: Edition, name: string, overrides: Partial<ReleaseCandidate> = {}) =>
    matchRelease(wanted, release(name, 300_000_000, '2020-01-01', overrides));

  it.each([
    'Dune - Frank Herbert',
    'Frank Herbert - Dune 1 - Dune (Unabridged)',
    'Dune (Dune #1) by Frank Herbert read by Simon Vance [64k]',
    'Frank.Herbert-Dune-AUDiOBOOK-2007-GRP',
    'Herbert, Frank - Dune [MP3]',
  ])('recognises %s', (name) => {
    expect(at(DUNE, name)).toMatchObject({ plausible: true, sameWork: true });
  });

  it.each([
    ['a sequel', 'Dune Messiah - Frank Herbert'],
    ['a sequel behind its series', 'Dune 02 - Dune Messiah - Frank Herbert'],
    ['a sequel that contains the title', 'Children of Dune - Frank Herbert'],
    ['a relative with a book of his own', 'Dune: The Duke of Caladan - Brian Herbert, Kevin J. Anderson'],
    ['a pack', 'Dune Saga Collection Books 1-6 - Frank Herbert'],
    ['a study guide', 'SparkNotes: Dune - Frank Herbert'],
    ['a one-word title without an author', 'Dune'],
  ])('does not offer %s', (_what, name) => {
    expect(at(DUNE, name).plausible).toBe(false);
  });

  it('tells two books of one name apart by the author', () => {
    const it_ = edition({ title: 'It', authors: ['Stephen King'], narrators: ['Steven Weber'] });

    expect(at(it_, 'It - Stephen King').plausible).toBe(true);
    expect(at(it_, 'It - Alexa Chung').plausible).toBe(false);
    expect(at(it_, 'It [MP3]', { author: 'Alexa Chung' })).toMatchObject({ plausible: false, sameWork: false });
    // Some sources name the reader as the author.
    expect(at(it_, 'It [MP3]', { author: 'Steven Weber' }).compare.find((line) => line.field === 'author')!.verdict).toBe('unknown');
  });

  it('separates volumes that share most of their title', () => {
    const first = edition({ title: 'Mistborn: The Final Empire', authors: ['Brandon Sanderson'], seriesName: 'Mistborn', seriesIndex: '1' });

    for (const name of ['The Final Empire (Mistborn 1) - Brandon Sanderson', 'Mistborn 1 - The Final Empire - Brandon Sanderson']) {
      expect(at(first, name).plausible).toBe(true);
    }
    expect(at(first, 'Mistborn: The Well of Ascension - Brandon Sanderson').plausible).toBe(false);

    const potter = edition({ title: "Harry Potter and the Sorcerer's Stone, Book 1", authors: ['J.K. Rowling'], narrators: ['Jim Dale'] });
    expect(at(potter, 'Harry Potter and the Sorcerers Stone - J K Rowling').plausible).toBe(true);
    // The narrator reads all of them, so only the title can tell.
    expect(at(potter, 'Harry Potter and the Chamber of Secrets - J.K. Rowling (Jim Dale)').plausible).toBe(false);
  });

  it('accepts a subtitle only one side states, and refuses a different one', () => {
    const sapiens = edition({ title: 'Sapiens', subtitle: 'A Brief History of Humankind', authors: ['Yuval Noah Harari'] });

    expect(at(sapiens, 'Sapiens - Yuval Noah Harari').plausible).toBe(true);
    expect(at(sapiens, 'Sapiens: A Brief History of Humankind - Yuval Noah Harari').plausible).toBe(true);
    expect(at(sapiens, 'Sapiens - A Brief History of Humankind').plausible).toBe(true);
    expect(at(sapiens, 'Sapiens: A Graphic History - Yuval Noah Harari').plausible).toBe(false);
  });

  it('believes a title the source states in a field of its own', () => {
    expect(at(DUNE, 'FH.D01.retail.mp3', { bookTitle: 'Dune', author: 'Frank Herbert' }).plausible).toBe(true);
    expect(at(DUNE, 'Dune - Frank Herbert', { bookTitle: 'Dune Messiah', author: 'Frank Herbert' }).plausible).toBe(false);
  });
});

describe('matchRelease on recordings', () => {
  const NAME = 'Bleak House - Charles Dickens [MP3] [64 Kbps]';
  const score = (wanted: Edition, overrides: Partial<ReleaseCandidate>, name = NAME, size: number | null = null): number =>
    matchRelease(wanted, release(name, size, '2020-01-01', overrides)).match;
  const plain = (): number => score(BARRETT, {});

  it('counts a narrator who is stated, and one whose name is in the title', () => {
    expect(score(BARRETT, { narrators: ['Sean Barrett', 'Teresa Gallagher'] })).toBeGreaterThan(plain() + 20);
    expect(score(BARRETT, {}, 'Bleak House (Barrett, Gallagher) - Charles Dickens')).toBeGreaterThan(plain() + 20);
    expect(score(BARRETT, { narrators: ['S. Barrett'] })).toBeGreaterThan(plain() + 10);
    expect(score(BARRETT, {}, 'Bleak House - Charles Dickens - read by Sean Barrett')).toBeGreaterThan(plain() + 10);
  });

  it('turns away another narrator, unless the running time is the same', () => {
    expect(score(BARRETT, { narrators: ['Hugh Dickson'] })).toBeLessThan(PLAUSIBLE_MATCH);
    expect(score(BARRETT, { narrators: ['Hugh Dickson'], ...audio(minutes(2110)) })).toBeGreaterThanOrEqual(PLAUSIBLE_MATCH);
  });

  it('does not take the author for the narrator', () => {
    const readByTheAuthor = edition({ authors: ['Neil Gaiman'], narrators: ['Neil Gaiman'], title: 'Stardust' });
    const { found } = matchRelease(readByTheAuthor, release('Stardust - Neil Gaiman [MP3]', null, '2020-01-01'));

    expect(found.narrators).toEqual([]);
  });

  it.each([
    [2114, true],
    [2190, true],
    [1700, false],
    [2600, false],
  ])('judges a stated running time of %i minutes against 2114', (stated, fits) => {
    expect(score(BARRETT, audio(minutes(stated))) >= PLAUSIBLE_MATCH).toBe(fits);
  });

  it('works the running time out from size and bitrate, and says that it did', () => {
    const { found, compare } = matchRelease(BARRETT, LISTED.thirtyFiveHours);

    expect(found.durationEstimated).toBe(true);
    expect(Math.round(found.durationSeconds! / 60)).toBe(2117);
    expect(compare.find((line) => line.field === 'duration')).toEqual({
      field: 'duration',
      verdict: 'same',
      wanted: '35 h 14 min',
      found: 'about 35 h 17 min',
    });
  });

  it('lets the right narrator outweigh a running time that is only worked out or badly typed', () => {
    const by = { narrators: ['Sean Barrett'], abridged: false };
    // 35 hours at 128 kbps, posted as 64 kbps: the estimate says 70 hours.
    const wrongBitrate = matchRelease(BARRETT, release('Bleak House - Charles Dickens [MP3] [64 Kbps]', 2_032_000_000, '2019-02-02', by));
    expect(wrongBitrate.match).toBeGreaterThanOrEqual(55);
    expect(wrongBitrate.compare.find((line) => line.field === 'duration')?.verdict).toBe('different');
    expect(
      matchRelease(BARRETT, release('Bleak House - Charles Dickens [MP3]', null, '2019-02-02', { ...by, ...audio(minutes(3000)) })).plausible,
    ).toBe(true);
    expect(
      matchRelease(BARRETT, release('Bleak House - Charles Dickens [MP3]', null, '2019-02-02', { ...by, ...audio(minutes(675)) })).plausible,
    ).toBe(false);
    // Without the name the length decides, and his abridged reading stays another recording, also when nobody calls it that.
    expect(matchRelease(BARRETT, release('Bleak House - Charles Dickens [MP3] [64 Kbps]', 2_032_000_000, '2019-02-02')).plausible).toBe(false);
    expect(
      matchRelease(BARRETT, release('Bleak House - Charles Dickens [MP3]', null, '2019-02-02', { ...by, abridged: true, ...audio(minutes(675)) }))
        .plausible,
    ).toBe(false);
  });

  it('turns away the wrong kind of recording', () => {
    expect(score(BARRETT, { abridged: true })).toBeLessThan(PLAUSIBLE_MATCH);
    expect(score(BARRETT, {}, 'Bleak House - Charles Dickens (Full Cast Dramatisation)')).toBeLessThan(PLAUSIBLE_MATCH);
    expect(score(BBC_DRAMA, {}, 'Bleak House - Charles Dickens - BBC Radio 4 Full Cast')).toBeGreaterThan(
      score(BBC_DRAMA, {}, 'Bleak House - Charles Dickens'),
    );
    expect(score(BARRETT, {}, 'Bleak House - Charles Dickens (AI voice)')).toBeLessThan(PLAUSIBLE_MATCH);
  });

  it('distrusts a post from before the recording was made, unless the recording proves itself', () => {
    const early = (overrides: Partial<ReleaseCandidate>) =>
      matchRelease(ORIGINAL_2024, release('Bleak House - Charles Dickens', null, '2015-01-01', overrides));

    expect(early({}).plausible).toBe(false);
    expect(early({}).compare.find((line) => line.field === 'year')).toMatchObject({ verdict: 'different', wanted: '2024' });
    expect(early(audio(minutes(460))).plausible).toBe(true);
    expect(early({ narrators: ['Thandiwe Newton'] }).plausible).toBe(true);
  });

  it('turns away another language, and a file too small to be the book', () => {
    const complete = { narrators: ['Sean Barrett', 'Teresa Gallagher'], ...audio(minutes(2114)) };

    expect(matchRelease(BARRETT, release(NAME, null, '2020-01-01', { ...complete, language: 'German' }))).toMatchObject({
      plausible: false,
      sameWork: false,
    });
    expect(matchRelease(BARRETT, release(NAME, null, '2020-01-01', { ...complete, language: 'English' })).plausible).toBe(true);
    expect(matchRelease(BARRETT, release(NAME, 900_000, '2020-01-01', { narrators: complete.narrators })).plausible).toBe(false);
  });

  it('stays between 0 and 100', () => {
    expect(score(BARRETT, { narrators: ['Sean Barrett', 'Teresa Gallagher'], abridged: false, ...audio(minutes(2114)) })).toBe(100);
    expect(score(BARRETT, { narrators: ['Somebody Else'], abridged: true, ...audio(minutes(90)) }, 'Collected Tales - Jane Doe')).toBe(0);
  });
});

describe('matchRelease on ebooks', () => {
  const PRINTED = edition({ kind: 'ebook', recording: null, publisher: 'Penguin Classics', publishedYear: 2003, isbn13: '9780141439723' });
  const ebook = (name: string, overrides: Partial<ReleaseCandidate> = {}) => matchRelease(PRINTED, release(name, 1_000_000, '2020-01-01', overrides));

  it('goes by title and author, and lets format, year and publisher only order what fits', () => {
    const epub = ebook('Charles Dickens - Bleak House (Penguin Classics, 2003) [EPUB]');
    const mobi = ebook('Charles Dickens - Bleak House [MOBI]');
    const pdf = ebook('Charles Dickens - Bleak House (1996) [PDF]');

    expect([epub, mobi, pdf].every((match) => match.plausible)).toBe(true);
    expect(epub.match).toBeGreaterThan(mobi.match);
    expect(mobi.match).toBeGreaterThan(pdf.match);
    expect(epub.compare.map((line) => line.field)).not.toContain('duration');
  });

  it('is certain about a matching ISBN', () => {
    expect(ebook('Bleak House - Charles Dickens [EPUB]', { isbn: '978-0-14-143972-3 9780141439723' }).match).toBeGreaterThan(
      ebook('Bleak House - Charles Dickens [EPUB]').match + 15,
    );
  });

  it('refuses another book by the same author', () => {
    expect(ebook('Charles Dickens - Hard Times [EPUB]').plausible).toBe(false);
  });
});

describe('byMatch', () => {
  it('lets the preferred format and then the seeders decide between equals only', () => {
    const entry = (format: string, seeders: number, name = 'Bleak House - Charles Dickens') => ({
      id: `${format}${seeders}`,
      match: matchRelease(edition(), release(name, null, '2020-01-01', { format, seeders })),
    });
    const entries = [entry('mp3', 50), entry('m4b', 1), entry('m4b', 9), entry('mp3', 99, 'Bleak Houses - Charles Dickens')];

    expect(entries.sort(byMatch(['m4b'])).map((item) => item.id)).toEqual(['m4b9', 'm4b1', 'mp350', 'mp399']);
  });
});

it('shows nothing that could carry a credential', () => {
  const { found, compare } = matchRelease(
    BARRETT,
    release('Bleak House - Charles Dickens', 1, '2020-01-01', {
      magnet: 'magnet:?xt=secret',
      downloadUrl: 'https://t.example/?key=secret',
      coverUrl: 'https://t.example/c?key=secret',
    }),
  );

  expect(JSON.stringify({ found, compare })).not.toContain('secret');
});

it.each([
  [126_840, '35 h 14 min'],
  [3_600, '1 h'],
  [59 * 60, '59 min'],
  [10, '1 min'],
  [0, null],
  [null, null],
])('writes %s seconds as %s', (seconds, text) => {
  expect(durationText(seconds)).toBe(text);
});
