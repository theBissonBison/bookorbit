import { cleanWorkTitle, titleWithoutSubtitle } from './work-title';

it.each([
  ['Bleak House (Annotated)', 'Bleak House'],
  ['Bleak House (Dramatised)', 'Bleak House'],
  ['Bleak House (AmazonClassics Edition)', 'Bleak House'],
  ['Bleak House [Unabridged]', 'Bleak House'],
  ['Casa desolata [Bleak House]', 'Casa desolata'],
  ['Bleak House: Unabridged', 'Bleak House'],
  ["Harry Potter and the Sorcerer's Stone, Book 1", "Harry Potter and the Sorcerer's Stone"],
  ['Dune (Dune Chronicles, Book 1)', 'Dune'],
  ['The Final Empire (Mistborn #1)', 'The Final Empire'],
  // What belongs to the title stays.
  ['Birds, Beasts and Relatives (and Other Animals)', 'Birds, Beasts and Relatives (and Other Animals)'],
  ['Catch-22', 'Catch-22'],
  ['[Untitled]', '[Untitled]'],
])('reads %s as %s', (title, work) => {
  expect(cleanWorkTitle(title)).toBe(work);
});

it.each([
  ['Sapiens: A Brief History of Humankind', 'Sapiens'],
  ['Educated - A Memoir', 'Educated'],
  ['Catch-22', null],
  ['Dune', null],
])('finds the short title of %s', (title, short) => {
  expect(titleWithoutSubtitle(title)).toBe(short);
});
