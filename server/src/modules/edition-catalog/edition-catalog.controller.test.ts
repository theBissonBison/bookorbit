import { BadRequestException } from '@nestjs/common';
import { Permission } from '@bookorbit/types';
import { plainToInstance } from 'class-transformer';
import { validate } from 'class-validator';
import type { FastifyReply } from 'fastify';

import { PERMISSION_KEY } from '../../common/decorators/require-permission.decorator';
import type { RequestUser } from '../../common/types/request-user';
import type { CoverService } from '../cover/cover.service';
import { EditionCoverDto } from './dto/edition-cover.dto';
import { EditionCatalogController } from './edition-catalog.controller';
import type { EditionCatalogService } from './edition-catalog.service';

const URL = 'https://m.media-amazon.com/images/I/61831w3AqfL._SL500_.jpg';

function make() {
  const search = vi.fn().mockResolvedValue({ editions: [] });
  const proxyImage = vi.fn().mockResolvedValue({ buffer: Buffer.from('jpeg'), contentType: 'image/jpeg' });
  const headers: Record<string, string> = {};
  const reply = { header: (name: string, value: string) => (headers[name] = value), send: vi.fn((body: Buffer) => body) };
  const controller = new EditionCatalogController({ search } as unknown as EditionCatalogService, { proxyImage } as unknown as CoverService);
  return { controller, search, proxyImage, headers, reply: reply as unknown as FastifyReply };
}

describe('EditionCatalogController', () => {
  it('is for whoever may request books', () => {
    expect(Reflect.getMetadata(PERMISSION_KEY, EditionCatalogController)).toBe(Permission.BookRequestAccess);
  });

  it('passes on what was typed, and an empty author as none', async () => {
    const { controller, search } = make();
    await controller.search({ q: 'bleak house', kind: 'ebook', author: '' }, { id: 5 } as RequestUser, 'de');
    expect(search).toHaveBeenCalledWith({ query: 'bleak house', author: undefined, kind: 'ebook', locale: 'de' }, { id: 5 });
  });

  describe('cover', () => {
    it('hands out the picture that the cover proxy fetched, for the browser to keep', async () => {
      const { controller, proxyImage, reply, headers } = make();
      await expect(controller.cover({ url: URL }, reply)).resolves.toEqual(Buffer.from('jpeg'));
      expect(proxyImage).toHaveBeenCalledWith(URL);
      expect(headers).toEqual({ 'Content-Type': 'image/jpeg', 'Cache-Control': 'private, max-age=86400', 'X-Content-Type-Options': 'nosniff' });
    });

    it('does not hand out a picture that can carry a script', async () => {
      const { controller, proxyImage, reply } = make();
      proxyImage.mockResolvedValue({ buffer: Buffer.from('<svg onload="alert(1)"/>'), contentType: 'image/svg+xml' });
      await expect(controller.cover({ url: URL }, reply)).rejects.toBeInstanceOf(BadRequestException);
      expect(reply.send).not.toHaveBeenCalled();
    });

    it('passes on the refusal of the proxy', async () => {
      const { controller, proxyImage, reply } = make();
      proxyImage.mockRejectedValue(new BadRequestException('URL resolves to a private or local address'));
      await expect(controller.cover({ url: URL }, reply)).rejects.toThrow(/private/);
    });

    it.each([
      [URL, true],
      ['http://covers.openlibrary.org/b/id/1-L.jpg', false],
      ['file:///etc/passwd', false],
      ['https://localhost/a.jpg', false],
      ['https://user:password@covers.openlibrary.org/a.jpg', false],
      ['covers.openlibrary.org/a.jpg', false],
      [`https://covers.openlibrary.org/${'x'.repeat(2048)}`, false],
    ])('takes %s: %s', async (url, valid) => {
      expect(await validate(plainToInstance(EditionCoverDto, { url }))).toHaveLength(valid ? 0 : 1);
    });
  });
});
