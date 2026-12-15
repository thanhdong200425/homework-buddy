// OWNER: server-sync. Makes review variants in the Worker cron (CONTRACT.md §18).
// - Runs only when the KV flag VARIANTS_PENDING exists. No flag → no Postgres connection (Neon sleeps).
//   lesson.approve and variant.decide REJECT set the flag. No item left to work on → the flag goes away.
// - Per run at most ITEMS_PER_RUN items. One REVIEW_VARIANTS AI call per item, with the normal AI path
//   (budget, ai_calls row, idempotency by taskId).
// - Math: the code checks the AI's calculation (ai/math-check.ts). READY = used at once, DROP = not saved,
//   PENDING = the parent decides on the web. Other subjects are always PENDING.
// - New READY variants → one REVIEW_VARIANTS_CHANGED row in change_feed (same transaction as the insert).
// - New PENDING variants → one Telegram message per lesson. No question text.
import { and, asc, eq, isNull, lt, ne, or, sql } from "drizzle-orm";
import type { ChangeEntry } from "../../shared/api";
import { checkMathVariant } from "../ai/math-check";
import { pingBot } from "../bot/ping";
import { botEnabled } from "../bot/source";
import { runTask } from "../ai/tasks";
import { REVIEW_VARIANTS_TASK, VariantsChecked } from "../ai/task-defs";
import type { VariantRaw } from "../ai/task-defs";
import { createDb } from "../db/client";
import type { Db } from "../db/client";
import { lessons, profiles, reviewItems, reviewVariants } from "../db/schema";
import { errorName, publishHead, writeFeed } from "../decisions";
import type { Deps, Env } from "../env";
import type { DbOpener } from "../notify/telegram";
import { queueNotification, withLink } from "../notify/telegram";
import { variantReviewMessage } from "../notify/texts";
import { markVariantsPending, PAUSE_SECONDS, readyVariants, VARIANTS_FLAG, VARIANTS_PAUSED, VARIANTS_SEEDED } from "./variant-store";
/** Items per cron run (every 15 minutes), so one run stays short and cheap. */
export const ITEMS_PER_RUN = 4;
/** Variants that are not REJECTED: enough for review 2, review 3, and one extra day or bonus card. */
export const ACTIVE_TARGET = 3;
/** Variants in total (also REJECTED), so a subject the AI does badly does not cost money for ever. */
export const MAX_TOTAL = 6;
/** An item is tried again at most once per hour. */
export const RETRY_AFTER_MS = 60 * 60_000;
/** Failed tries per item. After that the item stays without (more) variants. */
export const MAX_FAILS = 3;

type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];

/** What one run did (for tests and logs). Numbers only. */
export interface VariantRunSummary {
  items: number;
  ready: number;
  pending: number;
  dropped: number;
  failed: number;
}

/**
 * The cron entry: reads KV first and opens Postgres only when there is work.
 * 1. VARIANTS_SEEDED_V1 missing (first run after the deploy) → set VARIANTS_PENDING, then the seeded key.
 * 2. VARIANTS_PAUSED exists (budget used up, 1-hour TTL) → stop.
 * 3. VARIANTS_PENDING missing → stop.
 * `opener` is for tests; production uses the Hyperdrive client.
 */
export async function runVariantsCron(env: Env, ctx: ExecutionContext, opener: DbOpener = createDb): Promise<void> {
  let flag: string | null;
  let paused: string | null;
  try {
    let seeded: string | null;
    [flag, paused, seeded] = await Promise.all([
      env.HB_KV.get(VARIANTS_FLAG),
      env.HB_KV.get(VARIANTS_PAUSED),
      env.HB_KV.get(VARIANTS_SEEDED),
    ]);
    if (seeded === null) {
      // The flag first: when the second put fails, the next run only sets the flag again.
      await env.HB_KV.put(VARIANTS_FLAG, "1");
      await env.HB_KV.put(VARIANTS_SEEDED, "1");
      flag = "1";
    }
  } catch (err) {
    console.warn("variants_kv_failed", errorName(err));
    return;
  }
  if (paused !== null) return; // Budget used up: keep Neon asleep until the key expires.
  if (flag === null) return; // Nothing to do: keep Neon asleep.
  const { db, close } = opener(env);
  try {
    await generateVariants({ db, env, now: () => new Date(), waitUntil: (p) => ctx.waitUntil(p) });
  } catch (err) {
    console.error("variants_cron_failed", errorName(err));
  } finally {
    await close();
  }
}

