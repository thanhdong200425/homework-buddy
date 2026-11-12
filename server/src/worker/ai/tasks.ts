// OWNER: server-ai. Runs one AI task: the checks before Claude (CONTRACT §5), the Claude call, and
// the ai_calls row. routes.ts streams the answer to the tablet; runGrade (help.regrade) waits for it.
import { and, eq, isNull, lt, or, sql } from "drizzle-orm";
import { GradeResult } from "../../shared/api";
import type { AiUsage, DraftItem, ErrorCode, LessonExtract, LessonExtractRaw } from "../../shared/api";
import { aiCalls, lessonDrafts } from "../db/schema";
import type { Deps } from "../env";
import { photoExists, signedImageUrl } from "../photos";
import { reserveAiCall } from "./budget";
import { anthropicFor, buildParams, callStructured, MESSAGES, MODEL } from "./client";
import { costMicroUsd } from "./cost";
import { ground } from "./grounding";
import { PROMPT_TEXT } from "./prompt-text";
import { SYSTEM_PROMPT } from "./prompts";
import { GRADE_TASK } from "./task-defs";
import type { ExtractLessonInput, GradeInput, TaskDef } from "./task-defs";

export type TaskOutcome<T> =
  | { ok: true; result: T; usage: import("../../shared/api").AiUsage }
  | { ok: false; code: import("../../shared/api").ErrorCode; message: string };

/** A row with ok = NULL that is younger than this is still running. Older = stale (the Worker died). */
// 5 minutes: longer than the worst SDK time (120 s timeout × 2 attempts), so a retry never starts a
// second billed call while the first one still runs.
export const RUNNING_WINDOW_MS = 5 * 60_000;

/** Who asks. taskId = the tablet's UUID, or "decision:<decisionId>" for a regrade. */
export interface TaskCaller {
  taskId: string;
  deviceId: string | null;
}

/** What happens after Claude answered well. Only extract-lesson has a step (grounding + lesson_drafts). */
export type Finish<Req, Res, Out> = (deps: Deps, req: Req, raw: Res, caller: TaskCaller) => Promise<Out>;

export type Prepared<Out> =
  /** The same taskId already finished well: answer the saved result again, no Claude call. */
  | { type: "cached"; outcome: { ok: true; result: Out; usage: AiUsage } }
  /** A check failed before Claude: answer with the normal status of the code. */
  | { type: "error"; code: ErrorCode; message: string }
  /** The ai_calls row is ours (ok = NULL). Run the call now. */
  | { type: "ready"; callId: string };

/**
 * The checks before Claude, in the contract order:
 * 2. ai_calls by taskId (finished ok → cached, running → TASK_RUNNING, failed/stale → run again),
 * 3. every photo exists, 4. the budget, 5. insert/update the ai_calls row with ok = NULL.
 * (1. the zod body check is done by the caller.)
 */
