import { sql } from "drizzle-orm";
import { createTestDb } from "./helpers/db";

describe("scaffold", () => {
  it("migrates a fresh PGlite database", async () => {
    const { db } = await createTestDb();
    const rows = await db.execute(sql`select count(*)::int as n from information_schema.tables where table_name = 'change_feed'`);
    expect(JSON.stringify(rows)).toContain("1");
  });
});
