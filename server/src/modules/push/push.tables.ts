import { sql } from 'drizzle-orm';
import { check, index, integer, pgTable, serial, text, timestamp } from 'drizzle-orm/pg-core';

import { users } from '../../db/schema/auth';

/**
 * These two tables are made by `PushRepository` when the module starts, and are left out of
 * `db/schema` and its migrations on purpose: the migrated database stays exactly that of the
 * official release this fork is built on, so the official image can be started on it again at any
 * time. It never looks at tables it does not know.
 */
export const pushDevices = pgTable(
  'push_devices',
  {
    id: serial('id').primaryKey(),
    userId: integer('user_id')
      .notNull()
      .references(() => users.id, { onDelete: 'cascade' }),
    endpoint: text('endpoint').notNull().unique(),
    p256dh: text('p256dh').notNull(),
    auth: text('auth').notNull(),
    label: text('label').notNull(),
    /** The sign-in the device registered with. Once that has ended, the device is no longer reached. */
    apiKeyId: integer('api_key_id'),
    sessionId: integer('session_id'),
    /** Failed messages since the last one that arrived. */
    failures: integer('failures').notNull().default(0),
    createdAt: timestamp('created_at', { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp('updated_at', { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index('push_devices_user_id_idx').on(t.userId)],
);

/** One row: devices subscribe to this key, so a new one would silence every phone until it registers again. */
export const pushKeys = pgTable(
  'push_keys',
  {
    id: integer('id').primaryKey().default(1),
    publicKey: text('public_key').notNull(),
    privateKey: text('private_key').notNull(),
    createdAt: timestamp('created_at', { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [check('push_keys_single_row_chk', sql`${t.id} = 1`)],
);

export const CREATE_PUSH_TABLES = [
  sql`create table if not exists push_devices (
    id serial primary key,
    user_id integer not null references users (id) on delete cascade,
    endpoint text not null unique,
    p256dh text not null,
    auth text not null,
    label text not null,
    api_key_id integer,
    session_id integer,
    failures integer not null default 0,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
  )`,
  sql`create index if not exists push_devices_user_id_idx on push_devices (user_id)`,
  sql`create table if not exists push_keys (
    id integer primary key default 1 constraint push_keys_single_row_chk check (id = 1),
    public_key text not null,
    private_key text not null,
    created_at timestamptz not null default now()
  )`,
];
