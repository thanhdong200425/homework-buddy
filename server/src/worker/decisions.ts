// OWNER: server-sync. Every decision (web and tablet) goes through applyDecision (CONTRACT.md §7):
// the parent's decisions, and reward.use (§15) and profile.look (§20) from the child on the tablet.
// - Idempotent: a decisionId that is already in change_feed gets the same answer again.
// - First wins: one conditional UPDATE per kind. 0 rows → already_decided with the winning change.
// - The change_feed row is written in the same transaction as the change. After the commit, the KV
//   key "head" gets the new seq, so the tablet's pull sees that something is new.
import { and, eq, inArray, isNull, ne, sql } from "drizzle-orm";
import type { Context } from "hono";
import {
  type Change,
  type ChangeEntry,
  type Decision,
  type DecisionAnswer,
  type DecisionItem,
  type MathItem,
  type QuestionPatch,
  type ReviewItemDto,
} from "../shared/api";
import { runGrade } from "./ai/tasks";
import { resolveFlags } from "./bot/flags";
import { isWebSource } from "./bot/source";
import type { Db } from "./db/client";
import { changeFeed, helpRequests, lessons, profiles, questions, reviewItems, reviewVariants, rewardGrants } from "./db/schema";
import { depsOf } from "./deps";
import type { AppEnv, Deps, Env } from "./env";
import { checkArithmetic, hintsFor, mathLine, withAnswer } from "./grading/arithmetic";
import { isReviewExplain } from "./help-kind";
import { fail } from "./http/errors";
import { messageFor, queueNotification } from "./notify/telegram";
import { markVariantsPending, readyVariants } from "./review/variant-store";

export type DecisionResult =
  | { kind: "applied"; answer: DecisionAnswer }
  | { kind: "already_decided"; winner: ChangeEntry }
  | { kind: "not_found" };

// Texts from ParentViewModel.kt (companion object). Keep them exactly the same.
export const KID_CORRECT = "Anh/chị đã xem: em làm đúng rồi!";
export const KID_WRONG = "Anh/chị đã xem: câu này chưa đúng.";
export const REGRADE_NOTE = "Anh/chị đã sửa chữ app đọc.";
export const CANNOT_GRADE_MESSAGE = "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.";

/** Question types that the code can grade (ParentViewModel.MATH_TYPES). */
export const MATH_TYPES: ReadonlySet<string> = new Set(["ARITHMETIC", "FILL_BLANK", "COMPARE"]);

/** Leitner box of a new card (ReviewScheduler.FIRST_BOX). */
const FIRST_BOX = 1;
/** RoomLessonRepository.CREATED_ORDER_STEP: room for 1000 items per lesson in the same millisecond. */
const CREATED_ORDER_STEP = 1000;

/** KV key with the newest change_feed seq. */
export const HEAD_KEY = "head";
/**
 * KV key with the seq of the newest PIN_SET row that still has salt + hash. pull uses it to clear
 * them even when nothing new is in the feed (CONTRACT.md §8.3).
 */
export const PIN_FLAG_KEY = "pin_redact";

/**
 * Advisory lock for change_feed writes, held until the commit.
 * Why: seq comes from a sequence when the row is inserted, not at commit. Without the lock, seq 8 could
 * commit before seq 7. A pull in between would move the cursor to 8, and the tablet would never get 7.
 */
const FEED_LOCK = 7_340_001;

type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];
type QuestionRow = typeof questions.$inferSelect;

/** A decision that is not valid after trimming (for example only spaces). Routes answer 400. */
export class InvalidDecisionError extends Error {
  override name = "InvalidDecisionError";
}

/**
 * Trims the texts like ParentViewModel does before it saves anything, so the web and the tablet
 * give the same result. null = nothing valid is left (for example a nickname of only spaces).
 * - lesson.approve: like onApproveLesson: trim title and item texts, drop items without question or answer.
 * - help.wrong / help.resolve_page: note.trim(). help.regrade: answer.trim(). profile.update: nickname.trim().
 * - help.explain (CONTRACT.md §16): WRITTEN needs a note after trim. IN_PERSON always stores "".
 */