const countAll = sql<number>`(SELECT count(*) FROM ${reviewVariants} WHERE ${reviewVariants.itemId} = ${reviewItems.id})::int`;
const countActive = sql<number>`(SELECT count(*) FROM ${reviewVariants}
  WHERE ${reviewVariants.itemId} = ${reviewItems.id} AND ${reviewVariants.status} <> 'REJECTED')::int`;

/** Items that still need variants, without the one-hour wait (CONTRACT.md §18). */
function needsVariants() {
  return and(
    eq(lessons.status, "READY"),
    ne(lessons.subject, "TIENG_ANH"), // English gets no variants for now
    eq(reviewItems.retired, false),
    lt(reviewItems.variantGenFails, MAX_FAILS),
    sql`${countActive} < ${ACTIVE_TARGET}`,
    sql`${countAll} < ${MAX_TOTAL}`,
  );
}

/** Works on at most ITEMS_PER_RUN items. Exported for tests (they pass a fake Anthropic client in deps). */
export async function generateVariants(deps: Deps): Promise<VariantRunSummary> {
  const now = deps.now();
  const cutoff = new Date(now.getTime() - RETRY_AFTER_MS);
  const rows = await deps.db
    .select({
      id: reviewItems.id,
      lessonId: reviewItems.lessonId,
      profileId: reviewItems.profileId,
      question: reviewItems.question,
      answer: reviewItems.answer,
      hint: reviewItems.hint,
      criteria: reviewItems.criteria,
      sourceQuote: reviewItems.sourceQuote,
      fails: reviewItems.variantGenFails,
      subject: lessons.subject,
      title: lessons.title,
      sourceText: lessons.sourceText,
      grade: profiles.grade,
    })
    .from(reviewItems)
    .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
    .innerJoin(profiles, eq(profiles.id, reviewItems.profileId))
    .where(and(needsVariants(), or(isNull(reviewItems.variantGenAt), lt(reviewItems.variantGenAt, cutoff))))
    .orderBy(asc(reviewItems.createdOrder), asc(reviewItems.id))
    .limit(ITEMS_PER_RUN);

  const summary: VariantRunSummary = { items: 0, ready: 0, pending: 0, dropped: 0, failed: 0 };
  /** New PENDING variants per lesson, for the Telegram message. */
  const pendingByLesson = new Map<string, { count: number; firstId: string; subject: string; title: string }>();

  for (const row of rows) {
    let result: ItemResult;
    try {
      result = await workOnItem(deps, row, now, cutoff);
    } catch (err) {
      // For example a database error. Ids and names only: messages can hold child text.
      console.error("variants_item_failed", row.id, errorName(err));
      continue;
    }
    if (result.kind === "skipped") continue;
    summary.items += 1;
    if (result.kind === "stop") {
      // Budget used up: no more AI calls in this run, and no run for one hour (no Postgres either).
      await pauseVariants(deps.env);
      break;
    }
    if (result.kind === "failed") {
      summary.failed += 1;
      summary.dropped += result.dropped ?? 0;
      continue;
    }
    summary.ready += result.ready;
    summary.dropped += result.dropped;
    summary.pending += result.pendingIds.length;
    const firstPending = result.pendingIds[0];
    if (firstPending !== undefined) {
      const entry = pendingByLesson.get(row.lessonId) ?? { count: 0, firstId: firstPending, subject: row.subject, title: row.title };
      entry.count += result.pendingIds.length;
      pendingByLesson.set(row.lessonId, entry);
    }
  }

  await notifyPending(deps, pendingByLesson);
  await clearFlagWhenDone(deps);
  return summary;
}

