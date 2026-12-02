// OWNER: server-sync. GET /api/device/sync/pull?after=<seq> (CONTRACT.md §8).
// - KV "head" first: when nothing is new, answer without any Postgres query (keeps Neon asleep).
// - Else read change_feed rows with seq > after (limit 200), skip the caller's own rows.
// - PIN privacy: PIN_SET rows with seq <= after lose salt + hash (the tablet already has them).
// - Change kinds that an older tablet cannot read are sent only when it asks for them:
//   REVIEW_ITEM_MANAGED with `reviewQueue=1|restore` (§17), REVIEW_VARIANTS_CHANGED with `variants=1|restore` (§18).
//   Without the flag the row is skipped, and the cursor still moves past it.
import { and, asc, eq, gt, or, sql } from "drizzle-orm";
import type { Change, PullAnswer, ReviewQueueState, ReviewVariantDto } from "../../shared/api";
import type { Db } from "../db/client";
import { changeFeed, lessons, reviewItems, reviewVariants } from "../db/schema";
import { errorName, HEAD_KEY, PIN_FLAG_KEY } from "../decisions";
import type { Env } from "../env";
import { variantDtoColumns } from "../review/variant-store";

type Mode = "1" | "restore";

export const PULL_LIMIT = 200;

/**
 * [db] is a function, so the fast path never touches the database object at all.
 * Why: a test can then prove "no Postgres query" with a db that throws on any use.
 */
export async function pullChanges(
  env: Env,
  db: () => Db,
  deviceId: string,
  after: number,
  queueMode?: Mode,
  variantsMode?: Mode,
): Promise<PullAnswer> {
  // Both keys in parallel: one round trip of KV latency.
  const [head, pinFlag] = await Promise.all([env.HB_KV.get(HEAD_KEY), env.HB_KV.get(PIN_FLAG_KEY)]);
  const pinDue = pinFlag !== null && Number(pinFlag) <= after;

  if (head !== null && Number(head) <= after) {
    // Nothing new. Only a PIN that the tablet already pulled needs one UPDATE (rare: once per PIN change).
    if (pinDue) await clearPins(env, db(), after);
    return {
      changes: [], cursor: after,
      ...(queueMode === "restore" ? { reviewQueue: await loadReviewQueue(db()) } : {}),
      ...(variantsMode === "restore" ? { reviewVariants: await loadReviewVariants(db()) } : {}),
    };
  }

  const rows = await db()
    .select({ seq: changeFeed.seq, decisionId: changeFeed.decisionId, source: changeFeed.source, kind: changeFeed.kind, payload: changeFeed.payload })
    .from(changeFeed)
    .where(gt(changeFeed.seq, after))
    .orderBy(asc(changeFeed.seq))
    .limit(PULL_LIMIT);
  // The cursor also moves past the caller's own rows: it looked at them.
  const cursor = rows.length > 0 ? (rows[rows.length - 1] as (typeof rows)[number]).seq : after;
  const changes = rows
    .filter((r) => r.source !== deviceId && wanted(r.kind, queueMode, variantsMode))
    .map((r) => ({ seq: r.seq, decisionId: r.decisionId, change: r.payload as Change }));

  if (after > 0) await clearPins(env, db(), after, pinDue);
  if (head === null && rows.length < PULL_LIMIT) await seedHead(env, cursor);
  return {
    changes, cursor,
    ...(queueMode === "restore" && rows.length < PULL_LIMIT ? { reviewQueue: await loadReviewQueue(db()) } : {}),
    ...(variantsMode === "restore" && rows.length < PULL_LIMIT ? { reviewVariants: await loadReviewVariants(db()) } : {}),
  };
}

/** false = a change kind the caller did not ask for (an older tablet cannot read it). */
function wanted(kind: string, queueMode: Mode | undefined, variantsMode: Mode | undefined): boolean {
  if (kind === "REVIEW_ITEM_MANAGED") return queueMode !== undefined;
  if (kind === "REVIEW_VARIANTS_CHANGED") return variantsMode !== undefined;
  return true;
}

/**
 * All READY variants of READY lessons, for a tablet that upgrades (CONTRACT.md §18). Same order as bootstrap.
 * Why only after the last page (rows < PULL_LIMIT): later feed rows would replace this list again anyway.
 */
export async function loadReviewVariants(db: Db): Promise<ReviewVariantDto[]> {
  return db
    .select(variantDtoColumns)
    .from(reviewVariants)
    .innerJoin(lessons, eq(lessons.id, reviewVariants.lessonId))
    .where(and(eq(reviewVariants.status, "READY"), eq(lessons.status, "READY")))
    .orderBy(asc(reviewVariants.itemId), asc(reviewVariants.position), asc(reviewVariants.id));
}

/** Older tablets move their cursor past these events. Read the current state when one upgrades. */
async function loadReviewQueue(db: Db): Promise<ReviewQueueState[]> {
  return db.select({
    itemId: reviewItems.id,
    retired: reviewItems.retired,
    skipRevision: reviewItems.skipRevision,
    skippedRevision: reviewItems.skippedRevision,
    retiredByParent: reviewItems.retiredByParent,
  }).from(reviewItems).where(or(eq(reviewItems.retired, true), gt(reviewItems.skipRevision, 0)));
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
