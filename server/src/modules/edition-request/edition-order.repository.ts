import { Inject, Injectable, Logger, OnModuleInit } from '@nestjs/common';
import { and, asc, count, desc, eq, inArray, isNull, lte, ne, or, sql, type SQL } from 'drizzle-orm';
import { NodePgDatabase } from 'drizzle-orm/node-postgres';
import type { BookRequestStatus } from '@bookorbit/types';

import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import { DB } from '../../db';
import * as schema from '../../db/schema';
import { bookRequests, bookRequestSubscribers } from '../../db/schema';
import {
  CREATE_EDITION_ORDER_TABLES,
  editionOrderReleases,
  editionOrders,
  OPEN_PHASES,
  type EditionOrderReleaseRow,
  type EditionOrderRow,
  type OrderPhase,
  type ReleaseState,
} from './edition-order.tables';

/** Keeps two servers that start together from creating the same table at the same moment. */
const CREATE_TABLES_LOCK = 248_002;
const MAX_LISTED_ORDERS = 100;

export type NewOffer = Omit<typeof editionOrderReleases.$inferInsert, 'id' | 'requestId' | 'state' | 'createdAt'>;
type OrderPatch = Partial<Omit<typeof editionOrders.$inferInsert, 'requestId' | 'userId' | 'createdAt'>>;

/** An order beside the request it belongs to, for a sweep that compares the two. */
export interface OrderBesideRequest {
  order: EditionOrderRow;
  status: BookRequestStatus;
}

/** What became of the release an order was about. */
export interface SettledRelease {
  from: readonly OrderPhase[];
  /** Null when somebody fetched a release of their own choice. */
  releaseId: number | null;
  state: ReleaseState;
  reason: string | null;
  /** Refused unless this is still the current offer. */
  offerId?: number;
  /** `indexerId:guid` of everything that was fetched for this request before, by whomever. */
  triedKeys?: readonly string[];
  /** The torrents that were, whichever source lists them. */
  triedHashes?: readonly string[];
}

function isEdition(key: string): SQL {
  return sql`${editionOrders.edition}->>'key' = ${key}`;
}

function isRelease(requestId: number, indexerId: number, guid: string): SQL | undefined {
  return and(eq(editionOrderReleases.requestId, requestId), eq(editionOrderReleases.indexerId, indexerId), eq(editionOrderReleases.guid, guid));
}

@Injectable()
export class EditionOrderRepository implements OnModuleInit {
  private readonly logger = new Logger(EditionOrderRepository.name);
  private tables: Promise<void> | null = null;

  constructor(@Inject(DB) private readonly db: NodePgDatabase<typeof schema>) {}

  /** A server that can't make the tables still starts, and requests then behave as they do without orders. */
  async onModuleInit(): Promise<void> {
    await this.ready().catch((error: unknown) => {
      this.logger.error(
        `[edition_order.tables] [fail] errorClass=${error instanceof Error ? error.name : 'Error'} error="${sanitizeLogValue(error instanceof Error ? error.message : String(error))}" - order tables not ready`,
      );
    });
  }

  async isReady(): Promise<boolean> {
    return this.ready().then(
      () => true,
      () => false,
    );
  }

  /** Everything below waits for this. A failed attempt is forgotten, so the next use tries again. */
  private ready(): Promise<void> {
    this.tables ??= this.db
      .transaction(async (tx) => {
        await tx.execute(sql`select pg_advisory_xact_lock(${CREATE_TABLES_LOCK})`);
        for (const statement of CREATE_EDITION_ORDER_TABLES) await tx.execute(statement);
      })
      .catch((error: unknown) => {
        this.tables = null;
        throw error;
      });
    return this.tables;
  }

  /** False when the request already has an order, which then stays as it is. */
  async create(order: typeof editionOrders.$inferInsert): Promise<boolean> {
    await this.ready();
    const rows = await this.db.insert(editionOrders).values(order).onConflictDoNothing().returning({ requestId: editionOrders.requestId });
    return rows.length > 0;
  }

  async find(requestId: number): Promise<EditionOrderRow | undefined> {
    await this.ready();
    const [row] = await this.db.select().from(editionOrders).where(eq(editionOrders.requestId, requestId)).limit(1);
    return row;
  }

  /**
   * The only way an order moves on: refused unless it is still in one of the phases the caller
   * decided against. Two
   * phones answering at once, or an answer and a sweep, can then never both go ahead. `editionKey`
   * does the same for a search whose order was changed to another edition while it ran.
   */
  async advance(requestId: number, from: readonly OrderPhase[], patch: OrderPatch, editionKey?: string): Promise<EditionOrderRow | undefined> {
    await this.ready();
    const [row] = await this.db
      .update(editionOrders)
      .set(patch)
      .where(
        and(
          eq(editionOrders.requestId, requestId),
          inArray(editionOrders.phase, [...from]),
          editionKey === undefined ? undefined : isEdition(editionKey),
        ),
      )
      .returning();
    return row;
  }

