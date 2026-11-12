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
    // Seconds. One connect attempt fails with CONNECT_TIMEOUT after 5 s (default 30). A
    // CONNECTION_CLOSED or 53300 error is tried again with backoff only until 5 s after the first
    // failure (default: 30 s). Other connect errors fail at once.
    connect_timeout: 5,
    // Seconds, postgres.js 4.x. Limits each query: waiting for a connection plus running. Then it is
    // canceled and rejects with QUERY_TIMEOUT. If the cancel gets no answer, cancel_timeout (5 s,
    // default) closes the connection. Our queries take milliseconds (family-size data), and no
    // transaction waits for Claude, so 5 s does not stop a normal query. A Neon wake-up from
    // sleep is part of this time too.
    query_timeout: 5,
  });
  return { db: drizzle(client, { schema }) as unknown as Db, close: () => client.end({ timeout: 1 }) };
}

export { schema };
