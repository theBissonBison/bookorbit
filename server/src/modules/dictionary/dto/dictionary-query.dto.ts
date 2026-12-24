import { Transform } from 'class-transformer';
import { IsNotEmpty, IsOptional, IsString, MaxLength } from 'class-validator';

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
}
