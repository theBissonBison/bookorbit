import { Module } from '@nestjs/common';

import { AuthModule } from '../auth/auth.module';
import { BookRequestModule } from '../book-request/book-request.module';
import { LibraryModule } from '../library/library.module';
import { NotificationModule } from '../notification/notification.module';
import { PushModule } from '../push/push.module';
import { EditionOrderEngine } from './edition-order-engine.service';
import { EditionOrderNotifier } from './edition-order-notifier.service';
import { EditionOrderRepository } from './edition-order.repository';
import { EditionRequestController } from './edition-request.controller';
import { EditionRequestService } from './edition-request.service';

/** One way: this drives the request pipeline, which knows of it only through `RequestConfirmationService`. */
@Module({
  imports: [BookRequestModule, PushModule, NotificationModule, LibraryModule, AuthModule],
  controllers: [EditionRequestController],
  providers: [EditionRequestService, EditionOrderEngine, EditionOrderNotifier, EditionOrderRepository],
})
export class EditionRequestModule {}
