import { Inject, Injectable } from '@nestjs/common';
import { and, asc, count, eq, gt, like, or, sql } from 'drizzle-orm';
import { NodePgDatabase } from 'drizzle-orm/node-postgres';

import { DB } from '../../db';
import * as schema from '../../db/schema';

type Db = NodePgDatabase<typeof schema>;

/** Entries share the table of the web preferences, whose categories never contain a colon. */
const PREFIX = 'app:';

export interface AppDataRow {
  id: number;
  key: string;
  value: unknown;
  at: number;
  updatedAt: Date;
}

@Injectable()
export class AppDataRepository {
  constructor(@Inject(DB) private readonly db: Db) {}

  async findAfter(userId: number, after: { time: Date; id: number }, limit: number): Promise<AppDataRow[]> {
    const { userPreferences } = schema;
    const rows = await this.db
      .select()
      .from(userPreferences)
      .where(
        and(
          this.ofUser(userId),
          or(gt(userPreferences.updatedAt, after.time), and(eq(userPreferences.updatedAt, after.time), gt(userPreferences.id, after.id))),
        ),
      )
      .orderBy(asc(userPreferences.updatedAt), asc(userPreferences.id))
      .limit(limit);
    return rows.map((row) => {
      const data = row.data as { value: unknown; at: number };
      return { id: row.id, key: row.category.slice(PREFIX.length), value: data.value, at: data.at, updatedAt: row.updatedAt };
    });
  }

  async count(userId: number): Promise<number> {
    const [row] = await this.db.select({ total: count() }).from(schema.userPreferences).where(this.ofUser(userId));
    return row?.total ?? 0;
  }

  /** Writes each entry unless a newer one is stored already. Keys must not repeat within one call. */
  async save(userId: number, entries: { key: string; value: unknown; at: number }[]): Promise<void> {
    const { userPreferences } = schema;
    const updatedAt = new Date();
    await this.db
      .insert(userPreferences)
      .values(entries.map(({ key, value, at }) => ({ userId, category: PREFIX + key, data: { value, at }, updatedAt })))
      .onConflictDoUpdate({
        target: [userPreferences.userId, userPreferences.category],
        set: { data: sql`excluded.data`, updatedAt: sql`excluded.updated_at` },
        setWhere: sql`(${userPreferences.data}->>'at')::bigint < (excluded.data->>'at')::bigint`,
      });
  }

  private ofUser(userId: number) {
    return and(eq(schema.userPreferences.userId, userId), like(schema.userPreferences.category, `${PREFIX}%`));
  }
}