  async remove(requestId: number, userId: number): Promise<boolean> {
    await this.ready();
    const rows = await this.db
      .delete(editionOrders)
      .where(and(eq(editionOrders.requestId, requestId), eq(editionOrders.userId, userId)))
      .returning({ requestId: editionOrders.requestId });
    return rows.length > 0;
  }

  /** The user's own orders and those on requests they made or joined, newest first. */
  async listFor(userId: number, phases?: readonly OrderPhase[]): Promise<EditionOrderRow[]> {
    await this.ready();
    const joined = this.db
      .select({ id: bookRequestSubscribers.requestId })
      .from(bookRequestSubscribers)
      .where(eq(bookRequestSubscribers.userId, userId));
    const requested = this.db.select({ id: bookRequests.id }).from(bookRequests).where(eq(bookRequests.userId, userId));
    return this.db
      .select()
      .from(editionOrders)
      .where(
        and(
          or(eq(editionOrders.userId, userId), inArray(editionOrders.requestId, joined), inArray(editionOrders.requestId, requested)),
          phases ? inArray(editionOrders.phase, [...phases]) : undefined,
        ),
      )
      .orderBy(desc(editionOrders.createdAt), desc(editionOrders.requestId))
      .limit(MAX_LISTED_ORDERS);
  }

  async listOffered(userId: number): Promise<EditionOrderRow[]> {
    await this.ready();
    return this.db
      .select()
      .from(editionOrders)
      .where(and(eq(editionOrders.userId, userId), eq(editionOrders.phase, 'offered')))
      .orderBy(desc(editionOrders.createdAt))
      .limit(MAX_LISTED_ORDERS);
  }

  async openRequestIds(): Promise<number[]> {
    await this.ready();
    const rows = await this.db
      .select({ requestId: editionOrders.requestId })
      .from(editionOrders)
      .where(inArray(editionOrders.phase, [...OPEN_PHASES]));
    return rows.map((row) => row.requestId);
  }

  /** What is due for a search or another try to fetch, longest waiting first. */
  async findDue(phases: readonly OrderPhase[], now: Date, limit: number): Promise<EditionOrderRow[]> {
    await this.ready();
    return this.db
      .select()
      .from(editionOrders)
      .where(and(inArray(editionOrders.phase, [...phases]), lte(editionOrders.nextActionAt, now)))
      .orderBy(asc(editionOrders.nextActionAt))
      .limit(limit);
  }

  /** Offers nobody answered since `offeredBefore`, and nobody was reminded of. */
  async findUnanswered(offeredBefore: Date, limit: number): Promise<EditionOrderRow[]> {
    await this.ready();
    return this.db
      .select()
      .from(editionOrders)
      .where(and(eq(editionOrders.phase, 'offered'), isNull(editionOrders.remindedAt), lte(editionOrders.offeredAt, offeredBefore)))
      .orderBy(asc(editionOrders.offeredAt))
      .limit(limit);
  }

  /**
   * Orders whose request has moved without them: decided by an administrator, cancelled on the
   * website, filed, failed, or fetched by hand. One bounded read, asked after every change.
   */
  async findOutOfStep(limit: number): Promise<OrderBesideRequest[]> {
    await this.ready();
    const status = bookRequests.status;
    const phase = editionOrders.phase;
    const rows = await this.db
      .select({ order: editionOrders, status })
      .from(editionOrders)
      .innerJoin(bookRequests, eq(bookRequests.id, editionOrders.requestId))
      .where(
        and(
          inArray(phase, [...OPEN_PHASES]),
          sql`case
            when ${status} in ('cancelled', 'rejected', 'available') then true
            when ${status} = 'pending' then false
            when ${status} = 'needs_review' then ${phase} <> 'review'
            when ${status} = 'failed' then true
            when ${status} in ('grabbed', 'downloading', 'importing') then ${phase} <> 'running'
            else ${phase} in ('idle', 'running', 'review')
          end`,
        ),
      )
      .orderBy(asc(editionOrders.updatedAt))
      .limit(limit);
    return rows.map((row) => ({ order: row.order, status: row.status as BookRequestStatus }));
  }

  /**
   * After a restart nothing is being searched or handed over any more, whatever the rows say. Both
   * hold a lease for the time they take, so without this they would only go on once it has run out.
   */
  async resumeInterrupted(now: Date): Promise<void> {
    await this.ready();
    await this.db.update(editionOrders).set({ nextActionAt: now }).where(eq(editionOrders.phase, 'search'));
    await this.db
      .update(editionOrders)
      .set({ nextActionAt: sql`least(${editionOrders.nextActionAt}, ${now}::timestamptz)` })
      .where(and(eq(editionOrders.phase, 'fetching'), eq(editionOrders.fetchTries, 0)));
  }

