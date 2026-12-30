import { Module } from '@nestjs/common';

import { DbModule } from '../../db/db.module';
import { AppDataController } from './app-data.controller';
import { AppDataRepository } from './app-data.repository';
import { AppDataService } from './app-data.service';

@Module({
  imports: [DbModule],
  controllers: [AppDataController],
  providers: [AppDataService, AppDataRepository],
})
export class AppDataModule {}
