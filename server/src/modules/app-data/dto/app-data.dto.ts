import { Type } from 'class-transformer';
import { ArrayMaxSize, ArrayNotEmpty, IsArray, IsDefined, IsInt, IsOptional, Matches, Min, ValidateIf, ValidateNested } from 'class-validator';

export const APP_DATA_MAX_BATCH = 200;
const KEY = /^[^\p{Cc}]{1,300}$/u;
const CURSOR = /^\d{1,16}-\d{1,12}$/;

export class AppDataEntryDto {
  @Matches(KEY)
  key!: string;

  /** Any JSON value. Null removes the entry on every device. */
  @ValidateIf((entry: AppDataEntryDto) => entry.value !== null)
  @IsDefined()
  value!: unknown;

  /** When it was changed on the device, in milliseconds since 1970. */
  @IsInt()
  @Min(1)
  at!: number;
}

export class SaveAppDataDto {
  @IsArray()
  @ArrayNotEmpty()
  @ArrayMaxSize(APP_DATA_MAX_BATCH)
  @ValidateNested({ each: true })
  @Type(() => AppDataEntryDto)
  entries!: AppDataEntryDto[];
}

export class ReadAppDataDto {
  @IsOptional()
  @Matches(CURSOR)
  since?: string;
}
