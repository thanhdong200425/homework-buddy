// OWNER: server-core. The AI budget guard (CONTRACT §11).
import { gte, sql } from "drizzle-orm";
import { aiBudgetDaily, aiCalls } from "../db/schema";
import type { Deps } from "../env";

/** Vietnam has no daylight saving time: it is always UTC+7. */
const VN_OFFSET_MS = 7 * 60 * 60 * 1000;
/** Used only when the wrangler var is missing or not a number (same values as wrangler.jsonc). */
const DEFAULT_DAILY_CALLS = 300;
const DEFAULT_MONTHLY_USD = 5;

/**
 * Takes one AI call from today's budget (Vietnam date) and checks the month's cost.
 * "exceeded" when the daily calls or the monthly USD limit is reached.
 * When Postgres fails, it answers "ok" and logs a warning (CONTRACT.md: the kids can still work).
 */
export async function reserveAiCall(deps: Deps): Promise<"ok" | "exceeded"> {
  const now = deps.now();
  try {
    // Month first: when the month is over the limit, do not use up a daily call.
    const monthly = limitOf(deps.env.AI_MONTHLY_USD_LIMIT, DEFAULT_MONTHLY_USD);
    if ((await monthCostMicroUsd(deps, now)) >= monthly * 1_000_000) return "exceeded";
    const daily = limitOf(deps.env.AI_DAILY_CALL_LIMIT, DEFAULT_DAILY_CALLS);
    return (await takeDailyCall(deps, vnDay(now), daily)) ? "ok" : "exceeded";
  } catch (err) {
    console.warn("budget_check_failed", (err as Error).name);
    return "ok";
  }
}

/**
 * One atomic upsert: +1 only while calls < limit. No row back = the limit is reached.
 * Two parallel requests cannot both take the last call (the row lock orders them).
 */
async function takeDailyCall(deps: Deps, day: string, limit: number): Promise<boolean> {
  if (limit <= 0) return false;
  const rows = await deps.db
    .insert(aiBudgetDaily)
    .values({ day, calls: 1 })
    .onConflictDoUpdate({
      target: aiBudgetDaily.day,
      set: { calls: sql`${aiBudgetDaily}.${sql.identifier("calls")} + 1` },
      setWhere: sql`${aiBudgetDaily}.${sql.identifier("calls")} < ${limit}`,
    })
    .returning({ calls: aiBudgetDaily.calls });
  return rows.length > 0;
}

/** Sum of cost_micro_usd of ai_calls since the 1st of the Vietnam month, 00:00 Vietnam time. */
async function monthCostMicroUsd(deps: Deps, now: Date): Promise<number> {
  const [row] = await deps.db
    .select({ total: sql<string>`coalesce(sum(${aiCalls.costMicroUsd}), 0)` })
    .from(aiCalls)
    .where(gte(aiCalls.createdAt, vnMonthStart(now)));
  return Number(row?.total ?? 0);
}

/** Vietnam date "YYYY-MM-DD" of an instant. */
export function vnDay(now: Date): string {
  return new Date(now.getTime() + VN_OFFSET_MS).toISOString().slice(0, 10);
}

/** The instant of the 1st of the Vietnam month at 00:00 Vietnam time. */
export function vnMonthStart(now: Date): Date {
  const vn = new Date(now.getTime() + VN_OFFSET_MS);
  return new Date(Date.UTC(vn.getUTCFullYear(), vn.getUTCMonth(), 1) - VN_OFFSET_MS);
}

function limitOf(value: string | undefined, fallback: number): number {
  const n = Number(value);
  return value !== undefined && value.trim() !== "" && Number.isFinite(n) ? n : fallback;
}
