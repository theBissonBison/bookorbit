import { sql } from 'drizzle-orm';
import { index, integer, jsonb, pgTable, serial, text, timestamp, varchar } from 'drizzle-orm/pg-core';
import type { Edition } from '@bookorbit/types';

import { bookRequests } from '../../db/schema/book-requests';
import { users } from '../../db/schema/auth';
import type { FoundCandidate } from '../book-request/indexers/indexer-search.service';
import type { FoundRelease } from './lib/match-release';
import type { EditionCompareLine } from '@bookorbit/types';

/**
 * What an order does next. What the person sees is worked out from this together with the status of
 * the request behind it, which the download pipeline keeps.
 */
export type OrderPhase =
  /** Waits for an administrator to approve the request. */
  | 'idle'
  | 'search'
  /** Found nothing, or everything was refused. Searches again at `nextActionAt`. */
  | 'waiting'
  | 'offered'
  /** Accepted. Tries to hand the release over, again at `nextActionAt` after a hiccup. */
  | 'fetching'
  /** Downloading or importing, by whoever started it. */
  | 'running'
  /** The import waits for a person. */
  | 'review'
  | 'available'
  | 'failed'
  | 'cancelled';

export const OPEN_PHASES: readonly OrderPhase[] = ['idle', 'search', 'waiting', 'offered', 'fetching', 'running', 'review'];

export type ReleaseState = 'candidate' | 'accepted' | 'refused' | 'failed';

/**
 * These two tables are made by `EditionOrderRepository` when the module starts, and are left out of
 * `db/schema` and its migrations on purpose: the migrated database stays exactly that of the
 * official release this fork is built on, so the official image can be started on it again, and
 * migrate it further, at any time. It never looks at tables it does not know.
 */
export const editionOrders = pgTable(
  'edition_orders',
  {
    requestId: integer('request_id')
      .primaryKey()
      .references(() => bookRequests.id, { onDelete: 'cascade' }),
    /** Who is asked. Usually the requester, or whoever picked an edition for a request somebody else had made. */
    userId: integer('user_id')
      .notNull()
      .references(() => users.id, { onDelete: 'cascade' }),
    edition: jsonb('edition').$type<Edition>().notNull(),
    phase: varchar('phase', { length: 20 }).$type<OrderPhase>().notNull(),
    offerId: integer('offer_id'),
    offeredAt: timestamp('offered_at', { withTimezone: true }),
    remindedAt: timestamp('reminded_at', { withTimezone: true }),
    note: text('note'),
    searchedAt: timestamp('searched_at', { withTimezone: true }),
    /** When the next search or the next try to fetch is due. */
    nextActionAt: timestamp('next_action_at', { withTimezone: true }),
    /** Complete searches that found nothing plausible, which spaces them out. */
    emptySearches: integer('empty_searches').notNull().default(0),
    /** Searches in a row in which a source did not answer. */
    brokenSearches: integer('broken_searches').notNull().default(0),
    /** Tries to fetch the accepted release that failed for something that may pass. */
    fetchTries: integer('fetch_tries').notNull().default(0),
    /** When the person was told that nothing was found. Said once. */
    toldWaitingAt: timestamp('told_waiting_at', { withTimezone: true }),
    /** From when the patience of the search is counted. Looking again by hand starts it over. */
    wantedSince: timestamp('wanted_since', { withTimezone: true }).notNull().defaultNow(),
    createdAt: timestamp('created_at', { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp('updated_at', { withTimezone: true })
      .notNull()
      .defaultNow()
      .$onUpdateFn(() => new Date()),
  },
  (t) => [index('edition_orders_user_id_created_at_idx').on(t.userId, t.createdAt), index('edition_orders_phase_idx').on(t.phase, t.nextActionAt)],
);

export const editionOrderReleases = pgTable(
  'edition_order_releases',
  {
    id: serial('id').primaryKey(),
    requestId: integer('request_id')
      .notNull()
      .references(() => editionOrders.requestId, { onDelete: 'cascade' }),
    state: varchar('state', { length: 20 }).$type<ReleaseState>().notNull(),
    indexerId: integer('indexer_id').notNull(),
    indexerName: text('indexer_name').notNull(),
    guid: text('guid').notNull(),
    infoHash: varchar('info_hash', { length: 64 }),
    match: integer('match').notNull(),
    found: jsonb('found').$type<FoundRelease>().notNull(),
    compare: jsonb('compare').$type<EditionCompareLine[]>().notNull(),
    /** The release as the source gave it, with its links, so that a yes days later can still fetch it. Never sent to a client. */
    source: jsonb('source').$type<FoundCandidate>().notNull(),
    reason: text('reason'),
    createdAt: timestamp('created_at', { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index('edition_order_releases_request_id_idx').on(t.requestId, t.state)],
);

export type EditionOrderRow = typeof editionOrders.$inferSelect;
export type EditionOrderReleaseRow = typeof editionOrderReleases.$inferSelect;

export const CREATE_EDITION_ORDER_TABLES = [
  sql`create table if not exists edition_orders (
    request_id integer primary key references book_requests (id) on delete cascade,
    user_id integer not null references users (id) on delete cascade,
    edition jsonb not null,
    phase varchar(20) not null,
    offer_id integer,
    offered_at timestamptz,
    reminded_at timestamptz,
    note text,
    searched_at timestamptz,
    next_action_at timestamptz,
    empty_searches integer not null default 0,
    broken_searches integer not null default 0,
    fetch_tries integer not null default 0,
    told_waiting_at timestamptz,
    wanted_since timestamptz not null default now(),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
  )`,
  sql`create index if not exists edition_orders_user_id_created_at_idx on edition_orders (user_id, created_at)`,
  sql`create index if not exists edition_orders_phase_idx on edition_orders (phase, next_action_at)`,
  sql`create table if not exists edition_order_releases (
    id serial primary key,
    request_id integer not null references edition_orders (request_id) on delete cascade,
    state varchar(20) not null,
    indexer_id integer not null,
    indexer_name text not null,
    guid text not null,
    info_hash varchar(64),
    match integer not null,
    found jsonb not null,
    compare jsonb not null,
    source jsonb not null,
    reason text,
    created_at timestamptz not null default now()
  )`,
  sql`create index if not exists edition_order_releases_request_id_idx on edition_order_releases (request_id, state)`,
];
