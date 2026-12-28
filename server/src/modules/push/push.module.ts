import { Module } from '@nestjs/common';
import { ConfigModule } from '@nestjs/config';

import { pushConfig } from './push.config';
import { PushController } from './push.controller';
import { PushRepository } from './push.repository';
import { PushSender } from './push.sender';
import { PushService } from './push.service';

@Module({
  imports: [ConfigModule.forFeature(pushConfig)],
  controllers: [PushController],
  providers: [PushRepository, PushSender, PushService],
  exports: [PushService],
})
export class PushModule {}