export function normalizeDecision(d: Decision): Decision | null {
  switch (d.kind) {
    case "lesson.approve": {
      const items = d.items
        .map((it) => ({
          ...it,
          question: it.question.trim(),
          answer: it.answer.trim(),
          hint: it.hint.trim(),
          criteria: it.criteria.trim(),
          sourceQuote: it.sourceQuote.trim(),
        }))
        .filter((it) => it.question !== "" && it.answer !== "");
      return items.length === 0 ? null : { ...d, title: d.title.trim(), items };
    }
    case "help.wrong":
    case "help.resolve_page":
      return { ...d, note: d.note.trim() };
    case "help.regrade": {
      const answer = d.answer.trim();
      return answer === "" ? null : { ...d, answer };
    }
    case "help.explain": {
      if (d.mode === "IN_PERSON") return { ...d, note: "" };
      const note = d.note.trim();
      return note === "" ? null : { ...d, note };
    }
    case "profile.update": {
      const nickname = d.nickname.trim();
      return nickname === "" ? null : { ...d, nickname };
    }
    default:
      return d;
  }
}

/** Applies one decision for the web ("web" or "web-bot") or a tablet (device id). First decision wins. */
export async function applyDecision(deps: Deps, decision: Decision, source: string): Promise<DecisionResult> {
  const d = normalizeDecision(decision);
  if (d === null) throw new InvalidDecisionError("invalid decision");

  const done = await feedEntry(deps.db, d.decisionId);
  if (done) {
    // A retry of reward.use: the first call may have stopped after the commit, before the message.
    // The notifications row is unique per grant, so this never sends a second message.
    if (d.kind === "reward.use") await notifyRewardUsed(deps, d.grantId);
    return applied(done);
  }

  switch (d.kind) {
    case "lesson.approve":
      return approveLesson(deps, d, source);
    case "lesson.reject":
      return rejectLesson(deps, d, source);
    case "help.correct":
    case "help.wrong":
    case "help.regrade":
    case "help.resolve_page":
    case "help.explain":
      return decideHelp(deps, d, source);
    case "profile.update":
      return updateProfile(deps, d, source);
    case "profile.look":
      return setProfileLook(deps, d, source);
    case "pin.set":
      return setPin(deps, d, source);
    case "reward.use":
      return useReward(deps, d, source);
    case "review.manage":
      return manageReviewItem(deps, d, source);
    case "variant.decide":
      return decideVariant(deps, d, source);
  }
}

async function manageReviewItem(deps: Deps, d: Extract<Decision, { kind: "review.manage" }>, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const result = await deps.db.transaction(async (tx) => {
    const [item] = await tx.select({
      retired: reviewItems.retired,
      skipRevision: reviewItems.skipRevision,
      skippedRevision: reviewItems.skippedRevision,
      retiredByParent: reviewItems.retiredByParent,
    }).from(reviewItems)
      .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .where(and(eq(reviewItems.id, d.itemId), eq(lessons.id, d.lessonId), eq(lessons.status, "READY")))
      .for("update", { of: reviewItems });
    if (!item) return null;
    // A retry that waited for the row lock sees the first transaction's feed entry.
    const replay = await feedEntry(tx, d.decisionId);
    if (replay) return { entry: replay, replayed: true };
    const retired = item.retired || d.action === "RETIRE";
    // CONTRACT.md §18: a RETIRE from the web marks the item, so it never comes back as a bonus card.
    // A RETIRE on an item that the schedule retired already changes nothing (applied = false).
    const retiredByParent = item.retiredByParent || (d.action === "RETIRE" && !item.retired);
    const skipRevision = !retired && d.action === "SKIP_NEXT" && item.skipRevision === item.skippedRevision
      ? item.skipRevision + 1
      : item.skipRevision;
    // Already retired, or a skip is already pending: write nothing, so the tablet's pull keeps its
    // KV fast path (no Postgres query for a change that changes nothing).
    if (retired === item.retired && skipRevision === item.skipRevision) return { entry: null, replayed: false };
    await tx.update(reviewItems).set({ retired, skipRevision, retiredByParent, updatedAt: now }).where(eq(reviewItems.id, d.itemId));
    const entry = await writeFeed(tx, {
      decisionId: d.decisionId,
      targetId: d.itemId,
      source,
      now,
      change: { kind: "REVIEW_ITEM_MANAGED", queue: { itemId: d.itemId, ...item, retired, skipRevision, retiredByParent } },
    });
    return { entry, replayed: false };
  });
  if (!result) return { kind: "not_found" };
  // Nothing changed: applied = false, no feed row. The web page loads the item again.
  if (result.entry === null) return { kind: "applied", answer: { applied: false, change: null, message: null } };
  if (!result.replayed) await publishHead(deps.env, result.entry.seq);
  return applied(result.entry);
}

