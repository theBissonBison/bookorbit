import { ACTIVE_BOOK_REQUEST_DOWNLOAD_STATUSES, DELIVERY_BY_DOWNLOAD_SOURCE, DOWNLOAD_STALLED_AFTER_MS } from '@bookorbit/types';
import type { BookRequestDownloadSource, BookRequestDownloadStatus } from '@bookorbit/types';

import type { BookRequestDownloadRow } from '../../../db/schema';
import { interpretRelease, selectReleaseUnit, type ReleaseMediaKind, type ReleaseUnit } from '../../scanner/lib/release-plan';
import type { DownloadClientFile } from '../download-clients/download-client-adapter';

/**
 * Marks an attempt that was given up because its torrent stood still. The torrent stays in its
 * client while another is looked for, and this is what finds it there again.
 */
export const STALLED_FAILURE_CODE = 'stalled';
/** Such an attempt once its torrent has nothing left to do for the request. */
export const STALLED_SETTLED_FAILURE_CODE = 'stalled_settled';

type Moving = Pick<BookRequestDownloadRow, 'status' | 'source' | 'lastProgressAt' | 'grabbedAt' | 'createdAt'>;

export function lastMovedAt(download: Pick<Moving, 'lastProgressAt' | 'grabbedAt' | 'createdAt'>): Date {
  return download.lastProgressAt ?? download.grabbedAt ?? download.createdAt;
}

/** Since when a torrent has stood still, once that is long enough to call it stalled. */
export function stalledSince(download: Moving, now = Date.now()): Date | null {
  if (!ACTIVE_BOOK_REQUEST_DOWNLOAD_STATUSES.includes(download.status as BookRequestDownloadStatus)) return null;
  if (DELIVERY_BY_DOWNLOAD_SOURCE[download.source as BookRequestDownloadSource] !== 'torrent') return null;
  const since = lastMovedAt(download);
  return now - since.getTime() >= DOWNLOAD_STALLED_AFTER_MS ? since : null;
}

export type StalledVerdict =
  /** The book arrived whole. Only these files beside it did not. */
  | { kind: 'extras_missing'; extras: DownloadClientFile[] }
  /** Files of the book itself are missing or have holes. `files` is 0 when nothing is known about them. */
  | { kind: 'book_incomplete'; missing: number; files: number }
  /** Everything the client was asked for is there, and it still does not call the torrent finished. */
  | { kind: 'whole' };

/** Picks the wanted one of several books, as the import would. Null when nobody can say. */
export type ChooseUnit = (units: readonly ReleaseUnit[]) => Promise<string | null>;

/** Formats a reader can lay out itself, any of which will do when a better one did not arrive. */
const REFLOWABLE_FORMATS = new Set(['epub', 'kepub', 'azw3', 'azw', 'mobi', 'fb2']);

/**
 * Whether a torrent that stands still already holds the book it was fetched for.
 *
 * Read by the interpreter the import uses, so what is called complete here is what the import will
 * take. A file counts as arrived only when the client has checked every piece of it.
 */
export async function assessStalledFiles(
  files: readonly DownloadClientFile[],
  mediaKind: ReleaseMediaKind,
  choose: ChooseUnit,
): Promise<StalledVerdict> {
  if (files.length === 0) return { kind: 'book_incomplete', missing: 0, files: 0 };
  const extras = files.filter((file) => file.wanted && !file.complete);
  if (extras.length === 0) return { kind: 'whole' };

  const { units, containers, broken } = readRelease(files);
  const needed = units.length === 0 ? containers : await neededPaths(units, broken, mediaKind, choose);
  const missing = needed.filter((path) => broken.has(path)).length;
  if (needed.length === 0 || missing > 0) return { kind: 'book_incomplete', missing, files: needed.length };
  return { kind: 'extras_missing', extras };
}

/**
 * What an import must not touch in a finished torrent, relative to its folder: files the client was
 * told to skip and never got in full, and every file of an audiobook that lacks some of its parts,
 * which would otherwise pass for a shorter one.
 *
 * A finished torrent has every file that was not skipped. While its client checks it once more, all
 * of them read as missing, which says nothing about the book.
 */
export function unusablePaths(files: readonly DownloadClientFile[]): Set<string> {
  if (files.length === 0) return new Set();
  const { units, broken } = readRelease(files.map((file) => ({ ...file, complete: file.complete || file.wanted })));
  if (broken.size === 0) return broken;
  const unusable = new Set(broken);
  for (const unit of units) {
    if (!arrived(unit, broken)) for (const file of unit.files) unusable.add(file.path);
  }
  return unusable;
}

function readRelease(files: readonly DownloadClientFile[]): { units: ReleaseUnit[]; containers: string[]; broken: Set<string> } {
  const { root, paths } = belowRoot(files.map((file) => file.path));
  const plan = interpretRelease(
    files.map((file, index) => ({ path: paths[index]!, sizeBytes: file.sizeBytes })),
    { rootName: root },
  );
  return {
    units: plan.units,
    containers: plan.containers.map((container) => container.path),
    broken: new Set(paths.filter((_, index) => !files[index]!.complete)),
  };
}

/** A torrent of several files usually wraps them in one folder, which is the release and not a part of it. */
function belowRoot(paths: string[]): { root: string | null; paths: string[] } {
  const root = paths[0]!.split('/')[0]!;
  if (!paths.every((path) => path.startsWith(`${root}/`))) return { root: null, paths };
  return { root, paths: paths.map((path) => path.slice(root.length + 1)) };
}

async function neededPaths(units: ReleaseUnit[], broken: Set<string>, mediaKind: ReleaseMediaKind, choose: ChooseUnit): Promise<string[]> {
  const selection = selectReleaseUnit({ units, ignored: [], containers: [], truncated: false }, { mediaKind });
  const wanted = selection.kind === 'unit' ? selection.unit : await chosenOf(units, choose);
  if (wanted && arrived(wanted, broken)) return contentPaths(wanted, broken);

  // The same book in another format may have arrived where the first choice did not.
  const whole = units.filter((unit) => unit.mediaKind === mediaKind && arrived(unit, broken));
  const other = whole.length > 0 ? await chosenOf(whole, choose) : null;
  if (other) return contentPaths(other, broken);
  if (wanted) return contentPaths(wanted, new Set());

  // Nobody can say which book of a collection is the wanted one, so it takes all of them.
  const ofKind = units.filter((unit) => unit.mediaKind === mediaKind);
  return (ofKind.length > 0 ? ofKind : units).flatMap((unit) => contentPaths(unit, new Set()));
}

async function chosenOf(units: readonly ReleaseUnit[], choose: ChooseUnit): Promise<ReleaseUnit | null> {
  const path = await choose(units);
  return units.find((unit) => unit.primaryPath === path) ?? null;
}

/** An audiobook is all of its parts. An ebook unit is one book in several formats, and one good format is enough. */
function arrived(unit: ReleaseUnit, broken: ReadonlySet<string>): boolean {
  const content = unit.files.filter((file) => file.role === 'content');
  if (unit.mediaKind === 'audiobook') return content.every((file) => !broken.has(file.path));
  return !broken.has(unit.primaryPath) || content.some((file) => !broken.has(file.path) && REFLOWABLE_FORMATS.has(file.format ?? ''));
}

function contentPaths(unit: ReleaseUnit, broken: ReadonlySet<string>): string[] {
  const content = unit.files.filter((file) => file.role === 'content').map((file) => file.path);
  return unit.mediaKind === 'audiobook' ? content : content.filter((path) => !broken.has(path));
}