type ItemRow = {
  id: string;
  lessonId: string;
  profileId: string;
  question: string;
  answer: string;
  hint: string;
  criteria: string;
  sourceQuote: string;
  fails: number;
  subject: string;
  title: string;
  sourceText: string;
  grade: number;
};

type ItemResult =
  | { kind: "skipped" }
  | { kind: "stop" }
  | { kind: "failed"; dropped?: number }
  | { kind: "saved"; ready: number; dropped: number; pendingIds: string[] };

async function workOnItem(deps: Deps, row: ItemRow, now: Date, cutoff: Date): Promise<ItemResult> {
  const db = deps.db;
  // Claim the item: variant_gen_at = now, only when nobody else did it in the last hour.
  const claimed = await db
    .update(reviewItems)
    .set({ variantGenAt: now })
    .where(and(eq(reviewItems.id, row.id), or(isNull(reviewItems.variantGenAt), lt(reviewItems.variantGenAt, cutoff))))
    .returning({ id: reviewItems.id });
  if (claimed.length === 0) return { kind: "skipped" };

  const existing = await db
    .select({ question: reviewVariants.question, status: reviewVariants.status, position: reviewVariants.position })
    .from(reviewVariants)
    .where(eq(reviewVariants.itemId, row.id));
  const total = existing.length;
  const active = existing.filter((v) => v.status !== "REJECTED").length;
  const count = Math.min(ACTIVE_TARGET - active, MAX_TOTAL - total);
  if (count <= 0) return { kind: "skipped" };

  const avoid = [row.question, ...existing.map((v) => v.question)];
  // A new taskId after each saved variant and each failure, so a retry never answers an old result.
  const taskId = `variants:${row.id}:${total}:${row.fails}`;
  const outcome = await runTask(
    deps,
    REVIEW_VARIANTS_TASK,
    {
      grade: row.grade,
      subject: row.subject,
      lessonTitle: row.title,
      lessonText: row.sourceText,
      item: { question: row.question, answer: row.answer, hint: row.hint, criteria: row.criteria, sourceQuote: row.sourceQuote },
      avoid,
      count,
    },
    { taskId, deviceId: null },
  );

  if (!outcome.ok) {
    console.warn("variants_ai_error", row.id, outcome.code);
    // Not the item's fault: try again in an hour, without counting a failure.
    if (outcome.code === "BUDGET_EXCEEDED") return { kind: "stop" };
    if (outcome.code === "TASK_RUNNING") return { kind: "failed" };
    await addFailure(db, row.id);
    return { kind: "failed" };
  }

  // A cached row holds JSON from the database: check it again.
  const checked = VariantsChecked.safeParse(outcome.result);
  const fresh = checked.success ? newVariants(checked.data.variants, avoid).slice(0, count) : [];
  let dropped = 0;
  const toSave: (VariantRaw & { status: "READY" | "PENDING" })[] = [];
  for (const v of fresh) {
    const status = row.subject === "TOAN" ? checkMathVariant(v) : "PENDING";
    if (status === "DROP") dropped += 1;
    else toSave.push({ ...v, status });
  }
  if (dropped > 0) console.warn("variants_dropped", row.id, dropped);
  if (toSave.length === 0) {
    // Nothing usable (all dropped, or an empty answer). Counts as a failed try, so the item does not
    // cost an AI call every hour for ever.
    await addFailure(db, row.id);
    return { kind: "failed", dropped };
  }

  const firstPosition = Math.max(0, ...existing.map((v) => v.position)) + 1;
  const values = toSave.map((v, index) => ({
    id: crypto.randomUUID(),
    itemId: row.id,
    profileId: row.profileId,
    lessonId: row.lessonId,
    position: firstPosition + index,
    question: v.question,
    answer: v.answer,
    hint: v.hint,
    criteria: v.criteria,
    expression: v.expression,
    status: v.status,
    createdAt: now,
  }));
  const ready = values.filter((v) => v.status === "READY").length;
  const entry = await db.transaction(async (tx) => {
    await tx.insert(reviewVariants).values(values);
    // The tablet sees only READY variants: a new PENDING one changes nothing there.
    if (ready === 0) return null;
    return writeVariantsChange(tx, row.id, crypto.randomUUID(), "server", now);
  });
  if (entry) await publishHead(deps.env, entry.seq);
  return { kind: "saved", ready, dropped, pendingIds: values.filter((v) => v.status === "PENDING").map((v) => v.id) };
}