/**
 * variant.decide (CONTRACT.md §18, web only): a PENDING variant becomes READY (APPROVE) or REJECTED (REJECT).
 * - Only from PENDING. A variant that is not PENDING any more changes nothing: applied = false, no feed row.
 * - The feed row REVIEW_VARIANTS_CHANGED carries all READY variants of the item (also after a REJECT, so the
 *   decision has its row for idempotency; the tablet then stores the same list again).
 * - REJECT sets the KV flag: the cron makes a new variant instead.
 */
async function decideVariant(deps: Deps, d: Extract<Decision, { kind: "variant.decide" }>, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const status = d.action === "APPROVE" ? "READY" : "REJECTED";
  const result = await deps.db.transaction(async (tx) => {
    const [variant] = await tx
      .select({ itemId: reviewVariants.itemId, status: reviewVariants.status })
      .from(reviewVariants)
      .where(eq(reviewVariants.id, d.variantId))
      .for("update");
    if (!variant) return null;
    // A retry that waited for the row lock sees the first transaction's feed entry.
    const replay = await feedEntry(tx, d.decisionId);
    if (replay) return { entry: replay, replayed: true };
    if (variant.status !== "PENDING") return { entry: null, replayed: false };
    await tx
      .update(reviewVariants)
      .set({ status, decidedAt: now, decidedBy: source })
      .where(eq(reviewVariants.id, d.variantId));
    await resolveFlags(tx, "VARIANT", d.variantId, source, now);
    const variants = await readyVariants(tx, variant.itemId);
    const entry = await writeFeed(tx, {
      decisionId: d.decisionId,
      targetId: variant.itemId,
      source,
      now,
      change: { kind: "REVIEW_VARIANTS_CHANGED", itemId: variant.itemId, variants },
    });
    return { entry, replayed: false };
  });
  if (!result) return { kind: "not_found" };
  if (result.entry === null) return { kind: "applied", answer: { applied: false, change: null, message: null } };
  if (!result.replayed) {
    await publishHead(deps.env, result.entry.seq);
    if (d.action === "REJECT") await markVariantsPending(deps.env);
  }
  return applied(result.entry);
}

/**
 * The HTTP answer for a decision: 200 DecisionAnswer, 409 AlreadyDecidedBody, 404, or 400.
 * [onApplied] runs when the decision changed something (also for a replay of it), before the answer.
 */
export async function answerDecision(
  c: Context<AppEnv>,
  decision: Decision,
  source: string,
  onApplied?: (answer: DecisionAnswer) => Promise<void>,
) {
  if (normalizeDecision(decision) === null) return fail(c, "INVALID_BODY", "Empty text after trim");
  const result = await applyDecision(depsOf(c), decision, source);
  switch (result.kind) {
    case "applied":
      if (onApplied && result.answer.applied) await onApplied(result.answer);
      return c.json(result.answer, 200);
    case "already_decided":
      return fail(c, "ALREADY_DECIDED", "Already decided", { winner: result.winner });
    case "not_found":
      return fail(c, "NOT_FOUND", "Not found");
  }
}

// ---------------------------------------------------------------------------------------------
// Lessons
// ---------------------------------------------------------------------------------------------

type ApproveDecision = Extract<Decision, { kind: "lesson.approve" }>;
type RejectDecision = Extract<Decision, { kind: "lesson.reject" }>;

