// OWNER: server-sync. GET /api/device/sync/pull?after=<seq> (CONTRACT.md §8).
// - KV "head" first: when nothing is new, answer without any Postgres query (keeps Neon asleep).
// - Else read change_feed rows with seq > after (limit 200), skip the caller's own rows.
// - PIN privacy: PIN_SET rows with seq <= after lose salt + hash (the tablet already has them).
import { asc, gt, sql } from "drizzle-orm";
import type { Change, PullAnswer } from "../../shared/api";
import type { Db } from "../db/client";
import { changeFeed } from "../db/schema";
import { errorName, HEAD_KEY, PIN_FLAG_KEY } from "../decisions";
import type { Env } from "../env";

export const PULL_LIMIT = 200;

/**
 * [db] is a function, so the fast path never touches the database object at all.
 * Why: a test can then prove "no Postgres query" with a db that throws on any use.
 */
export async function pullChanges(env: Env, db: () => Db, deviceId: string, after: number): Promise<PullAnswer> {
  // Both keys in parallel: one round trip of KV latency.
  const [head, pinFlag] = await Promise.all([env.HB_KV.get(HEAD_KEY), env.HB_KV.get(PIN_FLAG_KEY)]);
  const pinDue = pinFlag !== null && Number(pinFlag) <= after;

  if (head !== null && Number(head) <= after) {
    // Nothing new. Only a PIN that the tablet already pulled needs one UPDATE (rare: once per PIN change).
    if (pinDue) await clearPins(env, db(), after);
    return { changes: [], cursor: after };
  }

  const rows = await db()
    .select({ seq: changeFeed.seq, decisionId: changeFeed.decisionId, source: changeFeed.source, payload: changeFeed.payload })
    .from(changeFeed)
    .where(gt(changeFeed.seq, after))
    .orderBy(asc(changeFeed.seq))
    .limit(PULL_LIMIT);
  // The cursor also moves past the caller's own rows: it looked at them.
  const cursor = rows.length > 0 ? (rows[rows.length - 1] as (typeof rows)[number]).seq : after;
  const changes = rows
    .filter((r) => r.source !== deviceId)
    .map((r) => ({ seq: r.seq, decisionId: r.decisionId, change: r.payload as Change }));

  if (after > 0) await clearPins(env, db(), after, pinDue);
  if (head === null && rows.length < PULL_LIMIT) await seedHead(env, cursor);
  return { changes, cursor };
}

/**
 * No "head" in KV yet (before the first decision): without it, every pull (every 15 s) would wake
 * Neon. We saw all rows up to [cursor], so it is the newest seq. Read again just before writing, so a
 * decision that wrote "head" in the meantime is not moved back (a very small race is left: KV has
 * no compare-and-set).
 */
async function seedHead(env: Env, cursor: number): Promise<void> {
  try {
    if ((await env.HB_KV.get(HEAD_KEY)) === null) await env.HB_KV.put(HEAD_KEY, String(cursor));
  } catch (err) {
    console.warn("kv_head_seed_failed", errorName(err));
  }
}

/** One UPDATE: salt/hash = null for PIN_SET rows with seq <= after. Then the KV flag goes away. */
async function clearPins(env: Env, db: Db, after: number, deleteFlag = true): Promise<void> {
  await db.execute(sql`
    UPDATE ${changeFeed}
    SET payload = payload || '{"salt": null, "hash": null}'::jsonb
    WHERE kind = 'PIN_SET' AND seq <= ${after}::bigint
      AND (payload->>'salt' IS NOT NULL OR payload->>'hash' IS NOT NULL)`);
  if (!deleteFlag) return;
  try {
    await env.HB_KV.delete(PIN_FLAG_KEY);
  } catch (err) {
    // The flag stays; the next pull runs the same UPDATE again (it changes nothing then).
    console.warn("kv_pin_flag_failed", errorName(err));
  }
}