export async function prepareTask<Req>(
  deps: Deps,
  def: TaskDef<Req, unknown>,
  req: Req,
  caller: TaskCaller,
): Promise<Prepared<unknown>> {
  const now = deps.now();
  const [row] = await deps.db.select().from(aiCalls).where(eq(aiCalls.taskId, caller.taskId)).limit(1);

  if (row) {
    // One taskId is one task. Another kind means a bug on the tablet: do not mix the results.
    if (row.kind !== def.kind) return { type: "error", code: "INVALID_BODY", message: "taskId belongs to another task" };
    if (row.ok === true) {
      return {
        type: "cached",
        outcome: {
          ok: true,
          result: row.result,
          usage: {
            inputTokens: row.inputTokens,
            outputTokens: row.outputTokens,
            costMicroUsd: row.costMicroUsd,
            durationMs: row.durationMs ?? 0,
            model: row.model,
          },
        },
      };
    }
    if (row.ok === null && row.createdAt.getTime() > now.getTime() - RUNNING_WINDOW_MS) {
      return { type: "error", code: "TASK_RUNNING", message: MESSAGES.TASK_RUNNING };
    }
  }

  const ids = def.photoIds(req);
  const exists = await Promise.all(ids.map((id) => photoExists(deps.env, id)));
  if (exists.some((ok) => !ok)) return { type: "error", code: "PHOTO_MISSING", message: MESSAGES.PHOTO_MISSING };

  if ((await reserveAiCall(deps)) === "exceeded") {
    return { type: "error", code: "BUDGET_EXCEEDED", message: MESSAGES.BUDGET_EXCEEDED };
  }

  const fields = { deviceId: caller.deviceId, kind: def.kind, promptVersion: def.prompt, createdAt: now };
  let claimed: { id: string }[];
  if (!row) {
    // ON CONFLICT DO NOTHING: when two requests with the same taskId arrive together, only one runs.
    claimed = await deps.db
      .insert(aiCalls)
      .values({ taskId: caller.taskId, model: MODEL, ...fields })
      .onConflictDoNothing({ target: aiCalls.taskId })
      .returning({ id: aiCalls.id });
  } else {
    // Run again in the same row. Tokens and cost are NOT reset: the failed call was billed too,
    // so the row keeps the total of every call for this taskId (the monthly budget sums this column).
    const staleBefore = new Date(now.getTime() - RUNNING_WINDOW_MS);
    claimed = await deps.db
      .update(aiCalls)
      .set({ ...fields, ok: null, errorCode: null, result: null, durationMs: null, finishedAt: null })
      .where(
        and(
          eq(aiCalls.id, row.id),
          or(eq(aiCalls.ok, false), and(isNull(aiCalls.ok), lt(aiCalls.createdAt, staleBefore))),
        ),
      )
      .returning({ id: aiCalls.id });
  }
  const callId = claimed[0]?.id;
  if (!callId) return { type: "error", code: "TASK_RUNNING", message: MESSAGES.TASK_RUNNING };
  return { type: "ready", callId };
}

/**
 * Calls Claude for a prepared task, runs `finish`, and writes the ai_calls row.
 * Never throws: every problem becomes `{ ok: false, code }`.
 */
export async function executeTask<Req, Res, Out = Res>(
  deps: Deps,
  def: TaskDef<Req, Res>,
  req: Req,
  callId: string,
  caller: TaskCaller,
  finish?: Finish<Req, Res, Out>,
): Promise<TaskOutcome<Out>> {
  const startedAt = deps.now();
  let outcome: TaskOutcome<Out>;
  let model: string = MODEL;
  let inputTokens = 0;
  let outputTokens = 0;
  try {
    const images = await Promise.all(
      def.photoIds(req).map(async (id) => ({ type: "url" as const, url: await signedImageUrl(deps.env, id, startedAt) })),
    );
    const params = buildParams({
      system: PROMPT_TEXT[SYSTEM_PROMPT],
      images,
      text: def.text(PROMPT_TEXT[def.prompt], req),
      schema: def.schema,
      maxTokens: def.maxTokens,
    });
    const answer = await callStructured(anthropicFor(deps), params, def.result);
    inputTokens = answer.inputTokens;
    outputTokens = answer.outputTokens;
    if (answer.model) model = answer.model;
    if (answer.ok) {
      const result = finish ? await finish(deps, req, answer.result, caller) : (answer.result as unknown as Out);
      outcome = { ok: true, result, usage: usageOf(model, inputTokens, outputTokens, 0) };
    } else {
      outcome = { ok: false, code: answer.code, message: answer.message };
    }
  } catch (err) {
    // Our own problem (image URL signing, lesson_drafts write). Claude may have answered already.
    console.error("ai_task_failed", def.kind, err instanceof Error ? err.name : typeof err);
    outcome = { ok: false, code: "INTERNAL", message: MESSAGES.INTERNAL };
  }

  const finishedAt = deps.now();
  const durationMs = Math.max(0, finishedAt.getTime() - startedAt.getTime());
  // Cost with the model we asked for (always Haiku 5.5), like ClaudeClient.kt.
  const cost = costMicroUsd(MODEL, inputTokens, outputTokens);
  try {
    const [saved] = await deps.db
      .update(aiCalls)
      .set({
        model,
        inputTokens: sql`${aiCalls.inputTokens} + ${inputTokens}`,
        outputTokens: sql`${aiCalls.outputTokens} + ${outputTokens}`,
        costMicroUsd: sql`${aiCalls.costMicroUsd} + ${cost}`,
        durationMs,
        ok: outcome.ok,
        errorCode: outcome.ok ? null : outcome.code,
        result: outcome.ok ? (outcome.result as unknown) : null,
        finishedAt,
      })
      .where(eq(aiCalls.id, callId))
      .returning({
        inputTokens: aiCalls.inputTokens,
        outputTokens: aiCalls.outputTokens,
        costMicroUsd: aiCalls.costMicroUsd,
      });
    // The answer carries the row totals, so a later cached answer (same taskId) has the same usage.
    if (outcome.ok && saved) {
      outcome = {
        ...outcome,
        usage: { ...outcome.usage, ...saved, durationMs },
      };
    } else if (outcome.ok) {
      outcome = { ...outcome, usage: usageOf(model, inputTokens, outputTokens, durationMs) };
    }
  } catch (err) {
    // The child still gets the answer. The row stays ok = NULL and becomes stale after 3 minutes.
    console.error("ai_call_update_failed", def.kind, err instanceof Error ? err.name : typeof err);
    if (outcome.ok) outcome = { ...outcome, usage: usageOf(model, inputTokens, outputTokens, durationMs) };
  }
  return outcome;
}