/** Copy of RoomLessonRepository.approve: new items in box 1, no due date, growing createdOrder. */
async function approveLesson(deps: Deps, d: ApproveDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const reviewedAt = now.getTime();
  const entry = await deps.db.transaction(async (tx) => {
    const [lesson] = await tx
      .update(lessons)
      .set({ status: "READY", title: d.title, subject: d.subject, reviewedAt: now, decisionId: d.decisionId, decidedBy: source })
      .where(and(eq(lessons.id, d.lessonId), eq(lessons.status, "PENDING_REVIEW")))
      .returning({ profileId: lessons.profileId });
    if (!lesson) return null;
    await resolveFlags(tx, "LESSON", d.lessonId, source, now);

    const ids = await itemIds(tx, d.lessonId, d.items);
    const roots = similarRoots(d.items, ids);
    const items: ReviewItemDto[] = d.items.map((item, index) => ({
      id: ids[index] as string,
      lessonId: d.lessonId,
      profileId: lesson.profileId,
      position: index,
      question: item.question,
      answer: item.answer,
      hint: item.hint,
      criteria: item.criteria,
      sourceQuote: item.sourceQuote,
      origin: item.origin,
      box: FIRST_BOX,
      dueDate: null,
      lastResultCorrect: null,
      createdOrder: reviewedAt * CREATED_ORDER_STEP + index,
      similarOf: roots[index] ?? null,
    }));
    await tx.delete(reviewItems).where(eq(reviewItems.lessonId, d.lessonId));
    await tx.insert(reviewItems).values(
      items.map((it) => ({
        id: it.id,
        lessonId: it.lessonId,
        profileId: it.profileId,
        position: it.position,
        question: it.question,
        answer: it.answer,
        hint: it.hint,
        criteria: it.criteria,
        sourceQuote: it.sourceQuote,
        origin: it.origin,
        box: it.box,
        dueDate: null,
        lastResultCorrect: null,
        createdOrder: it.createdOrder,
        similarOf: it.similarOf ?? null,
        updatedAt: now,
      })),
    );
    const change: Change = {
      kind: "LESSON_DECIDED",
      lessonId: d.lessonId,
      status: "READY",
      title: d.title,
      subject: d.subject,
      reviewedAt,
      items,
    };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.lessonId, source, change, now });
  });
  if (!entry) return lostLesson(deps.db, d.lessonId, d.decisionId);
  await publishHead(deps.env, entry.seq);
  // The cron makes variants for the new items (CONTRACT.md §18).
  await markVariantsPending(deps.env);
  return applied(entry);
}

/**
 * Item ids: the DraftItem id when the web or tablet sent one, else a new UUID.
 * A repeated id, or an id that another lesson already uses, gets a new UUID.
 * Why: review_items.id is the primary key; a clash would fail the whole decision.
 */
async function itemIds(tx: Tx, lessonId: string, items: DecisionItem[]): Promise<string[]> {
  const wanted = items.map((it) => it.id).filter((v): v is string => v !== undefined && v !== "");
  const taken = new Set<string>();
  if (wanted.length > 0) {
    const used = await tx
      .select({ id: reviewItems.id })
      .from(reviewItems)
      .where(and(inArray(reviewItems.id, wanted), ne(reviewItems.lessonId, lessonId)));
    for (const row of used) taken.add(row.id);
  }
  return items.map((it) => {
    const id = it.id && !taken.has(it.id) ? it.id : crypto.randomUUID();
    taken.add(id);
    return id;
  });
}

/**
 * similar_of of each item (CONTRACT.md §16.3), in the order of [items]. [ids] = the final ids (itemIds).
 * - Only SIMILAR items get a value. similarOf = the `id` of another item in the same list.
 * - That item is not SIMILAR → its final id. It is SIMILAR → its own root (one group per root).
 * - Not found, the item itself, or a loop of SIMILAR items → null (the item stays SIMILAR, no group).
 * - The final id, not the sent one: itemIds can give the root a new UUID (an id clash).
 * - Two items with the same id: the first one counts (itemIds keeps the id only for it).
 */
export function similarRoots(items: DecisionItem[], ids: string[]): (string | null)[] {
  const indexOf = new Map<string, number>();
  items.forEach((it, i) => {
    if (it.id !== undefined && it.id !== "" && !indexOf.has(it.id)) indexOf.set(it.id, i);
  });
  /** Index of the root of item [i], or null. */
  const rootIndex = (i: number, seen: Set<number>): number | null => {
    const item = items[i] as DecisionItem;
    if (item.origin !== "SIMILAR") return i;
    if (seen.has(i)) return null; // a loop: A → B → A
    seen.add(i);
    const target = item.similarOf === undefined ? undefined : indexOf.get(item.similarOf);
    if (target === undefined || target === i) return null;
    return rootIndex(target, seen);
  };
  return items.map((item, i) => {
    if (item.origin !== "SIMILAR") return null;
    const root = rootIndex(i, new Set());
    return root === null ? null : (ids[root] ?? null);
  });
}

