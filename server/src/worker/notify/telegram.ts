// OWNER: server-core. Telegram messages to the parent (CONTRACT §10).
// The texts are copies of feature/help/TelegramNotifier.kt, plus one last line with the dashboard link.
// REWARD_USED (§15) and the REVIEW_EXPLAIN help text (§16) are the Worker-only texts.
// No photos and no real names: only the nickname, the subject, the label, the printed lesson title
// and the reward emoji + title (the parent's text). Never a question text or a child's answer.
import { and, asc, eq, isNull, lt, sql } from "drizzle-orm";
import { Hono } from "hono";
import { createDb, type Db } from "../db/client";
import { helpRequests, lessons, notifications, profiles, questions, reviewItems, rewardGrants } from "../db/schema";
import type { AppEnv, Deps, Env } from "../env";
import { isReviewExplain } from "../help-kind";
import {
  helpMessage,
  lessonReviewMessage,
  pageHelpMessage,
  reviewExplainMessage,
  rewardUsedMessage,
  subjectName,
  unreadLessonMessage,
} from "./texts";

/**
 * REWARD_USED: targetId = the grant id (one message per grant).
 * VARIANT_REVIEW (CONTRACT.md §18): targetId = the first new PENDING variant of the lesson in one cron run,
 * so each run sends at most one message per lesson. The cron builds the text itself (review/variants.ts).
 * REVIEW_FLAG (CONTRACT.md §21): targetId = the flag id. Built by bot/flags.ts.
 * REVIEW_STALE (§21): targetId = the lesson id (one message per lesson). Built by bot/stale.ts.
 */
export type NotificationKind =
  | "HELP"
  | "LESSON_REVIEW"
  | "LESSON_UNREAD"
  | "REWARD_USED"
  | "VARIANT_REVIEW"
  | "REVIEW_FLAG"
  | "REVIEW_STALE";

/** KV key that says "some message could not be sent". The cron reads only this when it is missing. */
export const PENDING_FLAG = "tg_pending";
/** Tries in total for one message, the first one included (same as the old NotifyWorker). */
const MAX_TRIES = 5;
/** Rows per cron run, so one run stays short. */
const CRON_BATCH = 20;

/** P1 only. Mounted at /api/device: POST /notify (NotifyRequest). Not used (CONTRACT §10): empty. */
export const notifyRoutes = new Hono<AppEnv>();

/** Opens a Postgres client for work that runs after the response (background send, cron). */
export type DbOpener = (env: Env) => { db: Db; close: () => Promise<void> };
let openDb: DbOpener = createDb;

/** Tests only: the database for the background send and the cron. null = the real one. */
export function setNotifyDbForTest(opener: DbOpener | null): void {
  openDb = opener ?? createDb;
}

/**
 * Adds a notifications row (unique per kind + target, so a second call does nothing) and sends
 * pending messages in the background (deps.waitUntil). A failed send sets the KV flag tg_pending.
 *
 * Call it after the push transaction has committed, with the request db (not a transaction).
 * The background send opens its own Postgres client: index.ts closes the request client right
 * after the response, and the Telegram call can take longer than that.
 */
export async function queueNotification(
  deps: Deps,
  n: { kind: NotificationKind; targetId: string; text: string },
): Promise<void> {
  const [row] = await deps.db
    .insert(notifications)
    .values({ kind: n.kind, targetId: n.targetId, text: n.text, createdAt: deps.now() })
    .onConflictDoNothing({ target: [notifications.kind, notifications.targetId] })
    .returning({ id: notifications.id, text: notifications.text, attempts: notifications.attempts });
  if (!row) return; // Already queued: one message per event.
  deps.waitUntil(sendInBackground(deps.env, row, deps.now));
}

