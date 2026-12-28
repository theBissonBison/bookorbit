import type { BookDockMetadata, Edition } from '@bookorbit/types';

import { isMissingTitle } from '../../metadata/lib/title-fallback';
import { samePerson, splitNames, titleSimilarity } from './release-name';
import { cleanWorkTitle, titleWithoutSubtitle } from './work-title';

export interface ImportedFile {
  embeddedMetadata: BookDockMetadata | null;
  selectedMetadata: BookDockMetadata | null;
  hasCover: boolean;
}

export interface ImportMetadata {
  metadata: BookDockMetadata;
  /** What the file says about itself that is not what was wanted, as one sentence. */
  disagreement: string | null;
}

const NOBODY = /^(?:unknown|various|n\/?a|none|anonymous|author|artist|narrator|audiobook|librivox)\b/i;
const TRACK_TITLE = /^(?:chapter|track|part|disc|cd|section|episode|file)\b[\s._-]*\d*$|^\d+$/i;
const WEB_ADDRESS = /https?:|www\.|\.(?:com|net|org|lol|nl|is|fi|se|to)\b|audio\s?book\s?bay|visit us|downloaded from/i;

/**
 * What a confirmed book is filed with. The file is asked first, because it alone knows what it is;
 * the edition the person picked fills in what the file leaves open or fills with rubbish, which
 * for audiobooks is most of it.
 *
 * What the file does say is stated again here, since the dock would otherwise prefer what it looked
 * up by itself, and that lookup knows nothing of the edition somebody chose.
 *
 * A file by another narrator is another recording. It gets the title, the author and the series, and
 * none of the facts that belong to the recording that was wanted.
 */
export function importMetadata(edition: Edition, file: ImportedFile, sameLength: boolean): ImportMetadata {
  const own = file.embeddedMetadata ?? {};
  const audio = edition.kind === 'audiobook';
  const workTitle = cleanWorkTitle(edition.title);

  const ownTitle = own.title?.trim() ?? '';
  const ownAuthors = people(own.authors);
  const authorSays =
    ownAuthors.length === 0 || edition.authors.length === 0 ? 'nothing' : ownAuthors.some(isOneOf(edition.authors)) ? 'same' : 'other';
  // Many tag the reader as the artist, which reads as the author.
  const ownNarrators = people(own.narrators).filter((person) => !isOneOf(edition.authors)(person));
  const readers = [...ownNarrators, ...(authorSays === 'other' ? ownAuthors : [])];
  const narratorTaggedAsAuthor = authorSays === 'other' && ownAuthors.every(isOneOf(edition.narrators));
  const narratorSays =
    readers.length === 0 || edition.narrators.length === 0
      ? 'nothing'
      : readers.some(isOneOf(edition.narrators))
        ? 'same'
        : ownNarrators.length > 0
          ? 'other'
          : 'nothing';

  // Only a file that is tagged with some care, which is one that names somebody, is believed to be
  // another book. A lone odd title is far more often the ripper's own.
  const otherBook = !isJunkTitle(ownTitle, edition) && !isSameWork(ownTitle, edition) && authorSays !== 'nothing';
  const strangeAuthor = authorSays === 'other' && !narratorTaggedAsAuthor;
  const otherRecording = otherBook || (audio && narratorSays === 'other' && !sameLength);

  const metadata: BookDockMetadata = { ...file.selectedMetadata };
  const set = <K extends keyof BookDockMetadata>(field: K, fromFile: BookDockMetadata[K] | null, fromEdition: BookDockMetadata[K] | null): void => {
    if (hasValue(metadata[field])) return;
    const value = hasValue(fromFile) ? fromFile : fromEdition;
    if (hasValue(value)) metadata[field] = value as BookDockMetadata[K];
  };

  set('title', otherBook ? ownTitle : null, workTitle);
  set('subtitle', cleanText(own.subtitle), otherBook ? null : edition.subtitle);
  set('authors', otherBook && strangeAuthor ? ownAuthors : null, edition.authors);
  if (!otherBook) {
    set('seriesName', cleanText(own.seriesName), edition.seriesName);
    if (metadata.seriesName === edition.seriesName) set('seriesIndex', own.seriesIndex ?? null, edition.seriesIndex);
  }
  set('language', cleanText(own.language), otherBook ? null : edition.language);
  set('description', cleanDescription(own.description), otherBook ? null : edition.description);

  if (audio) set('narrators', ownNarrators, otherRecording ? null : edition.narrators);
  // A recording of an old book is often tagged with the year the book was written.
  const ownYear = own.publishedYear ?? null;
  const yearIsOfTheWork = audio && ownYear !== null && ownYear < 1950;
  if (!otherRecording) {
    const ownDate = yearIsOfTheWork || (ownYear !== null && ownYear === edition.publishedYear) ? null : cleanText(own.publishedDate);
    const statesAnotherYear = ownYear !== null && !yearIsOfTheWork && ownYear !== edition.publishedYear;
    set('publishedDate', ownDate, statesAnotherYear ? null : edition.publishedDate);
    set('publishedYear', yearIsOfTheWork ? null : ownYear, edition.publishedYear);
    set('publisher', cleanText(own.publisher), edition.publisher);
    set('isbn13', own.isbn13 ?? null, edition.isbn13);
    set('pageCount', own.pageCount ?? null, audio ? null : edition.pageCount);
    if (edition.asin) set(audio ? 'audibleId' : 'amazonId', (audio ? own.audibleId : own.amazonId) ?? null, edition.asin);
    if (audio && (edition.recording === 'abridged' || edition.recording === 'unabridged'))
      set('abridged', own.abridged ?? null, edition.recording === 'abridged');
  }
  if (!file.hasCover && !otherBook) set('coverUrl', null, edition.coverUrl);

  return { metadata, disagreement: describeDisagreement() };

  function describeDisagreement(): string | null {
    const listed = (names: string[]): string => names.slice(0, 3).join(', ').slice(0, 150);
    if (otherBook) return `The file calls itself "${ownTitle.slice(0, 120)}"${strangeAuthor ? ` by ${listed(ownAuthors)}` : ''}.`;
    if (otherRecording) return `According to the file it is read by ${listed(ownNarrators)}.`;
    return strangeAuthor ? `The file names ${listed(ownAuthors)} where the author belongs.` : null;
  }
}

