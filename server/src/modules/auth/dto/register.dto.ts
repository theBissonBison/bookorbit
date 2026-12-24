import { IsEmail, IsString, Matches, MaxLength, MinLength } from 'class-validator';
import { PASSWORD_MIN_LENGTH } from '@bookorbit/types';

import {
  DISPLAY_SAFE_TEXT_MESSAGE,
  DISPLAY_SAFE_TEXT_PATTERN,
  TRIMMED_TEXT_MESSAGE,
  TRIMMED_TEXT_PATTERN,
} from '../../../common/constants/display-safe-text.constants';

export class RegisterDto {
  @IsString()
  @MinLength(3)
  @MaxLength(100)
  @Matches(DISPLAY_SAFE_TEXT_PATTERN, { message: `username ${DISPLAY_SAFE_TEXT_MESSAGE}` })
  @Matches(TRIMMED_TEXT_PATTERN, { message: `username ${TRIMMED_TEXT_MESSAGE}` })
  username: string;

  @IsString()
  @MinLength(1)
  @MaxLength(255)
  @Matches(DISPLAY_SAFE_TEXT_PATTERN, { message: `name ${DISPLAY_SAFE_TEXT_MESSAGE}` })
  @Matches(TRIMMED_TEXT_PATTERN, { message: `name ${TRIMMED_TEXT_MESSAGE}` })
  name: string;

  @IsEmail()
  email: string;

  @IsString()
  @MinLength(PASSWORD_MIN_LENGTH)
  @MaxLength(1024)
  password: string;
}