function usageOf(model: string, inputTokens: number, outputTokens: number, durationMs: number): AiUsage {
  return { inputTokens, outputTokens, costMicroUsd: costMicroUsd(MODEL, inputTokens, outputTokens), durationMs, model };
}

/**
 * extract-lesson after Claude: grounding (max 8 items), a new UUID for each item, then the
 * lesson_drafts row of this lesson is replaced (a re-read never leaves old items behind).
 * UNREADABLE results are stored too, with no items.
 */
export async function finishExtractLesson(
  deps: Deps,
  req: ExtractLessonInput,
  raw: LessonExtractRaw,
  caller: TaskCaller,
): Promise<LessonExtract> {
  const grounded = ground(raw);
  const kept = raw.imageQuality === "UNREADABLE" ? [] : grounded.items;
  const items: DraftItem[] = kept.map((item) => ({ ...item, id: crypto.randomUUID() }));
  const extract: LessonExtract = { ...grounded, items };
  const values = {
    imageQuality: extract.imageQuality,
    subject: extract.subject,
    title: extract.title,
    sourceText: extract.sourceText,
    items: extract.items,
    taskId: caller.taskId,
    extractedAt: deps.now(),
  };
  await deps.db
    .insert(lessonDrafts)
    .values({ lessonId: req.lessonId, ...values })
    .onConflictDoUpdate({ target: lessonDrafts.lessonId, set: values });
  return extract;
}

/** Runs a whole task and waits for the result (no streaming). */
export async function runTask<Req, Res, Out = Res>(
  deps: Deps,
  def: TaskDef<Req, Res>,
  req: Req,
  caller: TaskCaller,
  finish?: Finish<Req, Res, Out>,
): Promise<TaskOutcome<Out>> {
  const prepared = await prepareTask(deps, def as TaskDef<Req, unknown>, req, caller);
  if (prepared.type === "cached") return prepared.outcome as TaskOutcome<Out>;
  if (prepared.type === "error") return { ok: false, code: prepared.code, message: prepared.message };
  return executeTask(deps, def, req, prepared.callId, caller, finish);
}

/**
 * Grades one confirmed answer with prompt grade_v1 (the same task as POST /ai/grade).
 * Used by the help.regrade decision: taskId "decision:<decisionId>", deviceId null for the web.
 * Same budget and ai_calls logging. The same taskId again gives the saved result (no second call).
 */
export async function runGrade(
  deps: Deps,
  input: { taskId: string; deviceId: string | null; grade: number; type: string; taskText: string; passageText: string; answer: string },
): Promise<TaskOutcome<GradeResult>> {
  const req: GradeInput = {
    grade: input.grade,
    type: input.type,
    taskText: input.taskText,
    passageText: input.passageText,
    answer: input.answer,
  };
  const outcome = await runTask(deps, GRADE_TASK, req, { taskId: input.taskId, deviceId: input.deviceId });
  if (!outcome.ok) return outcome;
  // A cached row holds JSON from the DB: check its shape again before the decision uses it.
  const result = GradeResult.safeParse(outcome.result);
  return result.success ? { ...outcome, result: result.data } : { ok: false, code: "AI_BAD_RESPONSE", message: MESSAGES.AI_BAD_RESPONSE };
}

