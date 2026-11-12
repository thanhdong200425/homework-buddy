// Test database: PGlite (real Postgres compiled to WASM, in this process) with our migrations.
import { PGlite } from "@electric-sql/pglite";
import { drizzle } from "drizzle-orm/pglite";
import { migrate } from "drizzle-orm/pglite/migrator";
import path from "node:path";
import type { Db } from "../../src/worker/db/client";
import * as schema from "../../src/worker/db/schema";

const migrationsFolder = path.resolve(import.meta.dirname, "../../drizzle");

/** A fresh, migrated database. Each test file (or test) can make its own. */
export async function createTestDb(): Promise<{ db: Db; client: PGlite }> {
  const client = new PGlite();
  const db = drizzle(client, { schema });
  await migrate(db, { migrationsFolder });
  return { db: db as unknown as Db, client };
}
