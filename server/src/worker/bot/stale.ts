// OWNER: server-core. Daily check for lessons that wait too long (CONTRACT.md §21): the bot did not run.
// Runs from the 15-min cron, but opens Postgres at most once a day (VN hour 20, KV key per day).
import { type SQL, and, asc, eq, isNull, lt, notExists, or, sql } from "drizzle-orm";
import { vnDay } from "../ai/budget";
import { createDb } from "../db/client";
import { lessons, notifications, reviewFlags } from "../db/schema";
import type { Deps, Env } from "../env";
import { type DbOpener, queueNotification, withLink } from "../notify/telegram";
import { reviewStaleMessage } from "../notify/texts";
import { botEnabled } from "./source";

/** KV: the Vietnam day (YYYY-MM-DD) of the last finished stale check. */
export const STALE_DAY_KEY = "bot_stale_day";
/** The check runs in this Vietnam hour (20:00–20:59). */
export const STALE_HOUR_VN = 20;
/** A lesson that waits longer than this gets one REVIEW_STALE message. */
export const STALE_AFTER_MS = 24 * 60 * 60 * 1000;
/** Messages per run, so one run stays short. The rest come the next day. */
const STALE_BATCH = 20;
const STALE_DAY_TTL_SECONDS = 3 * 24 * 60 * 60;
const VN_OFFSET_MS = 7 * 60 * 60 * 1000;

/** Hour 0–23 in Asia/Ho_Chi_Minh (UTC+7, no DST). */
export function vnHour(now: Date): number {
  return new Date(now.getTime() + VN_OFFSET_MS).getUTCHours();
}

/**
 * Cron entry. Only when the bot is on, the VN hour is 20 and the check did not run today.
 * The KV day key is written after a run that worked, so a failed run tries again 15 min later.
 */
export async function runStaleCron(env: Env, ctx: ExecutionContext, opener: DbOpener = createDb, now: Date = new Date()): Promise<void> {
  if (!botEnabled(env)) return;
  if (vnHour(now) !== STALE_HOUR_VN) return;
  const today = vnDay(now);
  try {
    if ((await env.HB_KV.get(STALE_DAY_KEY)) === today) return;
  } catch (err) {
    console.warn("bot_stale_kv_failed", (err as Error).name);
    return;
  }
  const { db, close } = opener(env);
  try {
    const queued = await queueStaleLessons({ db, env, now: () => now, waitUntil: (p) => ctx.waitUntil(p) });
    await env.HB_KV.put(STALE_DAY_KEY, today, { expirationTtl: STALE_DAY_TTL_SECONDS });
    console.log("bot_stale_check", queued);
  } catch (err) {
    console.error("bot_stale_failed", (err as Error).name);
  } finally {
    await close();
  }
}

/**
 * "COALESCE(submitted_at, created_at) < cutoff", written with typed columns.
 * Why not raw sql: postgres.js (production) cannot send a JS Date inside a raw sql fragment
 * ("The string argument must be of type string ... Received an instance of Date"). PGlite (tests)
 * accepts it, so only production failed (2026-12-15). Typed columns turn the Date into a string.
 */
export function waitedSince(cutoff: Date): SQL {
  return or(lt(lessons.submittedAt, cutoff), and(isNull(lessons.submittedAt), lt(lessons.createdAt, cutoff)))!;
}

/**
 * Lessons PENDING_REVIEW, read by the AI, older than 24 h, without an open flag and without a
 * REVIEW_STALE message yet → one REVIEW_STALE message each (unique per lesson). Returns the count.
 */
export async function queueStaleLessons(deps: Deps): Promise<number> {
  const cutoff = new Date(deps.now().getTime() - STALE_AFTER_MS);
  const rows = await deps.db
    .select({ id: lessons.id, subject: lessons.subject, title: lessons.title })
    .from(lessons)
    .where(
      and(
        eq(lessons.status, "PENDING_REVIEW"),
        eq(lessons.extracted, true),
        waitedSince(cutoff),
        notExists(
          deps.db
            .select({ one: sql`1` })
            .from(reviewFlags)
            .where(and(eq(reviewFlags.targetKind, "LESSON"), eq(reviewFlags.targetId, lessons.id), isNull(reviewFlags.resolvedAt))),
        ),
        notExists(
          deps.db
            .select({ one: sql`1` })
            .from(notifications)
            .where(and(eq(notifications.kind, "REVIEW_STALE"), eq(notifications.targetId, lessons.id))),
        ),
      ),
    )
    .orderBy(asc(lessons.submittedAt), asc(lessons.id))
    .limit(STALE_BATCH);
  const origin = deps.env.PUBLIC_ORIGIN.replace(/\/+$/, "");
  for (const row of rows) {
    const text = withLink(reviewStaleMessage(row), `${origin}/lessons/${encodeURIComponent(row.id)}`);
    await queueNotification(deps, { kind: "REVIEW_STALE", targetId: row.id, text });
  }
  return rows.length;
}
