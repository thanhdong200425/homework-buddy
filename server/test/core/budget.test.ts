import { reserveAiCall, vnDay, vnMonthStart } from "../../src/worker/ai/budget";
import type { Db } from "../../src/worker/db/client";
import { aiBudgetDaily, aiCalls } from "../../src/worker/db/schema";
import type { Env } from "../../src/worker/env";
import { fakeEnv } from "../helpers/fakes";
import { depsFor, freshDb, throwingDb } from "./rows";

// 18:30 UTC on Nov 12 is already Nov 13, 01:30 in Vietnam.
const NOW = new Date("2026-11-12T18:30:00Z");

function reserve(db: Db, env: Env, now = NOW) {
  return reserveAiCall(depsFor(db, env, () => now).deps);
}

async function addCall(db: Db, taskId: string, costMicroUsd: number, createdAt: Date) {
  await db.insert(aiCalls).values({ taskId, kind: "READ", promptVersion: "read_v1", model: "claude-haiku-5-5", costMicroUsd, createdAt });
}

describe("Vietnam dates", () => {
  it("vnDay and vnMonthStart use UTC+7", () => {
    expect(vnDay(NOW)).toBe("2026-11-13");
    expect(vnDay(new Date("2026-11-12T16:59:59Z"))).toBe("2026-11-12");
    expect(vnMonthStart(NOW).toISOString()).toBe("2026-10-31T17:00:00.000Z");
    expect(vnMonthStart(new Date("2026-10-31T17:00:00Z")).toISOString()).toBe("2026-10-31T17:00:00.000Z");
    expect(vnMonthStart(new Date("2026-10-31T16:59:59Z")).toISOString()).toBe("2026-09-30T17:00:00.000Z");
  });
});

describe("reserveAiCall", () => {
  let db: Db;
  beforeEach(async () => {
    db = await freshDb();
  });

  it("allows AI_DAILY_CALL_LIMIT calls per Vietnam day, then exceeded", async () => {
    const env = fakeEnv({ AI_DAILY_CALL_LIMIT: "2" });
    expect(await reserve(db, env)).toBe("ok");
    expect(await reserve(db, env)).toBe("ok");
    expect(await reserve(db, env)).toBe("exceeded");
    expect(await db.select().from(aiBudgetDaily)).toEqual([{ day: "2026-11-13", calls: 2 }]);
    // A new Vietnam day has a new counter.
    expect(await reserve(db, env, new Date("2026-11-13T17:00:00Z"))).toBe("ok");
  });

  it("two parallel reservations cannot both take the last call", async () => {
    const env = fakeEnv({ AI_DAILY_CALL_LIMIT: "3" });
    await db.insert(aiBudgetDaily).values({ day: "2026-11-13", calls: 2 });
    const results = await Promise.all([reserve(db, env), reserve(db, env)]);
    expect(results.sort()).toEqual(["exceeded", "ok"]);
    expect((await db.select().from(aiBudgetDaily))[0]!.calls).toBe(3);
  });

  it("many parallel reservations from zero take exactly the limit", async () => {
    const env = fakeEnv({ AI_DAILY_CALL_LIMIT: "3" });
    const results = await Promise.all(Array.from({ length: 6 }, () => reserve(db, env)));
    expect(results.filter((r) => r === "ok")).toHaveLength(3);
    expect((await db.select().from(aiBudgetDaily))[0]!.calls).toBe(3);
  });

  it("is exceeded when the Vietnam month's cost reaches the USD limit, without using a daily call", async () => {
    const env = fakeEnv({ AI_MONTHLY_USD_LIMIT: "5" });
    await addCall(db, "old", 9_000_000, new Date("2026-10-31T16:59:59Z")); // October in Vietnam
    await addCall(db, "a", 3_000_000, new Date("2026-10-31T17:00:00Z")); // Nov 1, 00:00 in Vietnam
    await addCall(db, "b", 1_999_999, new Date("2026-11-12T10:00:00Z"));
    expect(await reserve(db, env)).toBe("ok"); // 4 999 999 < 5 000 000

    await addCall(db, "c", 1, new Date("2026-11-12T11:00:00Z"));
    expect(await reserve(db, env)).toBe("exceeded"); // 5 000 000 ≥ limit
    expect((await db.select().from(aiBudgetDaily))[0]!.calls).toBe(1);
  });

  it("answers ok and warns when Postgres fails", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    expect(await reserve(throwingDb(), fakeEnv())).toBe("ok");
    expect(warn).toHaveBeenCalledWith("budget_check_failed", "Error");
    warn.mockRestore();
  });
});
