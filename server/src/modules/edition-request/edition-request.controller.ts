import { Body, Controller, Get, HttpCode, HttpStatus, Param, ParseIntPipe, Post, Query } from '@nestjs/common';
import { AuditAction, AuditResource, Permission } from '@bookorbit/types';

import { Auditable } from '../../common/decorators/auditable.decorator';
import { CurrentUser } from '../../common/decorators/current-user.decorator';
import { RequirePermission } from '../../common/decorators/require-permission.decorator';
import type { RequestUser } from '../../common/types/request-user';
import { AnswerOfferDto, CreateEditionOrderDto, ListEditionOrdersDto } from './dto/edition-order.dto';
import { EditionRequestService } from './edition-request.service';

/** Ordering one particular edition of a book. Every route is about the caller's own orders, whatever else they may manage. */
@Controller('edition-requests')
@RequirePermission(Permission.BookRequestAccess)
export class EditionRequestController {
  constructor(private readonly service: EditionRequestService) {}

  @Post()
  @Auditable({
    action: AuditAction.BookRequestCreate,
    resource: AuditResource.BookRequest,
    getResourceId: (_req, body) => (body as { requestId?: number } | undefined)?.requestId,
    description: 'Ordered an edition of a book',
  })
  create(@Body() dto: CreateEditionOrderDto, @CurrentUser() user: RequestUser) {
    return this.service.create(dto, user);
  }

  @Get()
  list(@Query() query: ListEditionOrdersDto, @CurrentUser() user: RequestUser) {
    return this.service.list(query, user);
  }

  @Get('offers')
  listOffers(@CurrentUser() user: RequestUser) {
    return this.service.listOffers(user);
  }

  @Get(':requestId')
  getOne(@Param('requestId', ParseIntPipe) requestId: number, @CurrentUser() user: RequestUser) {
    return this.service.getOne(requestId, user);
  }

  @Post(':requestId/accept')
  @HttpCode(HttpStatus.OK)
  @Auditable({
    action: AuditAction.BookRequestGrab,
    resource: AuditResource.BookRequest,
    getResourceId: (req) => Number(req.params.requestId),
    description: 'Confirmed a release found for a book request',
  })
  accept(@Param('requestId', ParseIntPipe) requestId: number, @Body() dto: AnswerOfferDto, @CurrentUser() user: RequestUser) {
    return this.service.accept(requestId, dto, user);
  }

  @Post(':requestId/refuse')
  @HttpCode(HttpStatus.OK)
  refuse(@Param('requestId', ParseIntPipe) requestId: number, @Body() dto: AnswerOfferDto, @CurrentUser() user: RequestUser) {
    return this.service.refuse(requestId, dto, user);
  }

  @Post(':requestId/search')
  @HttpCode(HttpStatus.OK)
  searchNow(@Param('requestId', ParseIntPipe) requestId: number, @CurrentUser() user: RequestUser) {
    return this.service.searchNow(requestId, user);
  }

  @Post(':requestId/cancel')
  @HttpCode(HttpStatus.OK)
  @Auditable({
    action: AuditAction.BookRequestCancel,
    resource: AuditResource.BookRequest,
    getResourceId: (req) => Number(req.params.requestId),
    description: 'Cancelled a book request',
  })
  cancel(@Param('requestId', ParseIntPipe) requestId: number, @CurrentUser() user: RequestUser) {
    return this.service.cancel(requestId, user);
  }
}
