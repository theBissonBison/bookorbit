import { BadRequestException, Controller, Get, Header, Query, Res } from '@nestjs/common';
import { Throttle } from '@nestjs/throttler';
import { Permission } from '@bookorbit/types';
import type { EditionSearchResult, Locale } from '@bookorbit/types';
import type { FastifyReply } from 'fastify';

import { CurrentUser } from '../../common/decorators/current-user.decorator';
import { RequestLocale } from '../../common/decorators/request-locale.decorator';
import { RequirePermission } from '../../common/decorators/require-permission.decorator';
import type { RequestUser } from '../../common/types/request-user';
import { CoverService } from '../cover/cover.service';
import { EditionCoverDto } from './dto/edition-cover.dto';
import { SearchEditionsDto } from './dto/search-editions.dto';
import { EditionCatalogService } from './edition-catalog.service';

/** One search asks up to a dozen public catalogues, so one client may not flood them. */
const SEARCH_THROTTLE = { default: { limit: 30, ttl: 60_000 } };
/** One search shows up to sixty covers. */
const COVER_THROTTLE = { default: { limit: 600, ttl: 60_000 } };
/** Pictures that can't carry a script, which an SVG can. */
const COVER_TYPES = new Set(['image/jpeg', 'image/jpg', 'image/png', 'image/webp', 'image/gif', 'image/avif']);

/** `edition-requests/:requestId` belongs to the edition request module; the router prefers these fixed names over it. */
@Controller('edition-requests')
@RequirePermission(Permission.BookRequestAccess)
export class EditionCatalogController {
  constructor(
    private readonly editions: EditionCatalogService,
    private readonly covers: CoverService,
  ) {}

  @Get('editions')
  @Header('Vary', 'Accept-Language')
  @Throttle(SEARCH_THROTTLE)
  search(@Query() dto: SearchEditionsDto, @CurrentUser() user: RequestUser, @RequestLocale() locale: Locale): Promise<EditionSearchResult> {
    return this.editions.search({ query: dto.q, author: dto.author || undefined, kind: dto.kind, locale }, user);
  }

  /**
   * The cover of an edition, fetched by the server. `books/cover/proxy` does the same but is there
   * to choose a new cover for a book, which takes the right to edit the library.
   */
  @Get('cover')
  @Throttle(COVER_THROTTLE)
  async cover(@Query() dto: EditionCoverDto, @Res() reply: FastifyReply) {
    const { buffer, contentType } = await this.covers.proxyImage(dto.url);
    if (!COVER_TYPES.has(contentType)) throw new BadRequestException('URL does not point to a supported image');
    reply.header('Content-Type', contentType);
    reply.header('Cache-Control', 'private, max-age=86400');
    reply.header('X-Content-Type-Options', 'nosniff');
    return reply.send(buffer);
  }
}
