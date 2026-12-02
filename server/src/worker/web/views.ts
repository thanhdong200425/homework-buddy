// OWNER: server-sync. Builds the web-api.ts shapes from Postgres rows. No database access here.
import type { z } from "zod";
import type { DraftItem, MathItem, QuestionPatch } from "../../shared/api";
import type { AttemptView, HelpDetail, HelpResult, HelpSummary, PhotoRef, QuestionView } from "../../shared/web-api";
import type { attempts, helpRequests, questions, reviewAttempts, reviewItems, reviewVariants } from "../db/schema";
import { MATH_TYPES } from "../decisions";
import { checkArithmetic, mathLine } from "../grading/arithmetic";
import { isReviewExplain } from "../help-kind";

type QuestionRow = typeof questions.$inferSelect;
type AttemptRow = typeof attempts.$inferSelect;
type HelpRow = typeof helpRequests.$inferSelect;
type ReviewItemRow = typeof reviewItems.$inferSelect;
type ReviewAttemptRow = typeof reviewAttempts.$inferSelect;
type ReviewVariantRow = typeof reviewVariants.$inferSelect;
type HelpReview = z.infer<typeof HelpDetail>["review"];

/** The review item of a REVIEW_EXPLAIN request, from a left join: nulls when the item is unknown. */
export type ReviewRef = { question: string | null; lessonTitle: string | null };
const NO_REVIEW: ReviewRef = { question: null, lessonTitle: null };

/** A help row plus the name for decided_by ("web", a device name, or the raw id of an unknown device). */
export type HelpWithName = HelpRow & { decidedByName: string | null };

export function isoOrNull(d: Date | null): string | null {
  return d === null ? null : d.toISOString();
}

/** Same origin, cookie auth (server-core's GET /api/web/photos/:id). */
export function photoUrl(id: string): string {
  return `/api/web/photos/${encodeURIComponent(id)}`;
}

const PHOTO_KIND_ORDER: Record<string, number> = { TASK: 0, ANSWER: 1, FIX: 2 };

/** Photos in the order the tablet shows them: TASK, ANSWER, FIX, then the sync order. */
export function photoRefs(rows: { id: string; kind: string; syncedAt: Date }[]): z.infer<typeof PhotoRef>[] {
  return [...rows]
    .sort(
      (a, b) =>
        (PHOTO_KIND_ORDER[a.kind] ?? 9) - (PHOTO_KIND_ORDER[b.kind] ?? 9) ||
        a.syncedAt.getTime() - b.syncedAt.getTime() ||
        a.id.localeCompare(b.id),
    )
    .map((p) => ({ id: p.id, kind: p.kind as z.infer<typeof PhotoRef>["kind"], url: photoUrl(p.id) }));
}

export function helpResult(h: HelpWithName): z.infer<typeof HelpResult> {
  return {
    helpId: h.id,
    reason: h.reason as z.infer<typeof HelpResult>["reason"],
    status: h.status as z.infer<typeof HelpResult>["status"],
    verdict: h.verdict as "CORRECT" | "INCORRECT" | null,
    note: h.note,
    decidedBy: h.decidedByName,
    resolvedAt: isoOrNull(h.resolvedAt),
  };
}

/** [review] is used only for a REVIEW_EXPLAIN request; other requests get review = null. */
export function helpSummary(
  h: HelpRow,
  nickname: string,
  question: { label: string; type: string } | null,
  review: ReviewRef = NO_REVIEW,
): z.infer<typeof HelpSummary> {
  return {
    id: h.id,
    profileId: h.profileId,
    nickname,
    reason: h.reason as z.infer<typeof HelpSummary>["reason"],
    status: h.status as z.infer<typeof HelpSummary>["status"],
    createdAt: h.createdAt.toISOString(),
    questionLabel: question?.label ?? null,
    questionType: (question?.type ?? null) as z.infer<typeof HelpSummary>["questionType"],
    review: isReviewExplain(h) ? { lessonTitle: review.lessonTitle, question: review.question } : null,
  };
}

/**
 * HelpDetail.review (CONTRACT.md §16): the review item, its lesson and the child's answers to it in
 * that review session (oldest first). null for every other request.
 * [item] null = the item is unknown on the server. [lesson] = the item's lesson.
 * [variant] = the variant the child saw (help_requests.review_variant_id, CONTRACT.md §18), or null.
 */
