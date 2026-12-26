import { isMissingTitle, titleFromFile } from './title-fallback';

const book = (filePath: string, extra: Partial<Parameters<typeof titleFromFile>[0]> = {}) => ({
  filePath,
  folderPath: '/books/A Folder',
  audioFileCount: 0,
  isAudio: false,
  ...extra,
});

describe('isMissingTitle', () => {
  it.each([null, undefined, '', '   ', 'Untitled', ' untitled ', 'UNKNOWN', 'No title'])('takes %j for no title', (title) => {
    expect(isMissingTitle(title)).toBe(true);
  });

  it.each(['Dune', 'Untitled Goose Game', 'The Unknown', '0'])('keeps %j', (title) => {
    expect(isMissingTitle(title)).toBe(false);
  });
});

describe('titleFromFile', () => {
  it('uses the name of the file without its extension', () => {
    expect(titleFromFile(book('/books/bookname.epub'))).toBe('bookname');
  });

  it('reads the name as it does for a PDF: no underscores, number or year', () => {
    expect(titleFromFile(book('/books/01. The_Way_of_Kings (2010).epub'))).toBe('The Way of Kings');
  });

  it('keeps a name that is nothing but a year in brackets', () => {
    expect(titleFromFile(book('/books/(1984).epub'))).toBe('(1984)');
  });

  it('uses the folder for an audiobook in many files', () => {
    expect(titleFromFile(book('/books/Emma/01 - Chapter 1.mp3', { folderPath: '/books/Emma', isAudio: true, audioFileCount: 24 }))).toBe('Emma');
  });

  it('does not take a dot in the folder for an extension', () => {
    expect(titleFromFile(book('/a/01.mp3', { folderPath: '/a/Dr. Jekyll', isAudio: true, audioFileCount: 2 }))).toBe('Dr. Jekyll');
  });

  it('uses the file for an audiobook in one piece', () => {
    expect(titleFromFile(book('/books/x/Emma.m4b', { isAudio: true, audioFileCount: 1 }))).toBe('Emma');
  });

  it('gives up when the file is called untitled as well', () => {
    expect(titleFromFile(book('/books/Untitled.epub'))).toBeNull();
  });

  it('never exceeds the column', () => {
    expect(titleFromFile(book(`/books/${'x'.repeat(1500)}.epub`))).toHaveLength(1000);
  });
});
