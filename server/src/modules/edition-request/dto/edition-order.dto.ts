import { Transform, Type } from 'class-transformer';
import { IsBoolean, IsInt, IsObject, IsOptional, IsString, Matches, Max, Min } from 'class-validator';

const MAX_ID = 2_147_483_647;

export class CreateEditionOrderDto {
  /**
   * The edition as the search returned it. Deliberately not described field by field: the global
   * pipe refuses a body with a field it does not know, and an app of another version may send some.
   * `parseEdition` reads it.
   */
  @IsObject()
  edition!: Record<string, unknown>;

  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(MAX_ID)
  libraryId?: number;

  /** Take this edition instead of the one that is on order for the same book. */
  @IsOptional()
  @IsBoolean()
  replace?: boolean;
}

export class ListEditionOrdersDto {
  /** Only orders that are still going on, or only those that have ended. Both when left out. */
  @IsOptional()
  @Transform(({ value }) => (value === true || value === 'true' ? true : value === false || value === 'false' ? false : value))
  @IsBoolean()
  open?: boolean;
}

export class AnswerOfferDto {
  @IsString()
  @Matches(/^\d{1,10}$/, { message: 'offerId is not the id of an offer' })
  offerId!: string;
}