/** Builds the message text for a synced help request or lesson (copy of TelegramNotifier.kt texts), or a used reward. */
export async function messageFor(
  deps: Deps,
  n: { kind: NotificationKind; targetId: string },
): Promise<string | null> {
  const origin = deps.env.PUBLIC_ORIGIN.replace(/\/+$/, "");
  if (n.kind === "HELP") {
    const text = await helpText(deps.db, n.targetId);
    return text && withLink(text, `${origin}/help/${encodeURIComponent(n.targetId)}`);
  }
  if (n.kind === "REWARD_USED") {
    const reward = await rewardText(deps.db, n.targetId);
    return reward && withLink(reward.text, `${origin}/kids/${encodeURIComponent(reward.profileId)}?tab=rewards`);
  }
  // The variant cron and the bot code build their own texts (they know the count or the category).
  if (n.kind === "VARIANT_REVIEW" || n.kind === "REVIEW_FLAG" || n.kind === "REVIEW_STALE") return null;
  const text = await lessonText(deps.db, n.targetId, n.kind);
  return text && withLink(text, `${origin}/lessons/${encodeURIComponent(n.targetId)}`);
}

/**
 * Cron every 15 min: reads KV tg_pending first; only then touches Postgres.
 * `opener` is for tests; production uses the Hyperdrive client.
 */
export async function handleCron(env: Env, _ctx: ExecutionContext, opener: DbOpener = openDb): Promise<void> {
  if (!hasConfig(env)) return; // No bot (local dev): nothing can be sent.
  if ((await env.HB_KV.get(PENDING_FLAG)) === null) return; // Nothing failed: keep Neon asleep.
  const { db, close } = opener(env);
  try {
    const rows = await db
      .select({ id: notifications.id, text: notifications.text, attempts: notifications.attempts })
      .from(notifications)
      .where(unsentFilter())
      .orderBy(asc(notifications.id))
      .limit(CRON_BATCH);
    // One by one: Telegram allows about 1 message per second in one chat.
    for (const row of rows) await trySend(db, env, row, new Date(), false);
    const [left] = await db.select({ n: sql<number>`count(*)::int` }).from(notifications).where(unsentFilter());
    if (Number(left?.n ?? 0) === 0) await env.HB_KV.delete(PENDING_FLAG);
  } catch (err) {
    console.error("telegram_cron_failed", (err as Error).name);
  } finally {
    await close();
  }
}

// ---------------------------------------------------------------------------------------------

type PendingRow = { id: number; text: string; attempts: number };

async function sendInBackground(env: Env, row: PendingRow, now: () => Date): Promise<void> {
  const { db, close } = openDb(env);
  try {
    await trySend(db, env, row, now(), true);
  } catch (err) {
    // For example Postgres is down: the cron tries again later.
    console.error("telegram_send_failed", (err as Error).name);
    await env.HB_KV.put(PENDING_FLAG, "1").catch(() => {});
  } finally {
    await close();
  }
}

/**
 * One try for one row.
 * 1. Claim it: attempts + 1, only while nobody else changed it (so two senders never send the same try).
 * 2. Send. Ok → sent_at. Failure → last_error (status only) and, when asked, the KV flag.
 */
async function trySend(db: Db, env: Env, row: PendingRow, now: Date, setFlag: boolean): Promise<void> {
  if (!hasConfig(env)) {
    // Local dev without a bot: keep the row, do not call Telegram, no retry flag.
    await db.update(notifications).set({ lastError: "no_config" }).where(eq(notifications.id, row.id));
    return;
  }
  const claimed = await db
    .update(notifications)
    .set({ attempts: row.attempts + 1 })
    .where(and(eq(notifications.id, row.id), eq(notifications.attempts, row.attempts), isNull(notifications.sentAt)))
    .returning({ id: notifications.id });
  if (claimed.length === 0) {
    // Another sender has it, or this client cannot see the row yet (the caller's transaction is
    // not committed). Let the cron look again instead of losing the message.
    if (setFlag) await env.HB_KV.put(PENDING_FLAG, "1");
    return;
  }

  const error = await postToTelegram(env, row.text);
  if (error === null) {
    await db.update(notifications).set({ sentAt: now, lastError: null }).where(eq(notifications.id, row.id));
    return;
  }
  console.warn("telegram_send_failed", row.id, error);
  await db.update(notifications).set({ lastError: error }).where(eq(notifications.id, row.id));
  if (setFlag) await env.HB_KV.put(PENDING_FLAG, "1");
}

/**
 * POST /bot<token>/sendMessage. null = sent. Else a short error: the HTTP status or "network".
 * The URL holds the token, so it is never logged, and exception messages are dropped.
 */
