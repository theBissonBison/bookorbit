import { Inject, Injectable, Logger, OnModuleInit } from '@nestjs/common';
import { and, desc, eq, exists, gt, inArray, isNotNull, isNull, not, notInArray, or, sql, type SQL } from 'drizzle-orm';
import { NodePgDatabase } from 'drizzle-orm/node-postgres';

import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import { DB } from '../../db';
import * as schema from '../../db/schema';
import { CREATE_PUSH_TABLES, pushDevices, pushKeys } from './push.tables';

export const MAX_DEVICES_PER_USER = 20;

export type PushDeviceRow = typeof pushDevices.$inferSelect;
export type NewPushDevice = Pick<typeof pushDevices.$inferInsert, 'userId' | 'endpoint' | 'p256dh' | 'auth' | 'label' | 'apiKeyId' | 'sessionId'>;
export type VapidKeyRow = Pick<typeof pushKeys.$inferSelect, 'publicKey' | 'privateKey'>;

@Injectable()
export class PushRepository implements OnModuleInit {
  private readonly logger = new Logger(PushRepository.name);
  private tables: Promise<void> | null = null;

  constructor(@Inject(DB) private readonly db: NodePgDatabase<typeof schema>) {}

  /** A server that can't make the tables still starts; the next use tries again and reports the reason. */
  async onModuleInit(): Promise<void> {
    await this.ready().catch((err: unknown) => {
      const errorClass = err instanceof Error ? err.name : 'Error';
      const error = err instanceof Error ? err.message : String(err);
      this.logger.error(`[push.tables] [fail] errorClass=${errorClass} error="${sanitizeLogValue(error)}" - push tables not ready`);
    });
  }

  /** Registers a device, or moves a known one to this user, and lets the user's oldest ones go beyond the limit. */
  async save(device: NewPushDevice): Promise<number> {
    await this.ready();
    return this.db.transaction(async (tx) => {
      const [saved] = await tx
        .insert(pushDevices)
        .values(device)
        .onConflictDoUpdate({ target: pushDevices.endpoint, set: { ...device, failures: 0, updatedAt: sql`now()` } })
        .returning({ id: pushDevices.id });
      const newest = tx
        .select({ id: pushDevices.id })
        .from(pushDevices)
        .where(eq(pushDevices.userId, device.userId))
        .orderBy(desc(eq(pushDevices.id, saved.id)), desc(pushDevices.updatedAt), desc(pushDevices.id))
        .limit(MAX_DEVICES_PER_USER);
      await tx.delete(pushDevices).where(and(eq(pushDevices.userId, device.userId), notInArray(pushDevices.id, newest)));
      return saved.id;
    });
  }

  async remove(userId: number, endpoint: string): Promise<boolean> {
    await this.ready();
    const rows = await this.db
      .delete(pushDevices)
      .where(and(eq(pushDevices.userId, userId), eq(pushDevices.endpoint, endpoint)))
      .returning({ id: pushDevices.id });
    return rows.length > 0;
  }

  /**
   * The devices this user is still signed in on. Signing out and revoking a key happen in modules
   * that know nothing of push, so the check is made here: devices whose sign-in has ended go first.
   */
  async listReachable(userId: number): Promise<PushDeviceRow[]> {
    await this.ready();
    await this.db.delete(pushDevices).where(and(eq(pushDevices.userId, userId), this.signedOut()));
    const active = this.db
      .select({ id: schema.users.id })
      .from(schema.users)
      .where(and(eq(schema.users.id, userId), eq(schema.users.active, true)));
    return this.db
      .select()
      .from(pushDevices)
      .where(and(eq(pushDevices.userId, userId), exists(active)))
      .orderBy(desc(pushDevices.updatedAt), desc(pushDevices.id));
  }

  async removeById(id: number): Promise<void> {
    await this.db.delete(pushDevices).where(eq(pushDevices.id, id));
  }

  async countFailure(ids: number[]): Promise<void> {
    if (ids.length === 0) return;
    await this.db
      .update(pushDevices)
      .set({ failures: sql`${pushDevices.failures} + 1` })
      .where(inArray(pushDevices.id, ids));
  }

  async clearFailures(ids: number[]): Promise<void> {
    if (ids.length === 0) return;
    await this.db
      .update(pushDevices)
      .set({ failures: 0 })
      .where(and(inArray(pushDevices.id, ids), gt(pushDevices.failures, 0)));
  }

  /** The stored key pair, or `made` when there is none yet. Two servers that start together agree on the first one. */
  async keepKeys(make: () => VapidKeyRow): Promise<VapidKeyRow> {
    await this.ready();
    const stored = await this.findKeys();
    if (stored) return stored;
    await this.db
      .insert(pushKeys)
      .values({ id: 1, ...make() })
      .onConflictDoNothing();
    const kept = await this.findKeys();
    if (!kept) throw new Error('The push keys could not be stored');
    return kept;
  }

  private async findKeys(): Promise<VapidKeyRow | undefined> {
    const [row] = await this.db.select({ publicKey: pushKeys.publicKey, privateKey: pushKeys.privateKey }).from(pushKeys).limit(1);
    return row;
  }

  private signedOut(): SQL {
    const keys = schema.apiKeys;
    const sessions = schema.authSessions;
    const liveKey = this.db
      .select({ id: keys.id })
      .from(keys)
      .where(
        and(
          eq(keys.id, pushDevices.apiKeyId),
          eq(keys.userId, pushDevices.userId),
          isNull(keys.revokedAt),
          or(isNull(keys.expiresAt), gt(keys.expiresAt, sql`now()`)),
        ),
      );
    const liveSession = this.db
      .select({ id: sessions.id })
      .from(sessions)
      .innerJoin(schema.users, and(eq(schema.users.id, sessions.userId), eq(schema.users.tokenVersion, sessions.tokenVersion)))
      .where(
        and(
          eq(sessions.id, pushDevices.sessionId),
          eq(sessions.userId, pushDevices.userId),
          isNull(sessions.revokedAt),
          gt(sessions.expiresAt, sql`now()`),
        ),
      );
    return or(and(isNotNull(pushDevices.apiKeyId), not(exists(liveKey))), and(isNotNull(pushDevices.sessionId), not(exists(liveSession))))!;
  }

  private ready(): Promise<void> {
    this.tables ??= this.createTables().catch((err: unknown) => {
      this.tables = null;
      throw err;
    });
    return this.tables;
  }

  private createTables(): Promise<void> {
    return this.db.transaction(async (tx) => {
      // `if not exists` alone still fails when two servers create the same table at the same moment.
      await tx.execute(sql`select pg_advisory_xact_lock(hashtext('push_tables')::bigint)`);
      for (const statement of CREATE_PUSH_TABLES) await tx.execute(statement);
    });
  }
}
