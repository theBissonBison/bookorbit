import { hasComputerVoice, recordingOf } from './edition-recording';

describe('recordingOf', () => {
  it.each([
    ['unabridged', { title: 'Bleak House' }, { format: 'unabridged' }],
    ['abridged', { title: 'Bleak House' }, { format: 'abridged' }],
    ['abridged', { title: '5 Essential Novels' }, { format: 'highlights' }],
    ['dramatized', { title: 'Bleak House', authors: ['Charles Dickens'], narrators: ['Thandiwe Newton'] }, { format: 'original_recording' }],
    ['dramatized', { title: 'Bleak House', narrators: ['full cast'] }, { format: 'unabridged' }],
    ['dramatized', { title: 'Bleak House (Dramatised)' }, { format: 'unabridged' }],
    ['dramatized', { title: 'Iron Gold (Dramatized Adaptation)' }, {}],
    ['dramatized', { title: 'The Charles Dickens BBC Radio Drama Collection' }, { format: 'unabridged' }],
    ['dramatized', { title: "The Pantaloons' Bleak House" }, { format: 'unabridged', content: 'Performance' }],
    ['unabridged', { title: 'Radio Silence' }, { format: 'unabridged' }],
    ['unabridged', { title: 'The Agatha Christie Audio Collection' }, { format: 'unabridged' }],
    ['unabridged', { title: 'Bleak House', abridged: false }, {}],
    ['abridged', { title: 'Bleak House', abridged: true }, {}],
    ['abridged', { title: 'Bleak House - Abridged' }, {}],
    [null, { title: 'Bleak House' }, {}],
    [null, { title: 'Bleak House', abridged: false }, { format: 'something new' }],
  ] as const)('is %s for %j %j', (recording, book, hints) => {
    expect(recordingOf({ ...book, narrators: 'narrators' in book ? [...book.narrators] : [], authors: [] }, hints)).toBe(recording);
  });

  it('does not call a lecture a play', () => {
    const course = { title: 'The Black Death', authors: ['Dorsey Armstrong', 'The Great Courses'], narrators: ['Dorsey Armstrong'] };
    expect(recordingOf(course, { format: 'original_recording' })).toBeNull();
  });
});

describe('hasComputerVoice', () => {
  it.each(['Virtual Voice', 'AI Voice Bob', 'Digital Voice Madison G', 'AI-narrated'])('recognises %s', (name) => {
    expect(hasComputerVoice({ title: 'Bleak House', narrators: [name] })).toBe(true);
  });

  it.each(['Sean Barrett', 'Aida Reluzco', 'Virginia Voight'])('leaves %s alone', (name) => {
    expect(hasComputerVoice({ title: 'A Voice in the Wind', narrators: [name] })).toBe(false);
  });
});