/** Writes VARIANTS_PAUSED with a 1-hour TTL. An error is only logged: the next run tries again. */
async function pauseVariants(env: Env): Promise<void> {
  try {
    await env.HB_KV.put(VARIANTS_PAUSED, "1", { expirationTtl: PAUSE_SECONDS });
  } catch (err) {
    console.warn("variants_pause_failed", errorName(err));
  }
}

/** The variants whose question differs from [avoid] and from each other (after trim, spaces and case). */
function newVariants(variants: VariantRaw[], avoid: string[]): VariantRaw[] {
  const seen = new Set(avoid.map(normalize));
  return variants.filter((v) => {
    const key = normalize(v.question);
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

function normalize(question: string): string {
  return question.normalize("NFC").trim().replace(/\s+/g, " ").toLocaleLowerCase("vi");
}

async function addFailure(db: Db, itemId: string): Promise<void> {
  await db
    .update(reviewItems)
    .set({ variantGenFails: sql`${reviewItems.variantGenFails} + 1` })
    .where(eq(reviewItems.id, itemId));
}

/** Writes REVIEW_VARIANTS_CHANGED with the current READY list of [itemId], inside [tx]. */
async function writeVariantsChange(tx: Tx, itemId: string, decisionId: string, source: string, now: Date): Promise<ChangeEntry> {
  const variants = await readyVariants(tx, itemId);
  return writeFeed(tx, { decisionId, targetId: itemId, source, now, change: { kind: "REVIEW_VARIANTS_CHANGED", itemId, variants } });
}

/**
 * One Telegram message per lesson with new PENDING variants. An error is only logged.
 * Grok Bot on (CONTRACT.md §21): no VARIANT_REVIEW message. One webhook ping wakes the bot instead.
 */
async function notifyPending(
  deps: Deps,
  byLesson: Map<string, { count: number; firstId: string; subject: string; title: string }>,
): Promise<void> {
  if (botEnabled(deps.env)) {
    if (byLesson.size > 0) deps.waitUntil(pingBot(deps.env, "VARIANT", deps.now()));
    return;
  }
  const origin = deps.env.PUBLIC_ORIGIN.replace(/\/+$/, "");
  for (const [lessonId, p] of byLesson) {
    try {
      const text = withLink(variantReviewMessage(p.count, p), `${origin}/lessons/${encodeURIComponent(lessonId)}`);
      await queueNotification(deps, { kind: "VARIANT_REVIEW", targetId: p.firstId, text });
    } catch (err) {
      console.error("notify_failed", "VARIANT_REVIEW", lessonId, errorName(err));
    }
  }
}

/**
 * Deletes the KV flag when no item needs variants any more (also items that wait for the next hour).
 * Then it counts once more: a lesson.approve between the count and the delete puts the flag back.
 */
async function clearFlagWhenDone(deps: Deps): Promise<void> {
  const left = async () => {
    const [row] = await deps.db
      .select({ n: sql<number>`count(*)::int` })
      .from(reviewItems)
      .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .where(needsVariants());
    return Number(row?.n ?? 0);
  };
  if ((await left()) > 0) return;
  try {
    await deps.env.HB_KV.delete(VARIANTS_FLAG);
  } catch (err) {
    console.warn("variants_flag_delete_failed", errorName(err));
    return;
  }
  if ((await left()) > 0) await markVariantsPending(deps.env);
}