async function rejectLesson(deps: Deps, d: RejectDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const entry = await deps.db.transaction(async (tx) => {
    const [lesson] = await tx
      .update(lessons)
      .set({ status: "REJECTED", reviewedAt: now, decisionId: d.decisionId, decidedBy: source })
      .where(and(eq(lessons.id, d.lessonId), eq(lessons.status, "PENDING_REVIEW")))
      .returning({ title: lessons.title, subject: lessons.subject });
    if (!lesson) return null;
    await resolveFlags(tx, "LESSON", d.lessonId, source, now);
    const change: Change = {
      kind: "LESSON_DECIDED",
      lessonId: d.lessonId,
      status: "REJECTED",
      title: lesson.title,
      subject: lesson.subject as Extract<Change, { kind: "LESSON_DECIDED" }>["subject"],
      reviewedAt: now.getTime(),
      items: [],
    };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.lessonId, source, change, now });
  });
  if (!entry) return lostLesson(deps.db, d.lessonId, d.decisionId);
  await publishHead(deps.env, entry.seq);
  return applied(entry);
}

/** The conditional UPDATE changed nothing: unknown lesson, a retry, or another decision won. */
async function lostLesson(db: Db, lessonId: string, decisionId: string): Promise<DecisionResult> {
  const [row] = await db.select({ decisionId: lessons.decisionId }).from(lessons).where(eq(lessons.id, lessonId));
  return lost(db, row, decisionId);
}

// ---------------------------------------------------------------------------------------------
// Help requests
// ---------------------------------------------------------------------------------------------

type HelpDecision = Extract<
  Decision,
  { kind: "help.correct" | "help.wrong" | "help.regrade" | "help.resolve_page" | "help.explain" }
>;

type HelpOutcome = { verdict: "CORRECT" | "INCORRECT" | null; patch: QuestionPatch | null; note: string };

async function decideHelp(deps: Deps, d: HelpDecision, source: string): Promise<DecisionResult> {
  const [found] = await deps.db
    .select({ help: helpRequests, question: questions, grade: profiles.grade })
    .from(helpRequests)
    .innerJoin(profiles, eq(profiles.id, helpRequests.profileId))
    .leftJoin(questions, eq(questions.id, helpRequests.questionId))
    .where(eq(helpRequests.id, d.helpId));
  if (!found) return { kind: "not_found" };
  // The wrong kind for this request is not_found, also when it is decided already (§16.3).
  if ((d.kind === "help.explain") !== isReviewExplain(found.help)) return { kind: "not_found" };
  // Already decided (or a retry): answer before any AI call.
  if (found.help.status !== "OPEN") return lost(deps.db, found.help, d.decisionId);

  const pageLevel = d.kind === "help.resolve_page";
  // resolve_page for a request without a question row (none, or the tablet replaced it on a re-read);
  // the others need the question row. help.explain needs no question.
  if (d.kind !== "help.explain" && (pageLevel ? found.question !== null : found.question === null)) {
    return { kind: "not_found" };
  }

  let outcome: HelpOutcome;
  if (d.kind === "help.explain") {
    // The note is already trimmed (WRITTEN) or "" (IN_PERSON) by normalizeDecision. No verdict, no patch.
    outcome = { verdict: null, patch: null, note: d.note };
  } else if (d.kind === "help.resolve_page") {
    outcome = { verdict: null, patch: null, note: d.note };
  } else {
    const question = found.question as QuestionRow;
    if (d.kind === "help.correct") {
      outcome = {
        verdict: "CORRECT",
        patch: { status: "CORRECT", outcome: "BY_PARENT", hints: [], messageForKid: KID_CORRECT },
        note: "",
      };
    } else if (d.kind === "help.wrong") {
      // onMarkWrong keeps the question's hints and shows the note (or the fixed text) to the child.
      outcome = {
        verdict: "INCORRECT",
        patch: { status: "INCORRECT", outcome: null, hints: stringsOf(question.hints), messageForKid: d.note || KID_WRONG },
        note: d.note,
      };
    } else {
      const patch = await regradePatch(deps, d, question, found.grade, source);
      if (patch === null) return { kind: "applied", answer: { applied: false, change: null, message: CANNOT_GRADE_MESSAGE } };
      outcome = { verdict: patch.status, patch, note: REGRADE_NOTE };
    }
  }

  const now = deps.now();
  const entry = await deps.db.transaction(async (tx) => {
    const [row] = await tx
      .update(helpRequests)
      .set({
        status: "RESOLVED",
        verdict: outcome.verdict,
        questionPatch: outcome.patch,
        note: outcome.note,
        decisionId: d.decisionId,
        decidedBy: source,
        resolvedAt: now,
      })
      .where(
        and(
          eq(helpRequests.id, d.helpId),
          eq(helpRequests.status, "OPEN"),
          // The question must still be the one we graded (a re-read on the tablet can change it).
          found.help.questionId === null ? isNull(helpRequests.questionId) : eq(helpRequests.questionId, found.help.questionId),
        ),
      )
      .returning({ questionId: helpRequests.questionId });
    if (!row) return null;
    const change: Change = {
      kind: "HELP_RESOLVED",
      helpId: d.helpId,
      // REVIEW_EXPLAIN has no question (§16.2).
      questionId: d.kind === "help.explain" ? null : row.questionId,
      note: outcome.note,
      resolvedAt: now.getTime(),
      questionPatch: outcome.patch,
    };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.helpId, source, change, now });
  });
  if (!entry) {
    const [row] = await deps.db
      .select({ decisionId: helpRequests.decisionId })
      .from(helpRequests)
      .where(eq(helpRequests.id, d.helpId));
    return lost(deps.db, row, d.decisionId);
  }
  await publishHead(deps.env, entry.seq);
  return applied(entry);
}

