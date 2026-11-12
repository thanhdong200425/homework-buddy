import type { PgDatabase, PgQueryResultHKT } from "drizzle-orm/pg-core";
import { drizzle } from "drizzle-orm/postgres-js";
import postgres from "postgres";
import * as schema from "./schema";

/** Drizzle database. Production: postgres.js over Hyperdrive. Tests: PGlite (test/helpers/db.ts). */
export type Db = PgDatabase<PgQueryResultHKT, typeof schema>;

/**
 * A new client for each request: Workers do not allow I/O objects to be shared between requests.
 * Hyperdrive keeps the real connection pool, so this is cheap.
 */
export function createDb(env: { HYPERDRIVE: Hyperdrive }): { db: Db; close: () => Promise<void> } {
  const client = postgres(env.HYPERDRIVE.connectionString, {
    max: 5,
    fetch_types: false, // saves a query per request
    prepare: true,
  });
  return { db: drizzle(client, { schema }) as unknown as Db, close: () => client.end({ timeout: 1 }) };
}

export { schema };
