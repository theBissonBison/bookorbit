import { IsUrl, MaxLength } from 'class-validator';

export class EditionCoverDto {
  /** The `coverUrl` of an edition. */
  @IsUrl({ protocols: ['https'], require_protocol: true, require_tld: true, disallow_auth: true })
  @MaxLength(2048)
  url!: string;
}
