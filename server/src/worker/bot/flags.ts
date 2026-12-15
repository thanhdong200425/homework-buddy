// OWNER: server-sync. "Cần anh/chị xem" flags on lessons and review variants (CONTRACT.md §21).
// The note is shown on the web only. Telegram gets the category, subject and printed title only.
import { and, desc, eq, inArray, isNull } from "drizzle-orm";
import type { FlagCategory, OpenFlag } from "../../shared/web-api";
import type { Db } from "../db/client";
import { lessons, reviewFlags, reviewVariants } from "../db/schema";
import type { Deps } from "../env";
import { queueNotification, withLink } from "../notify/telegram";
import { reviewFlagMessage } from "../notify/texts";
import { BOT_SOURCE } from "./source";

export type FlagTarget = "LESSON" | "VARIANT";

type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];

export type FlagResult =
  | { kind: "created"; flag: OpenFlag; lessonId: string }
  | { kind: "not_found" }
  | { kind: "not_pending" }
  | { kind: "already_flagged" };

/**
 * Adds an open flag.
 * - LESSON: the lesson must be PENDING_REVIEW. VARIANT: the variant must be PENDING.
 * - The target row is locked (FOR UPDATE) until the insert commits. So an approve at the same time
 *   waits, and then resolves this flag in its own transaction.
 * - A second open flag on the same target → already_flagged (partial unique index).
 * - A bot flag queues one Telegram message (REVIEW_FLAG). An owner flag sends nothing: the owner made it.
 */
export async function createFlag(
  deps: Deps,
  f: { target: FlagTarget; targetId: string; category: FlagCategory; note: string; source: string },
): Promise<FlagResult> {
  const now = deps.now();
  const result = await deps.db.transaction(async (tx): Promise<FlagResult & { lesson?: { subject: string; title: string } }> => {
    const found = await lockTarget(tx, f.target, f.targetId);
    if (found === null) return { kind: "not_found" };
    if (!found.pending) return { kind: "not_pending" };
    const id = crypto.randomUUID();
    const [row] = await tx
      .insert(reviewFlags)
      .values({
        id,
        targetKind: f.target,
        targetId: f.targetId,
        lessonId: found.lessonId,
        category: f.category,
        note: f.note,
        createdBy: f.source,
        createdAt: now,
      })
      .onConflictDoNothing()
      .returning({ id: reviewFlags.id });
    if (!row) return { kind: "already_flagged" };
    return {
      kind: "created",
      lessonId: found.lessonId,
      flag: { id, category: f.category, note: f.note, createdAt: now.toISOString() },
      lesson: { subject: found.subject, title: found.title },
    };
  });
  if (result.kind !== "created") return result;
  if (f.source === BOT_SOURCE && result.lesson) {
    try {
      const origin = deps.env.PUBLIC_ORIGIN.replace(/\/+$/, "");
      const text = withLink(
        reviewFlagMessage(f.category, result.lesson, f.target),
        `${origin}/lessons/${encodeURIComponent(result.lessonId)}`,
      );
      await queueNotification(deps, { kind: "REVIEW_FLAG", targetId: result.flag.id, text });
    } catch (err) {
      // The flag is saved; the web shows it. Only the name: messages can hold child text.
      console.error("notify_failed", "REVIEW_FLAG", result.flag.id, (err as Error).name);
    }
  }
  return { kind: "created", flag: result.flag, lessonId: result.lessonId };
}

/** Locks the lesson or variant row. null = unknown. pending = it still waits for a decision. */
async function lockTarget(
  tx: Tx,
  target: FlagTarget,
  id: string,
): Promise<{ lessonId: string; pending: boolean; subject: string; title: string } | null> {
  if (target === "LESSON") {
    const [row] = await tx
      .select({ status: lessons.status, subject: lessons.subject, title: lessons.title })
      .from(lessons)
      .where(eq(lessons.id, id))
      .for("update");
    return row ? { lessonId: id, pending: row.status === "PENDING_REVIEW", subject: row.subject, title: row.title } : null;
  }
  const [variant] = await tx
    .select({ lessonId: reviewVariants.lessonId, status: reviewVariants.status })
    .from(reviewVariants)
    .where(eq(reviewVariants.id, id))
    .for("update");
  if (!variant) return null;
  const [lesson] = await tx
    .select({ subject: lessons.subject, title: lessons.title })
    .from(lessons)
    .where(eq(lessons.id, variant.lessonId));
  return {
    lessonId: variant.lessonId,
    pending: variant.status === "PENDING",
    subject: lesson?.subject ?? "KHAC",
    title: lesson?.title ?? "",
  };
}

/**
 * Closes the open flag of a target. Called inside the transaction of the decision that decided it
 * (lesson approve/reject, variant decide), from the web or the tablet.
 */
export async function resolveFlags(tx: Tx, target: FlagTarget, targetId: string, source: string, now: Date): Promise<void> {
  await tx
    .update(reviewFlags)
    .set({ resolvedAt: now, resolvedBy: source })
    .where(and(eq(reviewFlags.targetKind, target), eq(reviewFlags.targetId, targetId), isNull(reviewFlags.resolvedAt)));
}

type FlagRow = typeof reviewFlags.$inferSelect;

function openFlagOf(r: FlagRow): OpenFlag {
  return { id: r.id, category: r.category as OpenFlag["category"], note: r.note, createdAt: r.createdAt.toISOString() };
}

/** Open flags of these lessons (the lesson or one of its variants): lesson id → the newest one. */
export async function openFlagsByLesson(db: Db, lessonIds: string[]): Promise<Map<string, OpenFlag>> {
  const out = new Map<string, OpenFlag>();
  if (lessonIds.length === 0) return out;
  const rows = await db
    .select()
    .from(reviewFlags)
    .where(and(inArray(reviewFlags.lessonId, lessonIds), isNull(reviewFlags.resolvedAt)))
    .orderBy(desc(reviewFlags.createdAt), desc(reviewFlags.id));
  for (const r of rows) if (!out.has(r.lessonId)) out.set(r.lessonId, openFlagOf(r));
  return out;
}

/** Open flags of the variants of one lesson: variant id → flag. */
export async function openVariantFlags(db: Db, lessonId: string): Promise<Map<string, OpenFlag>> {
  const rows = await db
    .select()
    .from(reviewFlags)
    .where(and(eq(reviewFlags.lessonId, lessonId), eq(reviewFlags.targetKind, "VARIANT"), isNull(reviewFlags.resolvedAt)));
  return new Map(rows.map((r) => [r.targetId, openFlagOf(r)]));
}
