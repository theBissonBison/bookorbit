import { BOOK_REQUEST_MEDIA_KINDS } from '@bookorbit/types';
import type { BookRequestMediaKind } from '@bookorbit/types';
import { Transform } from 'class-transformer';
import { IsIn, IsOptional, IsString, Length, MaxLength } from 'class-validator';

const singleSpaced = ({ value }: { value: unknown }) => (typeof value === 'string' ? value.replace(/\s+/g, ' ').trim() : value);

export class SearchEditionsDto {
  /** Title, author, narrator, publisher or year in any order, or an ISBN. */
  @Transform(singleSpaced)
  @IsString()
  @Length(2, 200)
  q!: string;

  @IsIn(BOOK_REQUEST_MEDIA_KINDS)
  kind!: BookRequestMediaKind;

  @IsOptional()
  @Transform(singleSpaced)
  @IsString()
  @MaxLength(200)
  author?: string;
}
