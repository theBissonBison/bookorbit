import { Body, Controller, Get, HttpCode, HttpStatus, Patch, Query } from '@nestjs/common';
import { type AppDataPage, Permission } from '@bookorbit/types';

import { CurrentUser } from '../../common/decorators/current-user.decorator';
import { ForbidPermission } from '../../common/decorators/forbid-permission.decorator';
import type { RequestUser } from '../../common/types/request-user';
import { AppDataService } from './app-data.service';
import { ReadAppDataDto, SaveAppDataDto } from './dto/app-data.dto';

/** Settings and words of an app, kept per user, so that a new phone starts where the old one was. */
@Controller('app-data')
export class AppDataController {
  constructor(private readonly appData: AppDataService) {}

  @Get()
  read(@Query() query: ReadAppDataDto, @CurrentUser() user: RequestUser): Promise<AppDataPage> {
    return this.appData.read(user.id, query.since);
  }

  @Patch()
  @HttpCode(HttpStatus.NO_CONTENT)
  @ForbidPermission(Permission.DemoRestricted, 'Demo-restricted account cannot store app data')
  save(@Body() dto: SaveAppDataDto, @CurrentUser() user: RequestUser): Promise<void> {
    return this.appData.save(user.id, dto.entries);
  }
}
