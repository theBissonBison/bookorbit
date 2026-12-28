import { Body, Controller, Delete, Get, HttpCode, HttpStatus, Post, Put } from '@nestjs/common';
import { Throttle } from '@nestjs/throttler';
import { Permission } from '@bookorbit/types';

import { InteractiveOnly } from '../../common/decorators/api-key-policy.decorator';
import { CurrentUser } from '../../common/decorators/current-user.decorator';
import { ForbidPermission } from '../../common/decorators/forbid-permission.decorator';
import type { RequestUser } from '../../common/types/request-user';
import { PushEndpointDto, RegisterPushDeviceDto } from './dto/push-device.dto';
import { PushService } from './push.service';

/** Each of these can make the server call an address the client chose. */
const REGISTER_THROTTLE = { default: { limit: 30, ttl: 60_000 } };
const TEST_THROTTLE = { default: { limit: 10, ttl: 60_000 } };

/**
 * A device hears about everything of its owner's, so a key with limits of its own may not register
 * one: that takes a signed-in session or a full access key.
 */
@Controller('push')
@InteractiveOnly()
@ForbidPermission(Permission.DemoRestricted, 'Demo-restricted account cannot receive notifications')
export class PushController {
  constructor(private readonly push: PushService) {}

  @Get('key')
  async getKey(): Promise<{ publicKey: string }> {
    return { publicKey: await this.push.publicKey() };
  }

  @Put('devices')
  @Throttle(REGISTER_THROTTLE)
  async register(@Body() dto: RegisterPushDeviceDto, @CurrentUser() user: RequestUser): Promise<{ id: number }> {
    return { id: await this.push.register(user, dto) };
  }

  @Delete('devices')
  async unregister(@Body() dto: PushEndpointDto, @CurrentUser() user: RequestUser): Promise<{ removed: boolean }> {
    return { removed: await this.push.unregister(user.id, dto.endpoint) };
  }

  @Post('test')
  @HttpCode(HttpStatus.OK)
  @Throttle(TEST_THROTTLE)
  sendTest(@CurrentUser() user: RequestUser): Promise<{ sent: number; failed: number }> {
    return this.push.sendTest(user.id);
  }
}
