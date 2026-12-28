import { bookKey, learnWork, matchLevel, readSearchText, workTitle, withoutArticle } from './edition-match';
import { anEdition, found } from './test-editions';

const level = (query: string, edition: Parameters<typeof anEdition>[0] = {}) => matchLevel(readSearchText(query), anEdition(edition));

describe('matchLevel', () => {
  it.each(['bleak house dickens', 'dickens bleak house', 'Charles Dickens: Bleak House', 'the bleak house by dickens', 'bleek house dikens'])(
    'takes "%s" in any order and spelling',
    (query) => expect(level(query)).toBe('exact'),
  );

  it('does not hold an edition remark or the author in the title against it', () => {
    expect(level('bleak house', { title: 'Bleak House (AmazonClassics Edition)' })).toBe('exact');
    expect(level('1984 orwell', { title: 'George Orwell’s 1984', authors: ['George Orwell'] })).toBe('exact');
    expect(level('martian weir', { title: 'The Martian', authors: ['Andy Weir'] })).toBe('exact');
  });

  it('tells a longer title from the one that was typed', () => {
    expect(level('dune herbert', { title: 'Dune Messiah', authors: ['Frank Herbert'] })).toBe('full');
    expect(level('dune herbert', { title: 'Dune', authors: ['Frank Herbert'] })).toBe('exact');
  });

  it('finds a book of stopwords', () => {
    expect(level('it king', { title: 'It', authors: ['Stephen King'] })).toBe('exact');
  });

  it('uses narrator, publisher and year to choose, not to find', () => {
    const newton = { narrators: ['Thandiwe Newton'], publishedYear: 2024, publisher: 'Audible Originals' };
    expect(level('bleak house 2024 newton originals', newton)).toBe('exact');
    expect(level('bleak house 2024')).toBe('partial');
    expect(level('bleak house', { title: 'Emma', authors: ['Jane Austen'], narrators: ['Bleak House Players'] })).not.toBe('exact');
  });

  it('is not misled by another book of the same author or the first name of a narrator', () => {
    expect(level('bleak house dickens', { title: 'David Copperfield' })).toBe('none');
    expect(level('martian weir', { title: 'Artemis', authors: ['Andy Weir'] })).toBe('none');
    expect(level('emma austen', { title: 'Persuasion', authors: ['Jane Austen'], narrators: ['Emma Thompson'] })).toBe('partial');
  });

  it('lists what an author wrote when only the author is typed', () => {
    expect(level('dickens', { title: 'Hard Times' })).toBe('full');
  });

  it('recognises an ISBN and an ASIN', () => {
    expect(level('978-0-14-303761-3', { isbn13: '9780143037613' })).toBe('exact');
    expect(level('0143037617', { isbn13: '9780143037613' })).toBe('exact');
    expect(level('9780143037613', { isbn13: '9780141198354' })).toBe('none');
    expect(level('b0dfz53mv3', { asin: 'B0DFZ53MV3' })).toBe('exact');
  });
});

describe('learnWork', () => {
  const martian = { title: 'The Martian: A Novel', authors: ['Andy Weir'], narrators: ['Wil Wheaton'], publishedYear: 2020 };

  it('tells the words of the title from those of the people', () => {
    expect(learnWork(readSearchText('the martian by andy weir'), [found(martian)])).toEqual({
      title: 'The Martian',
      typedTitle: 'the martian',
      author: 'Andy Weir',
    });
    expect(learnWork(readSearchText('weir martian wheaton 2020'), [found(martian)])).toMatchObject({ typedTitle: 'martian', author: 'Andy Weir' });
    expect(learnWork(readSearchText('1984 orwell'), [found({ title: '1984', authors: ['George Orwell'], publishedYear: 1984 })])).toMatchObject({
      typedTitle: '1984',
    });
  });

  it('names no author that was not typed, and no title when only an author was', () => {
    expect(learnWork(readSearchText('martian'), [found(martian)])!.author).toBeUndefined();
    expect(learnWork(readSearchText('andy weir'), [found(martian)])).toMatchObject({ typedTitle: undefined, author: 'Andy Weir' });
  });

  it('learns nothing from half a match', () => {
    expect(learnWork(readSearchText('project hail mary'), [found({ title: 'Hail Mary', authors: ['J.R. Rain'] })])).toBeNull();
  });
});

describe('titles', () => {
  it('reduces a title to that of the work', () => {
    expect(workTitle('Bleak House (AmazonClassics Edition)')).toBe('Bleak House');
    expect(workTitle('Bleak House [2/2]: Part Two')).toBe('Bleak House');
    expect(workTitle('(Untitled)')).toBe('(Untitled)');
    expect(withoutArticle('The Count of Monte Cristo')).toBe('Count of Monte Cristo');
    expect(withoutArticle('Anna Karenina')).toBe('Anna Karenina');
  });

  it('gives every edition of a book one key', () => {
    const key = bookKey({ title: "The Philosopher's Stone (Illustrated)", authors: ['J.K. Rowling'] });
    expect(bookKey({ title: "Philosopher's Stone", authors: ['Rowling, J. K.', 'Jim Kay'] })).toBe(key);
    expect(bookKey({ title: "Philosopher's Stone", authors: ['Colin Wilson'] })).not.toBe(key);
  });
});
