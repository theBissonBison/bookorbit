import { plainToInstance } from 'class-transformer';
import { validate } from 'class-validator';

import { SearchEditionsDto } from './search-editions.dto';

async function check(query: Record<string, unknown>) {
  const dto = plainToInstance(SearchEditionsDto, query);
  return { dto, invalid: (await validate(dto, { whitelist: true, forbidNonWhitelisted: true })).map(({ property }) => property) };
}

describe('SearchEditionsDto', () => {
  it('takes a free text and a kind', async () => {
    const { dto, invalid } = await check({ q: '  bleak   house ', kind: 'audiobook', author: ' Charles Dickens' });
    expect(invalid).toEqual([]);
    expect(dto).toMatchObject({ q: 'bleak house', author: 'Charles Dickens' });
  });

  it.each([
    ['no text', { kind: 'ebook' }, 'q'],
    ['one letter', { q: ' a ', kind: 'ebook' }, 'q'],
    ['a long text', { q: 'x'.repeat(201), kind: 'ebook' }, 'q'],
    ['a list of texts', { q: ['a', 'b'], kind: 'ebook' }, 'q'],
    ['an unknown kind', { q: 'dune', kind: 'comic' }, 'kind'],
    ['a long author', { q: 'dune', kind: 'ebook', author: 'x'.repeat(201) }, 'author'],
    ['anything else', { q: 'dune', kind: 'ebook', limit: '9999' }, 'limit'],
  ])('refuses %s', async (_case, query, property) => expect((await check(query)).invalid).toEqual([property]));
});
