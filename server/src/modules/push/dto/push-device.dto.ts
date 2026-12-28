import { Transform } from 'class-transformer';
import { IsNotEmpty, IsString, Matches, MaxLength } from 'class-validator';

const trimmed = ({ value }: { value: unknown }) => (typeof value === 'string' ? value.trim() : value);

export class PushEndpointDto {
  /** Printable ASCII, as every push service hands it out; the length also keeps it within what the database can index. */
  @Transform(trimmed)
  @IsString()
  @IsNotEmpty()
  @MaxLength(2000)
  @Matches(/^https?:\/\/[\x21-\x7e]+$/i, { message: 'endpoint must be an http or https address' })
  endpoint!: string;
}

export class RegisterPushDeviceDto extends PushEndpointDto {
  @IsString()
  @MaxLength(100)
  @Matches(/^[A-Za-z0-9_+/-]+=*$/)
  p256dh!: string;

  @IsString()
  @MaxLength(50)
  @Matches(/^[A-Za-z0-9_+/-]+=*$/)
  auth!: string;

  /** What the owner calls the device, such as its model. */
  @Transform(trimmed)
  @IsString()
  @MaxLength(100)
  label!: string;
}
