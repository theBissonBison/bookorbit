import { BadRequestException } from '@nestjs/common';

import type { AppDataRepository, AppDataRow } from './app-data.repository';
import { APP_DATA_MAX_ENTRIES, APP_DATA_MAX_VALUE_LENGTH, AppDataService } from './app-data.service';

const NOW = 1_800_000_000_000;

function row(id: number, updatedAt: number): AppDataRow {
  return { id, key: `pref:${id}`, value: id, at: updatedAt, updatedAt: new Date(updatedAt) };
}

describe('AppDataService', () => {
  const repository = { findAfter: vi.fn(), count: vi.fn(), save: vi.fn() };
  const service = new AppDataService(repository as unknown as AppDataRepository);

  beforeEach(() => {
    vi.useFakeTimers({ now: NOW });
    vi.resetAllMocks();
    repository.count.mockResolvedValue(0);
  });
  afterEach(() => vi.useRealTimers());

  it('starts at the beginning and keeps the cursor when there is nothing', async () => {
    repository.findAfter.mockResolvedValue([]);
    expect(await service.read(7)).toEqual({ entries: [], cursor: '0-0', hasMore: false, total: 0 });
    expect(repository.findAfter).toHaveBeenCalledWith(7, { time: new Date(0), id: 0 }, 501);
    expect((await service.read(7, '123-4')).cursor).toBe('123-4');
  });

  it('goes on after the last entry of a full page', async () => {
    repository.findAfter.mockResolvedValue(Array.from({ length: 501 }, (_, i) => row(i + 1, NOW)));
    const page = await service.read(7);
    expect(page.entries).toHaveLength(500);
    expect(page).toMatchObject({ hasMore: true, cursor: `${NOW}-500` });
  });

  it('looks at the last seconds again, because a write may still be under way', async () => {
    repository.findAfter.mockResolvedValue([row(3, NOW - 1000)]);
    expect((await service.read(7)).cursor).toBe(`${NOW - 5000}-0`);
    repository.findAfter.mockResolvedValue([row(3, NOW - 60_000)]);
    expect((await service.read(7)).cursor).toBe(`${NOW - 60_000}-3`);
  });

  it('keeps the newest of repeated keys and holds back a clock that runs ahead', async () => {
    await service.save(7, [
      { key: 'a', value: 'new', at: 20 },
      { key: 'a', value: 'old', at: 10 },
      { key: 'b', value: null, at: NOW * 2 },
    ]);
    expect(repository.save).toHaveBeenCalledWith(7, [
      { key: 'a', value: 'new', at: 20 },
      { key: 'b', value: null, at: NOW + 60_000 },
    ]);
  });

  it('refuses what is too much', async () => {
    const large = { key: 'a', value: 'x'.repeat(APP_DATA_MAX_VALUE_LENGTH), at: 1 };
    await expect(service.save(7, [large])).rejects.toThrow(BadRequestException);
    repository.count.mockResolvedValue(APP_DATA_MAX_ENTRIES);
    await expect(service.save(7, [{ key: 'a', value: 1, at: 1 }])).rejects.toThrow(BadRequestException);
    expect(repository.save).not.toHaveBeenCalled();
  });
});
