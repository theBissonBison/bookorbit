import { BadRequestException, Injectable } from '@nestjs/common';
import type { AppDataPage } from '@bookorbit/types';

import { AppDataRepository } from './app-data.repository';
import type { AppDataEntryDto } from './dto/app-data.dto';

const PAGE_SIZE = 500;
export const APP_DATA_MAX_ENTRIES = 50_000;
export const APP_DATA_MAX_VALUE_LENGTH = 256 * 1024;
/** Writes that were under way during a read may carry an earlier time than what the read saw. */
const OVERLAP_MS = 5_000;
/** A device whose clock runs ahead must not win over every later change. */
const CLOCK_TOLERANCE_MS = 60_000;

@Injectable()
export class AppDataService {
  constructor(private readonly repository: AppDataRepository) {}

  async read(userId: number, since?: string): Promise<AppDataPage> {
    const [time, id] = (since ?? '0-0').split('-').map(Number) as [number, number];
    const rows = await this.repository.findAfter(userId, { time: new Date(Math.min(time, Date.now())), id }, PAGE_SIZE + 1);
    const page = rows.slice(0, PAGE_SIZE);
    const hasMore = rows.length > PAGE_SIZE;
    const last = page.at(-1);
    const settled = Date.now() - OVERLAP_MS;
    let cursor = since ?? '0-0';
    if (last) cursor = hasMore || last.updatedAt.getTime() < settled ? `${last.updatedAt.getTime()}-${last.id}` : `${Math.max(settled, 0)}-0`;
    return {
      entries: page.map(({ key, value, at }) => ({ key, value, at })),
      cursor,
      hasMore,
      total: await this.repository.count(userId),
    };
  }

  async save(userId: number, entries: AppDataEntryDto[]): Promise<void> {
    const latest = Date.now() + CLOCK_TOLERANCE_MS;
    const byKey = new Map<string, { key: string; value: unknown; at: number }>();
    for (const { key, value, at } of entries) {
      if (JSON.stringify(value).length > APP_DATA_MAX_VALUE_LENGTH) throw new BadRequestException(`The value of ${key} is too large`);
      const known = byKey.get(key);
      if (!known || known.at < at) byKey.set(key, { key, value, at: Math.min(at, latest) });
    }
    if ((await this.repository.count(userId)) + byKey.size > APP_DATA_MAX_ENTRIES) throw new BadRequestException('Too many entries are stored');
    await this.repository.save(userId, [...byKey.values()]);
  }
}