/**
 * Port of ParentViewModel.regrade: math types put the typed answer in the blank and the code grades it.
 * The AI grades only what the code cannot. null = still cannot grade (nothing is written).
 */
async function regradePatch(
  deps: Deps,
  d: Extract<Decision, { kind: "help.regrade" }>,
  question: QuestionRow,
  grade: number,
  source: string,
): Promise<QuestionPatch | null> {
  const typed = d.answer; // already trimmed by normalizeDecision
  const type = question.type;
  const item = MATH_TYPES.has(type)
    ? withAnswer(((question.confirmedMath ?? question.math) as MathItem), type, typed)
    : null;
  const answer = item ? mathLine(item, type) : typed;
  if (item) {
    const verdict = checkArithmetic(item, type);
    if (verdict.kind === "CORRECT") return graded(answer, item, true, KID_CORRECT, []);
    if (verdict.kind === "INCORRECT") return graded(answer, item, false, KID_WRONG, hintsFor(item, type));
    // CANNOT_PARSE: the AI grades it below.
  }
  let out: Awaited<ReturnType<typeof runGrade>>;
  try {
    out = await runGrade(deps, {
      taskId: `decision:${d.decisionId}`,
      deviceId: isWebSource(source) ? null : source,
      grade,
      type,
      taskText: question.taskText,
      passageText: question.passageText,
      answer,
    });
  } catch (err) {
    console.error("regrade_failed", errorName(err));
    return null;
  }
  if (!out.ok) {
    console.warn("regrade_ai_error", out.code);
    return null;
  }
  const result = out.result;
  if (result.verdict === "CORRECT") {
    return graded(answer, item, true, ifBlank(result.messageForKid, KID_CORRECT), []);
  }
  if (result.verdict === "INCORRECT") {
    const hints = result.hints.length > 0 ? result.hints : stringsOf(question.hints);
    return graded(answer, item, false, ifBlank(result.messageForKid, KID_WRONG), hints);
  }
  return null; // CANNOT_GRADE
}

/** Port of CheckQuestion.graded. No confirmedMath in the patch = the tablet keeps its value. */
function graded(answer: string, math: MathItem | null, correct: boolean, message: string, hints: string[]): QuestionPatch {
  return {
    status: correct ? "CORRECT" : "INCORRECT",
    outcome: correct ? "BY_PARENT" : null,
    confirmedAnswer: answer,
    ...(math ? { confirmedMath: math } : {}),
    messageForKid: message,
    hints: correct ? [] : hints,
  };
}

