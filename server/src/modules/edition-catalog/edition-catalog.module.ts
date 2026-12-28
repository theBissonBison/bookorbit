import { Module } from '@nestjs/common';
import { ConfigModule } from '@nestjs/config';

import { BookRequestModule } from '../book-request/book-request.module';
import { CoverModule } from '../cover/cover.module';
import { MetadataFetchModule } from '../metadata-fetch/metadata-fetch.module';
import { MetadataPreferencesModule } from '../metadata-preferences/metadata-preferences.module';
import { editionCatalogConfig } from './edition-catalog.config';
import { EditionCatalogController } from './edition-catalog.controller';
import { EditionCatalogService } from './edition-catalog.service';
import { AudibleEditionsSource } from './sources/audible-editions.source';
import { LibriVoxEditionsSource } from './sources/librivox-editions.source';
import { OpenLibraryEditionsSource } from './sources/open-library-editions.source';
import { ProviderEditionsSource } from './sources/provider-editions.source';

@Module({
  imports: [ConfigModule.forFeature(editionCatalogConfig), MetadataFetchModule, MetadataPreferencesModule, BookRequestModule, CoverModule],
  controllers: [EditionCatalogController],
  providers: [EditionCatalogService, AudibleEditionsSource, LibriVoxEditionsSource, OpenLibraryEditionsSource, ProviderEditionsSource],
  exports: [EditionCatalogService],
})
export class EditionCatalogModule {}