  async findRelease(requestId: number, id: number): Promise<EditionOrderReleaseRow | undefined> {
    await this.ready();
    const [row] = await this.db
      .select()
      .from(editionOrderReleases)
      .where(and(eq(editionOrderReleases.id, id), eq(editionOrderReleases.requestId, requestId)))
      .limit(1);
    return row;
  }

  async findReleases(ids: number[]): Promise<Map<number, EditionOrderReleaseRow>> {
    if (ids.length === 0) return new Map();
    await this.ready();
    const rows = await this.db.select().from(editionOrderReleases).where(inArray(editionOrderReleases.id, ids));
    return new Map(rows.map((row) => [row.id, row]));
  }

  /** The release that was fetched for this order after a yes. */
  async findAccepted(requestId: number): Promise<EditionOrderReleaseRow | undefined> {
    await this.ready();
    const [row] = await this.db
      .select()
      .from(editionOrderReleases)
      .where(and(eq(editionOrderReleases.requestId, requestId), eq(editionOrderReleases.state, 'accepted')))
      .orderBy(desc(editionOrderReleases.id))
      .limit(1);
    return row;
  }

  /** The release a download was fetched from, whatever has become of it since. */
  async findFetched(requestId: number, indexerId: number | null, guid: string | null): Promise<EditionOrderReleaseRow | undefined> {
    if (indexerId === null || guid === null) return undefined;
    await this.ready();
    const [row] = await this.db
      .select()
      .from(editionOrderReleases)
      .where(isRelease(requestId, indexerId, guid))
      .orderBy(desc(editionOrderReleases.id))
      .limit(1);
    return row;
  }

  /** Makes it the release that is being fetched again, and the only one. */
  async acceptAgain(requestId: number, indexerId: number | null, guid: string | null): Promise<void> {
    if (indexerId === null || guid === null) return;
    await this.ready();
    await this.db.transaction(async (tx) => {
      await tx
        .update(editionOrderReleases)
        .set({ state: 'candidate' })
        .where(and(eq(editionOrderReleases.requestId, requestId), eq(editionOrderReleases.state, 'accepted')));
      await tx
        .update(editionOrderReleases)
        .set({ state: 'accepted', reason: null })
        .where(isRelease(requestId, indexerId, guid));
    });
  }

  /** Refused by the person, or gone wrong. Neither is offered a second time. */
  async findSpent(requestId: number): Promise<Array<Pick<EditionOrderReleaseRow, 'indexerId' | 'guid' | 'infoHash'>>> {
    await this.ready();
    return this.db
      .select({ indexerId: editionOrderReleases.indexerId, guid: editionOrderReleases.guid, infoHash: editionOrderReleases.infoHash })
      .from(editionOrderReleases)
      .where(and(eq(editionOrderReleases.requestId, requestId), inArray(editionOrderReleases.state, ['refused', 'failed'])));
  }

  /** How many further candidates each order holds behind the offer it shows. */
  async countCandidates(requestIds: number[]): Promise<Map<number, number>> {
    if (requestIds.length === 0) return new Map();
    await this.ready();
    const rows = await this.db
      .select({ requestId: editionOrderReleases.requestId, total: count() })
      .from(editionOrderReleases)
      .innerJoin(editionOrders, eq(editionOrders.requestId, editionOrderReleases.requestId))
      .where(
        and(
          inArray(editionOrderReleases.requestId, requestIds),
          eq(editionOrderReleases.state, 'candidate'),
          sql`${editionOrderReleases.id} is distinct from ${editionOrders.offerId}`,
        ),
      )
      .groupBy(editionOrderReleases.requestId);
    return new Map(rows.map((row) => [row.requestId, row.total]));
  }

  /**
   * Replaces what an earlier search left with what this one found and offers the first of it, all or
   * nothing: undefined when the order moved on while the search ran.
   */
  async offerFound(requestId: number, editionKey: string, found: NewOffer[], patch: OrderPatch): Promise<EditionOrderRow | undefined> {
    await this.ready();
    return this.db.transaction(async (tx) => {
      const [order] = await tx
        .select({ requestId: editionOrders.requestId })
        .from(editionOrders)
        .where(and(eq(editionOrders.requestId, requestId), eq(editionOrders.phase, 'search'), isEdition(editionKey)))
        .for('update');
      if (!order || found.length === 0) return undefined;
      await tx.delete(editionOrderReleases).where(and(eq(editionOrderReleases.requestId, requestId), eq(editionOrderReleases.state, 'candidate')));
      const rows = await tx
        .insert(editionOrderReleases)
        .values(found.map((offer) => ({ ...offer, requestId, state: 'candidate' as const })))
        .returning({ id: editionOrderReleases.id });
      return this.showOffer(tx, requestId, Math.min(...rows.map((row) => row.id)), patch);
    });
  }