// ---------------------------------------------------------------------------------------------
// Profile and PIN
// ---------------------------------------------------------------------------------------------

type ProfileDecision = Extract<Decision, { kind: "profile.update" }>;
type ProfileLookDecision = Extract<Decision, { kind: "profile.look" }>;
type PinDecision = Extract<Decision, { kind: "pin.set" }>;

/** No first-wins: the last edit wins. */
async function updateProfile(deps: Deps, d: ProfileDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const entry = await deps.db.transaction(async (tx) => {
    const [row] = await tx
      .update(profiles)
      .set({ nickname: d.nickname, grade: d.grade, updatedAt: now })
      .where(eq(profiles.id, d.profileId))
      .returning({ id: profiles.id });
    if (!row) return null;
    const change: Change = { kind: "PROFILE_UPDATED", profileId: d.profileId, nickname: d.nickname, grade: d.grade };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.profileId, source, change, now });
  });
  if (!entry) return { kind: "not_found" };
  await publishHead(deps.env, entry.seq);
  return applied(entry);
}

/**
 * The child's friend and color (CONTRACT.md §20). No first-wins: the last choice wins.
 * It writes only animal + color, so it never resets a nickname edit from the web.
 */
async function setProfileLook(deps: Deps, d: ProfileLookDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const entry = await deps.db.transaction(async (tx) => {
    const [row] = await tx
      .update(profiles)
      .set({ animal: d.animal, color: d.color, updatedAt: now })
      .where(eq(profiles.id, d.profileId))
      .returning({ id: profiles.id });
    if (!row) return null;
    const change: Change = { kind: "PROFILE_LOOK_SET", profileId: d.profileId, animal: d.animal, color: d.color };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.profileId, source, change, now });
  });
  if (!entry) return { kind: "not_found" };
  await publishHead(deps.env, entry.seq);
  return applied(entry);
}

/** Only the feed row: the tablet keeps the PIN. salt + hash are cleared after the tablet pulled them. */
async function setPin(deps: Deps, d: PinDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const change: Change = { kind: "PIN_SET", salt: d.salt, hash: d.hash, iterations: d.iterations };
  const entry = await deps.db.transaction((tx) =>
    writeFeed(tx, { decisionId: d.decisionId, targetId: "pin", source, change, now }),
  );
  await publishHead(deps.env, entry.seq);
  await kvPut(deps.env, PIN_FLAG_KEY, String(entry.seq));
  return applied(entry);
}

// ---------------------------------------------------------------------------------------------
// Rewards (CONTRACT.md §15)
// ---------------------------------------------------------------------------------------------

type RewardUseDecision = Extract<Decision, { kind: "reward.use" }>;

/** The child uses an earned reward. First use wins; there is no undo. */
async function useReward(deps: Deps, d: RewardUseDecision, source: string): Promise<DecisionResult> {
  const now = deps.now();
  const entry = await deps.db.transaction(async (tx) => {
    const [row] = await tx
      .update(rewardGrants)
      .set({ usedAt: now, usedBy: source, decisionId: d.decisionId })
      .where(and(eq(rewardGrants.id, d.grantId), isNull(rewardGrants.usedAt)))
      .returning({ id: rewardGrants.id });
    if (!row) return null;
    const change: Change = { kind: "REWARD_USED", grantId: d.grantId, usedAt: now.getTime() };
    return writeFeed(tx, { decisionId: d.decisionId, targetId: d.grantId, source, change, now });
  });
  if (!entry) {
    const [row] = await deps.db
      .select({ decisionId: rewardGrants.decisionId })
      .from(rewardGrants)
      .where(eq(rewardGrants.id, d.grantId));
    const result = await lost(deps.db, row, d.decisionId);
    // Our own decision won in a race with its retry: make sure the message is queued (still only one).
    if (result.kind === "applied") await notifyRewardUsed(deps, d.grantId);
    return result;
  }
  await publishHead(deps.env, entry.seq);
  await notifyRewardUsed(deps, d.grantId);
  return applied(entry);
}