export function helpReviewOf(
  h: HelpRow,
  item: ReviewItemRow | null,
  lesson: { title: string; subject: string } | null,
  attemptRows: ReviewAttemptRow[],
  variant: ReviewVariantRow | null = null,
): HelpReview {
  if (!isReviewExplain(h)) return null;
  type Review = NonNullable<HelpReview>;
  type Attempt = Review["attempts"][number];
  return {
    reviewSessionId: h.reviewSessionId,
    lessonId: item?.lessonId ?? null,
    lessonTitle: lesson?.title ?? null,
    subject: (lesson?.subject ?? null) as Review["subject"],
    item: item
      ? {
          id: item.id,
          question: item.question,
          answer: item.answer,
          hint: item.hint,
          criteria: item.criteria,
          sourceQuote: item.sourceQuote,
          origin: item.origin as NonNullable<Review["item"]>["origin"],
        }
      : null,
    attempts: attemptRows.map((a) => ({
      answer: a.answer,
      source: a.source as Attempt["source"],
      verdict: a.verdict as Attempt["verdict"],
      note: a.note,
      at: a.at.toISOString(),
    })),
    variant: variant
      ? { id: variant.id, question: variant.question, answer: variant.answer, hint: variant.hint, criteria: variant.criteria }
      : null,
  };
}

function attemptView(a: AttemptRow): z.infer<typeof AttemptView> {
  return {
    id: a.id,
    answer: a.answer,
    source: a.source as z.infer<typeof AttemptView>["source"],
    correct: a.correct,
    at: a.at.toISOString(),
  };
}

function strings(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((v): v is string => typeof v === "string") : [];
}

/**
 * The question as the tablet pushed it (kid data). The parent's result is in [help]
 * (verdict, note): the server never changes questions (CONTRACT.md §7).
 */
export function questionView(q: QuestionRow, attemptRows: AttemptRow[], help: HelpWithName | null): z.infer<typeof QuestionView> {
  return {
    id: q.id,
    index: q.questionIndex,
    label: q.label,
    type: q.type as z.infer<typeof QuestionView>["type"],
    taskText: q.taskText,
    passageText: q.passageText,
    readAnswer: q.readAnswer,
    confirmedAnswer: q.confirmedAnswer,
    math: q.math as MathItem,
    confirmedMath: (q.confirmedMath ?? null) as MathItem | null,
    readFixedByKid: q.readFixedByKid,
    status: q.status as z.infer<typeof QuestionView>["status"],
    outcome: q.outcome as z.infer<typeof QuestionView>["outcome"],
    helpLevel: q.helpLevel,
    hints: strings(q.hints),
    messageForKid: q.messageForKid,
    wrongAttempts: q.wrongAttempts,
    attempts: attemptRows.map(attemptView),
    help: help ? helpResult(help) : null,
  };
}

export type MathCheck = { kind: "CORRECT" | "INCORRECT" | "CANNOT_PARSE"; expected: string | null; line: string };

/**
 * Same rule as ParentViewModel.onMarkCorrect: check confirmedMath (or math) with the arithmetic checker.
 * null for types the code does not grade.
 */
export function mathCheckOf(q: QuestionRow): MathCheck | null {
  if (!MATH_TYPES.has(q.type)) return null;
  const item = (q.confirmedMath ?? q.math) as MathItem;
  try {
    const verdict = checkArithmetic(item, q.type);
    return {
      kind: verdict.kind,
      expected: verdict.kind === "INCORRECT" ? verdict.expected : null,
      line: mathLine(item, q.type),
    };
  } catch (err) {
    // A broken math JSON must not break the whole page. Name only.
    console.error("math_check_failed", err instanceof Error ? err.name : typeof err);
    return null;
  }
}

export function patchOf(value: unknown): QuestionPatch | null {
  return (value ?? null) as QuestionPatch | null;
}

/**
 * lesson_drafts.items as DraftItem[]: only the DraftItem fields.
 * Why: a draft built from v1 tablet items also stores `position` (sync/push.ts mergeDraftItems).
 */
export function draftItemsOf(value: unknown): DraftItem[] {
  if (!Array.isArray(value)) return [];
  return (value as DraftItem[]).map((it) => ({
    id: it.id,
    question: it.question,
    answer: it.answer,
    hint: it.hint,
    criteria: it.criteria,
    sourceQuote: it.sourceQuote,
    origin: it.origin,
  }));
}