  /**
   * Settles the release an order is about and shows the next candidate in the same step, so a second
   * answer to the old offer finds it gone. Undefined when the order had moved on.
   */
  async settleAndOfferNext(
    requestId: number,
    settle: SettledRelease,
    ifOffered: OrderPatch,
    ifNone: OrderPatch,
  ): Promise<EditionOrderRow | undefined> {
    await this.ready();
    return this.db.transaction(async (tx) => {
      const [order] = await tx
        .select()
        .from(editionOrders)
        .where(
          and(
            eq(editionOrders.requestId, requestId),
            inArray(editionOrders.phase, [...settle.from]),
            settle.offerId === undefined ? undefined : eq(editionOrders.offerId, settle.offerId),
          ),
        )
        .for('update');
      if (!order) return undefined;

      if (settle.triedKeys?.length) {
        const key = sql`${editionOrderReleases.indexerId} || ':' || ${editionOrderReleases.guid}`;
        await tx
          .update(editionOrderReleases)
          .set({ state: 'failed' })
          .where(
            and(eq(editionOrderReleases.requestId, requestId), eq(editionOrderReleases.state, 'candidate'), inArray(key, [...settle.triedKeys])),
          );
      }
      if (settle.triedHashes?.length) {
        await tx
          .update(editionOrderReleases)
          .set({ state: 'failed' })
          .where(
            and(
              eq(editionOrderReleases.requestId, requestId),
              eq(editionOrderReleases.state, 'candidate'),
              inArray(editionOrderReleases.infoHash, [...settle.triedHashes]),
            ),
          );
      }
      if (settle.releaseId !== null) {
        await tx
          .update(editionOrderReleases)
          .set({ state: settle.state, reason: settle.reason })
          .where(and(eq(editionOrderReleases.id, settle.releaseId), eq(editionOrderReleases.requestId, requestId)));
      }
      const [settled] =
        settle.releaseId === null ? [] : await tx.select().from(editionOrderReleases).where(eq(editionOrderReleases.id, settle.releaseId));
      const [next] = await tx
        .select({ id: editionOrderReleases.id })
        .from(editionOrderReleases)
        .where(
          and(
            eq(editionOrderReleases.requestId, requestId),
            eq(editionOrderReleases.state, 'candidate'),
            // The same torrent on another site is the one that was just settled.
            settled?.infoHash ? sql`${editionOrderReleases.infoHash} is distinct from ${settled.infoHash}` : undefined,
          ),
        )
        .orderBy(asc(editionOrderReleases.id))
        .limit(1);
      if (next) return this.showOffer(tx, requestId, next.id, ifOffered);

      const [row] = await tx
        .update(editionOrders)
        .set({ offerId: null, offeredAt: null, remindedAt: null, ...ifNone })
        .where(eq(editionOrders.requestId, requestId))
        .returning();
      return row;
    });
  }

  private async showOffer(
    tx: Pick<NodePgDatabase<typeof schema>, 'update'>,
    requestId: number,
    offerId: number,
    patch: OrderPatch,
  ): Promise<EditionOrderRow | undefined> {
    const [row] = await tx
      .update(editionOrders)
      .set({ phase: 'offered', offerId, offeredAt: new Date(), remindedAt: null, nextActionAt: null, fetchTries: 0, ...patch })
      .where(eq(editionOrders.requestId, requestId))
      .returning();
    return row;
  }

  /** The current offer becomes the release that is fetched, for one answer only. */
  async accept(requestId: number, offerId: number, patch: OrderPatch): Promise<EditionOrderRow | undefined> {
    await this.ready();
    return this.db.transaction(async (tx) => {
      const [row] = await tx
        .update(editionOrders)
        .set({ phase: 'fetching', ...patch })
        .where(and(eq(editionOrders.requestId, requestId), eq(editionOrders.phase, 'offered'), eq(editionOrders.offerId, offerId)))
        .returning();
      if (!row) return undefined;
      await tx.update(editionOrderReleases).set({ state: 'accepted' }).where(eq(editionOrderReleases.id, offerId));
      return row;
    });
  }

  /** For another edition of the same work: what was found and refused was judged against the old one. */
  async forgetReleases(requestId: number): Promise<void> {
    await this.ready();
    await this.db.delete(editionOrderReleases).where(and(eq(editionOrderReleases.requestId, requestId), ne(editionOrderReleases.state, 'failed')));
  }
}