/**
 * One Telegram message for the parent (unique per kind + grant). The decision is saved already,
 * so an error here is only logged: the error name and the grant id, never the title.
 */
async function notifyRewardUsed(deps: Deps, grantId: string): Promise<void> {
  const n = { kind: "REWARD_USED" as const, targetId: grantId };
  try {
    const text = await messageFor(deps, n);
    if (text !== null) await queueNotification(deps, { ...n, text });
  } catch (err) {
    console.error("notify_failed", n.kind, grantId, errorName(err));
  }
}

// ---------------------------------------------------------------------------------------------
// change_feed and KV
// ---------------------------------------------------------------------------------------------

function applied(entry: ChangeEntry): DecisionResult {
  return { kind: "applied", answer: { applied: true, change: entry, message: null } };
}

/** The change_feed row of a decision, or null. */
export async function feedEntry(db: Db | Tx, decisionId: string): Promise<ChangeEntry | null> {
  const [row] = await db
    .select({ seq: changeFeed.seq, decisionId: changeFeed.decisionId, payload: changeFeed.payload })
    .from(changeFeed)
    .where(eq(changeFeed.decisionId, decisionId));
  return row ? { seq: row.seq, decisionId: row.decisionId, change: row.payload as Change } : null;
}

/**
 * The target was not changed. [target] = its row (decision_id), undefined when unknown.
 * - Our own decisionId on the target: a retry that raced with the first call → applied.
 * - Another decision: already_decided with its change_feed row.
 * - No decision row (for example a lesson approved on the tablet before v2): not_found.
 */
async function lost(db: Db, target: { decisionId: string | null } | undefined, decisionId: string): Promise<DecisionResult> {
  if (!target || target.decisionId === null) return { kind: "not_found" };
  const entry = await feedEntry(db, target.decisionId);
  if (!entry) return { kind: "not_found" };
  return target.decisionId === decisionId ? applied(entry) : { kind: "already_decided", winner: entry };
}

/**
 * Writes one change_feed row inside [tx]. Holds the feed lock until the commit (see FEED_LOCK).
 * Also used by rewards/grants.ts for REWARD_EARNED (source "server").
 */
export async function writeFeed(
  tx: Tx,
  f: { decisionId: string; targetId: string; source: string; change: Change; now: Date },
): Promise<ChangeEntry> {
  await tx.execute(sql`SELECT pg_advisory_xact_lock(${FEED_LOCK}::bigint)`);
  const [row] = await tx
    .insert(changeFeed)
    .values({
      decisionId: f.decisionId,
      kind: f.change.kind,
      targetId: f.targetId,
      source: f.source,
      payload: f.change,
      createdAt: f.now,
    })
    .onConflictDoNothing({ target: changeFeed.decisionId })
    .returning({ seq: changeFeed.seq });
  if (row) return { seq: row.seq, decisionId: f.decisionId, change: f.change };
  // The same decisionId was written at the same moment by a retry (profile.update / profile.look / pin.set only).
  const existing = await feedEntry(tx, f.decisionId);
  if (!existing) throw new Error("change_feed insert failed");
  return existing;
}

/**
 * KV head = seq after the commit. A KV error must not fail a decision that is already saved:
 * then we try to delete the key, because a missing head makes pull read Postgres (always correct).
 */
export async function publishHead(env: Env, seq: number): Promise<void> {
  try {
    await env.HB_KV.put(HEAD_KEY, String(seq));
  } catch (err) {
    console.error("kv_head_failed", errorName(err), seq);
    try {
      await env.HB_KV.delete(HEAD_KEY);
    } catch {
      // Nothing more we can do. The next decision writes head again.
    }
  }
}

async function kvPut(env: Env, key: string, value: string): Promise<void> {
  try {
    await env.HB_KV.put(key, value);
  } catch (err) {
    console.error("kv_put_failed", key, errorName(err));
  }
}

// ---------------------------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------------------------

/** Kotlin String.ifBlank. */
function ifBlank(value: string, fallback: string): string {
  return value.trim() === "" ? fallback : value;
}

function stringsOf(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((v): v is string => typeof v === "string") : [];
}

export function errorName(err: unknown): string {
  return err instanceof Error ? err.name : typeof err;
}

