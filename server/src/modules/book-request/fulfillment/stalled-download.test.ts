import type { DownloadClientFile } from '../download-clients/download-client-adapter';
import { assessStalledFiles, stalledSince, unusablePaths, type ChooseUnit } from './stalled-download';

/** `+` in front of a path that arrived in full, `-` in front of one that did not, `x` for one the client was told to skip. */
function files(...marked: string[]): DownloadClientFile[] {
  return marked.map((entry, index) => ({
    index,
    path: entry.slice(1),
    sizeBytes: 1000,
    wanted: !entry.startsWith('x'),
    complete: entry.startsWith('+'),
  }));
}

const nobodyKnows: ChooseUnit = () => Promise.resolve(null);
const choosing =
  (part: string): ChooseUnit =>
  (units) =>
    Promise.resolve(units.find((unit) => unit.primaryPath.includes(part))?.primaryPath ?? null);

describe('assessStalledFiles', () => {
  /** The torrent this was written for: one piece of 546 that nobody has, in the middle of part five. */
  it('does not take an audiobook with a hole in one of its parts for a whole one', async () => {
    const parts = ['+01 - London Below', '+02 - Earls Court', '+03 - The Angel', '+04 - The Black Friars', '-05 - Market Afloat', '+06 - The Key'];
    const torrent = files(...parts.map((part) => `${part[0]}Neverwhere/${part.slice(1)}.mp3`));

    expect(await assessStalledFiles(torrent, 'audiobook', nobodyKnows)).toEqual({ kind: 'book_incomplete', missing: 1, files: 6 });
  });

  it.each([
    [
      'cover, notes and cue sheet of an audiobook',
      'audiobook',
      files('+Book/01.mp3', '+Book/02.mp3', '-Book/cover.jpg', '-Book/info.nfo', '-Book/x.cue'),
    ],
    ['a cover beside one m4b', 'audiobook', files('+Book.m4b', '-cover.jpg')],
    ['a sample and a padding file', 'audiobook', files('+B/a.m4b', '-B/Sample/sample.mp3', '-B/.pad/123', '-B/____padding_file/0')],
    ['the ebook that came with an audiobook', 'audiobook', files('+B/01.mp3', '+B/02.mp3', '-B/Booklet.pdf')],
    ['a lesser format of an ebook', 'ebook', files('+B/Dune.epub', '-B/Dune.pdf', '-B/Dune.mobi')],
    ['the best format of an ebook, when another good one is there', 'ebook', files('-B/Dune.epub', '+B/Dune.azw3')],
    ['notes beside a packed ebook', 'ebook', files('+B/b.rar', '+B/b.r00', '-B/b.nfo')],
  ] as const)('can do without %s', async (_what, mediaKind, torrent) => {
    const missing = torrent.filter((file) => !file.complete);
    expect(await assessStalledFiles(torrent, mediaKind, nobodyKnows)).toEqual({ kind: 'extras_missing', extras: missing });
  });

  it.each([
    ['the only file', 'ebook', files('-Dune.epub'), 1, 1],
    ['a disc of an audiobook', 'audiobook', files('+B/CD 1/01.mp3', '-B/CD 2/01.mp3', '-B/CD 2/02.mp3'), 2, 3],
    ['everything but a scan of an ebook', 'ebook', files('-B/Dune.epub', '+B/Dune.pdf'), 1, 2],
    ['one volume of an archive', 'ebook', files('+B/b.rar', '-B/b.r00', '+B/b.nfo'), 1, 2],
    ['a part that was deselected by hand, beside a cover', 'audiobook', files('+B/01.mp3', 'xB/02.mp3', '-B/cover.jpg'), 1, 2],
  ] as const)('cannot do without %s', async (_what, mediaKind, torrent, missing, total) => {
    expect(await assessStalledFiles(torrent, mediaKind, nobodyKnows)).toEqual({ kind: 'book_incomplete', missing, files: total });
  });

  describe('of a collection', () => {
    const collection = files('+C/Emma.epub', '-C/Persuasion.epub', '-C/Sanditon.epub', '-C/cover.jpg');

    it('needs only the book that was asked for', async () => {
      expect(await assessStalledFiles(collection, 'ebook', choosing('Emma'))).toEqual({ kind: 'extras_missing', extras: collection.slice(1) });
      expect(await assessStalledFiles(collection, 'ebook', choosing('Sanditon'))).toEqual({ kind: 'book_incomplete', missing: 1, files: 1 });
    });

    it('needs all of them while nobody says which it is, and never settles for the one that happens to be there', async () => {
      expect(await assessStalledFiles(collection, 'ebook', nobodyKnows)).toEqual({ kind: 'book_incomplete', missing: 2, files: 3 });
    });
  });

  it('takes the other recording format when the preferred one has holes', async () => {
    const both = files('-B/Book.m4b', '+B/01.mp3', '+B/02.mp3');
    const preferred: ChooseUnit = (units) => Promise.resolve((units.find((unit) => unit.primaryPath.endsWith('m4b')) ?? units[0]!).primaryPath);
    expect(await assessStalledFiles(both, 'audiobook', preferred)).toEqual({ kind: 'extras_missing', extras: [both[0]] });
  });

  it('knows nothing of a torrent whose files are not known, and nothing to leave out of one that lacks none', async () => {
    expect(await assessStalledFiles([], 'ebook', nobodyKnows)).toEqual({ kind: 'book_incomplete', missing: 0, files: 0 });
    expect(await assessStalledFiles(files('+Dune.epub'), 'ebook', nobodyKnows)).toEqual({ kind: 'whole' });
  });
});