/** For a second edition of a book that is already there: "Bleak House (Simon Vance)". */
export function titleBesideAnother(edition: Edition): string | null {
  const told = edition.narrators.length > 0 ? edition.narrators.slice(0, 2).join(', ') : (edition.publisher ?? edition.publishedYear?.toString());
  return told ? `${cleanWorkTitle(edition.title)} (${told})`.slice(0, 500) : null;
}

/** Whether a title found in a file names the wanted work, with or without what is written around it. */
function isSameWork(found: string, edition: Edition): boolean {
  return workSimilarity(found, edition) >= 0.6;
}

/** 0 to 1, for a title found in a file or on a folder. */
export function workSimilarity(found: string, edition: Pick<Edition, 'title' | 'subtitle'>): number {
  const wanted = cleanWorkTitle(edition.title);
  const cleaned = cleanWorkTitle(found.replace(/_+/g, ' '));
  const wantedForms = [wanted, titleWithoutSubtitle(wanted), edition.subtitle ? `${wanted} ${edition.subtitle}` : null].filter(
    (form) => form !== null,
  );
  const foundForms = [cleaned, titleWithoutSubtitle(cleaned), ...cleaned.split(/\s[-–—]\s/)].filter((form): form is string => Boolean(form?.trim()));
  return Math.max(...wantedForms.flatMap((form) => foundForms.map((other) => titleSimilarity(form, other))));
}

function isJunkTitle(title: string, edition: Edition): boolean {
  if (isMissingTitle(title) || TRACK_TITLE.test(title) || WEB_ADDRESS.test(title)) return true;
  // A file name, or somebody's name.
  return (!/\s/.test(title) && /[_\d]/.test(title)) || [...edition.authors, ...edition.narrators].some((person) => samePerson(title, person));
}

function people(values: string[] | undefined): string[] {
  return (values ?? [])
    .flatMap(splitNames)
    .map((name) => name.trim())
    .filter((name) => name.length > 1 && !NOBODY.test(name) && !WEB_ADDRESS.test(name));
}

function isOneOf(known: string[]): (person: string) => boolean {
  return (person) => known.some((other) => samePerson(person, other));
}

function cleanText(value: string | null | undefined): string | null {
  const cleaned = value?.trim();
  return cleaned && !NOBODY.test(cleaned) && !WEB_ADDRESS.test(cleaned) ? cleaned : null;
}

/** Comment tags hold the name of the ripper far more often than a description. */
function cleanDescription(value: string | null | undefined): string | null {
  const cleaned = cleanText(value);
  return cleaned && cleaned.length >= 80 ? cleaned : null;
}

function hasValue(value: unknown): boolean {
  return Array.isArray(value) ? value.length > 0 : value !== null && value !== undefined && value !== '';
}
