import { DICTIONARY_SOURCES, type DictionarySource } from '@bookorbit/types';
import { Transform } from 'class-transformer';
import { IsIn, IsNotEmpty, IsOptional, IsString, MaxLength } from 'class-validator';

export class DictionaryQueryDto {
  @Transform(({ value }: { value: unknown }) => (typeof value === 'string' ? value.trim() : value))
  @IsString()
  @IsNotEmpty()
  @MaxLength(100)
  word!: string;

  /** A language tag, code or English name, as book metadata states it. English when left out. */
  @IsOptional()
  @IsString()
  @MaxLength(50)
  lang?: string;

  /** Asks only this one. Without it, Free Dictionary and then Wiktionary. */
  @IsOptional()
  @IsIn(DICTIONARY_SOURCES)
  source?: DictionarySource;
}
