import { editionDraft, type EditionDraft, type EditionFacts, type FoundEdition } from './edition-draft';

let counter = 0;

/** For tests: an edition of Bleak House that differs from the others only in what is given. */
export function anEdition(overrides: Partial<EditionFacts> = {}): EditionDraft {
  counter += 1;
  return editionDraft({
    provider: 'audible',
    providerLabel: 'Audible',
    providerId: `B${counter}`,
    kind: 'audiobook',
    title: 'Bleak House',
    authors: ['Charles Dickens'],
    language: 'en',
    ...overrides,
  })!;
}

export function found(overrides: Partial<EditionFacts> = {}, sameWork?: boolean): FoundEdition {
  return { edition: anEdition(overrides), ...(sameWork ? { sameWork } : {}) };
}