describe('unusablePaths', () => {
  it('names what never arrived, below the folder of the release', () => {
    expect([...unusablePaths(files('+B/01.mp3', '+B/02.mp3', 'xB/cover.jpg'))]).toEqual(['cover.jpg']);
    expect([...unusablePaths(files('+01.mp3', 'xcover.jpg'))]).toEqual(['cover.jpg']);
    expect(unusablePaths(files('+B/01.mp3')).size).toBe(0);
    expect(unusablePaths([]).size).toBe(0);
  });

  it('keeps the parts of an incomplete recording from passing for a shorter one', () => {
    expect([...unusablePaths(files('+B/Book.m4b', '+B/01.mp3', 'xB/02.mp3'))].sort()).toEqual(['01.mp3', '02.mp3']);
  });

  it('keeps the formats of an ebook that did arrive', () => {
    expect([...unusablePaths(files('+B/Dune.epub', 'xB/Dune.mobi'))]).toEqual(['Dune.mobi']);
  });

  /** qBittorrent goes on calling a torrent finished while it checks it again, and reports no piece of it until it is done. */
  it('leaves nothing out of a finished torrent that is being checked again, or whose client does not know its pieces', () => {
    expect(unusablePaths(files('-Dune.epub')).size).toBe(0);
    expect(unusablePaths(files('-B/01.mp3', '-B/02.mp3', '-B/cover.jpg')).size).toBe(0);
    expect([...unusablePaths(files('-B/01.mp3', '-B/02.mp3', 'xB/cover.jpg'))]).toEqual(['cover.jpg']);
  });
});

describe('stalledSince', () => {
  const now = Date.now();
  const ago = (minutes: number) => new Date(now - minutes * 60_000);
  const attempt = { status: 'downloading', source: 'magnet', lastProgressAt: ago(61), grabbedAt: ago(500), createdAt: ago(500) } as const;

  it('starts an hour after the last data, or after the download was handed over', () => {
    expect(stalledSince(attempt, now)).toEqual(ago(61));
    expect(stalledSince({ ...attempt, lastProgressAt: ago(59) }, now)).toBeNull();
    expect(stalledSince({ ...attempt, status: 'queued', lastProgressAt: null }, now)).toEqual(ago(500));
  });

  it('is only said of a torrent that is still being downloaded', () => {
    expect(stalledSince({ ...attempt, status: 'importing' }, now)).toBeNull();
    expect(stalledSince({ ...attempt, status: 'failed' }, now)).toBeNull();
    expect(stalledSince({ ...attempt, source: 'nzb_file' }, now)).toBeNull();
    expect(stalledSince({ ...attempt, source: 'upload' }, now)).toBeNull();
  });
});
