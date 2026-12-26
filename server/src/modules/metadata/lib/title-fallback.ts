import { basename, extname } from 'path';

import { parseBookFilename } from './filename-parser';

/** What programs write when they know no title. A book that carries one of these is as good as untitled. */
export const PLACEHOLDER_TITLES = [
  'untitled',
  'untitled document',
  'untitled book',
  'unknown',
  'unknown title',
  'no title',
  'notitle',
  '[no title]',
] as const;

export function isMissingTitle(title: string | null | undefined): boolean {
  const text = title?.trim().toLowerCase() ?? '';
  return text === '' || (PLACEHOLDER_TITLES as readonly string[]).includes(text);
}

/**
 * The title of a book that names none itself: its file's name, or its folder's when it is an audiobook in many
 * files, whose names only number the tracks. Null when the name says nothing either.
 */
export function titleFromFile(book: { filePath: string; folderPath: string | null; audioFileCount: number; isAudio: boolean }): string | null {
  const folder = book.folderPath ? basename(book.folderPath) : '';
  const names = book.isAudio && book.audioFileCount > 1 && folder ? [`${folder}.folder`, book.filePath] : [book.filePath];
  for (const name of names) {
    const title = parseBookFilename(name).title || basename(name, extname(name)).trim();
    if (!isMissingTitle(title)) return title.slice(0, 1000);
  }
  return null;
}