async function postToTelegram(env: Env, text: string): Promise<string | null> {
  try {
    const res = await fetch(`https://api.telegram.org/bot${env.TELEGRAM_BOT_TOKEN}/sendMessage`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ chat_id: env.TELEGRAM_CHAT_ID, text }),
    });
    const reply = (await res.json().catch(() => null)) as { ok?: boolean } | null;
    if (res.ok && reply?.ok === true) return null;
    return String(res.status);
  } catch {
    return "network";
  }
}

function hasConfig(env: Env): boolean {
  return Boolean(env.TELEGRAM_BOT_TOKEN && env.TELEGRAM_CHAT_ID);
}

function unsentFilter() {
  return and(isNull(notifications.sentAt), lt(notifications.attempts, MAX_TRIES));
}

export function withLink(text: string, url: string): string {
  return `${text}\nMở: ${url}`;
}

/**
 * NotifyWorker.messageFor: a question request names subject + label, a page request the reason.
 * A REVIEW_EXPLAIN request (§16) names the lesson subject and title (not the question).
 */
async function helpText(db: Db, helpId: string): Promise<string | null> {
  const [row] = await db
    .select({
      status: helpRequests.status,
      reason: helpRequests.reason,
      reviewItemId: helpRequests.reviewItemId,
      nickname: profiles.nickname,
      questionType: questions.type,
      questionLabel: questions.label,
      lessonSubject: lessons.subject,
      lessonTitle: lessons.title,
    })
    .from(helpRequests)
    .innerJoin(profiles, eq(profiles.id, helpRequests.profileId))
    .leftJoin(questions, eq(questions.id, helpRequests.questionId))
    .leftJoin(reviewItems, eq(reviewItems.id, helpRequests.reviewItemId))
    .leftJoin(lessons, eq(lessons.id, reviewItems.lessonId))
    .where(eq(helpRequests.id, helpId))
    .limit(1);
  // Like NotifyWorker: a request that is already resolved gets no message.
  if (!row || row.status !== "OPEN") return null;
  if (isReviewExplain(row)) {
    const lesson = row.lessonSubject !== null && row.lessonTitle !== null ? { subject: row.lessonSubject, title: row.lessonTitle } : null;
    return reviewExplainMessage(row.nickname, lesson);
  }
  if (row.questionType !== null && row.questionLabel !== null) {
    return helpMessage(row.nickname, subjectName(row.questionType), row.questionLabel);
  }
  return pageHelpMessage(row.nickname, row.reason);
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** A used reward grant: the text and the child's profile id (for the link). null = unknown or not used. */
async function rewardText(db: Db, grantId: string): Promise<{ text: string; profileId: string } | null> {
  // reward_grants.id is a uuid column: another text would be a Postgres error.
  if (!UUID_RE.test(grantId)) return null;
  const [row] = await db
    .select({
      profileId: rewardGrants.profileId,
      emoji: rewardGrants.emoji,
      title: rewardGrants.title,
      usedAt: rewardGrants.usedAt,
      nickname: profiles.nickname,
    })
    .from(rewardGrants)
    .innerJoin(profiles, eq(profiles.id, rewardGrants.profileId))
    .where(eq(rewardGrants.id, grantId))
    .limit(1);
  if (!row || row.usedAt === null) return null;
  return { text: rewardUsedMessage(row.nickname, row.emoji, row.title), profileId: row.profileId };
}

/** LessonNotifyWorker.messageFor: LESSON_REVIEW = read by Claude, LESSON_UNREAD = not read. */
async function lessonText(db: Db, lessonId: string, kind: NotificationKind): Promise<string | null> {
  const [row] = await db
    .select({ status: lessons.status, title: lessons.title, nickname: profiles.nickname })
    .from(lessons)
    .innerJoin(profiles, eq(profiles.id, lessons.profileId))
    .where(eq(lessons.id, lessonId))
    .limit(1);
  // Like LessonNotifyWorker: a lesson that is no longer waiting for review gets no message.
  if (!row || row.status !== "PENDING_REVIEW") return null;
  return kind === "LESSON_REVIEW" ? lessonReviewMessage(row.nickname, row.title) : unreadLessonMessage(row.nickname);
}
