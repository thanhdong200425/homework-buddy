// OWNER: server-ai. Runs one AI task: the checks before Claude (CONTRACT §5), the Claude call, and
// the ai_calls row. routes.ts streams the answer to the tablet; runGrade (help.regrade) and
// runSimilarItem (the web's "Tạo câu tương tự", §16) wait for it.
import { and, eq, isNull, lt, or, sql } from "drizzle-orm";
import { GradeResult } from "../../shared/api";
import type { AiUsage, DraftItem, ErrorCode, LessonExtract, LessonExtractRaw, SimilarItem } from "../../shared/api";
import { aiCalls, lessonDrafts } from "../db/schema";
import type { Deps, Env } from "../env";
import { photoExists, signedImageUrl } from "../photos";
import { reserveAiCall } from "./budget";
import { anthropicFor, buildParams, callStructured, MESSAGES, MODEL } from "./client";
import { costMicroUsd } from "./cost";
import { ground } from "./grounding";
import { PROMPT_TEXT } from "./prompt-text";
import { englishFocusOf, SYSTEM_PROMPT } from "./prompts";
import type { PromptContext } from "./prompts";
import { GRADE_TASK, SIMILAR_ITEM_TASK, SimilarItemChecked } from "./task-defs";
import type { ExtractLessonInput, GradeInput, SimilarItemInput, TaskDef } from "./task-defs";

export type TaskOutcome<T> =
  | { ok: true; result: T; usage: import("../../shared/api").AiUsage }
  | { ok: false; code: import("../../shared/api").ErrorCode; message: string };

/** A row with ok = NULL that is younger than this is still running. Older = stale (the Worker died). */
// 5 minutes: longer than the worst SDK time (120 s timeout × 2 attempts), so a retry never starts a
// second billed call while the first one still runs.
export const RUNNING_WINDOW_MS = 5 * 60_000;

/**
 * The longest wait for one Postgres step on the AI path. After that we go on without the database.
 * Why: db/client.ts limits connect and query to 5 s each, but a hanging server can still cost about
 * 10 s (query limit + cancel). Claude can take 120 s and the tablet waits 130 s in total, so the
 * database must not use that time. The connection is usually open here (requireDevice used it),
 * so 3 s is a lot.
 */
export const DB_STEP_TIMEOUT_MS = 3_000;

/**
 * The prompt values that come from the Worker config (CONTRACT.md §19).
 * ENGLISH_FOCUS missing or not "SPEAKING" / "SKILLS" → "SKILLS".
 */
export function promptContext(env: Pick<Env, "ENGLISH_FOCUS">): PromptContext {
  return { englishFocus: englishFocusOf(env.ENGLISH_FOCUS) };
}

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
  /**
   * Run the call now. callId = our ai_calls row (ok = NULL).
   * null = the database failed before Claude: no idempotency and no ai_calls row for this call.
   */
  | { type: "ready"; callId: string | null };

/**
 * The checks before Claude, in the contract order:
 * 2. ai_calls by taskId (finished ok → cached, running → TASK_RUNNING, failed/stale → run again),
 * 3. every photo exists, 4. the budget, 5. insert/update the ai_calls row with ok = NULL.
 * (1. the zod body check is done by the caller.)
 *
 * A Postgres error or timeout never stops the task (the plan: the kids can still work when Neon is
 * down). We log a warning and skip the database steps after it. Then callId is null.
 */
export async function prepareTask<Req>(
  deps: Deps,
  def: TaskDef<Req, unknown>,
  req: Req,
  caller: TaskCaller,
): Promise<Prepared<unknown>> {
  const now = deps.now();
  let dbOk = true;
  let row: typeof aiCalls.$inferSelect | undefined;
  try {
    [row] = await withDbTimeout(() => deps.db.select().from(aiCalls).where(eq(aiCalls.taskId, caller.taskId)).limit(1));
  } catch (err) {
    warnDbStep("lookup", def.kind, caller.taskId, err);
    dbOk = false;
  }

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

  // reserveAiCall answers "ok" on a Postgres error (CONTRACT §11). After a failed lookup the answer
  // would be "ok" too, only later, so we skip it.
  if (dbOk) {
    let budget: "ok" | "exceeded" = "ok";
    try {
      budget = await withDbTimeout(() => reserveAiCall(deps));
    } catch (err) {
      // Only a timeout comes here: reserveAiCall catches its own errors.
      warnDbStep("budget", def.kind, caller.taskId, err);
      dbOk = false;
    }
    if (budget === "exceeded") return { type: "error", code: "BUDGET_EXCEEDED", message: MESSAGES.BUDGET_EXCEEDED };
  }

  // Without a lookup we do not know if a row exists, so we must not insert one (it could answer a
  // wrong TASK_RUNNING). The call runs without a row.
  if (!dbOk) return { type: "ready", callId: null };

  const fields = { deviceId: caller.deviceId, kind: def.kind, promptVersion: def.prompt, createdAt: now };
  let claimed: { id: string }[];
  try {
    if (!row) {
      // ON CONFLICT DO NOTHING: when two requests with the same taskId arrive together, only one runs.
      claimed = await withDbTimeout(() =>
        deps.db
          .insert(aiCalls)
          .values({ taskId: caller.taskId, model: MODEL, ...fields })
          .onConflictDoNothing({ target: aiCalls.taskId })
          .returning({ id: aiCalls.id }),
      );
    } else {
      // Run again in the same row. Tokens and cost are NOT reset: the failed call was billed too,
      // so the row keeps the total of every call for this taskId (the monthly budget sums this column).
      const staleBefore = new Date(now.getTime() - RUNNING_WINDOW_MS);
      const rowId = row.id;
      claimed = await withDbTimeout(() =>
        deps.db
          .update(aiCalls)
          .set({ ...fields, ok: null, errorCode: null, result: null, durationMs: null, finishedAt: null })
          .where(
            and(
              eq(aiCalls.id, rowId),
              or(eq(aiCalls.ok, false), and(isNull(aiCalls.ok), lt(aiCalls.createdAt, staleBefore))),
            ),
          )
          .returning({ id: aiCalls.id }),
      );
    }
  } catch (err) {
    warnDbStep("claim", def.kind, caller.taskId, err);
    return { type: "ready", callId: null };
  }
  const callId = claimed[0]?.id;
  if (!callId) return { type: "error", code: "TASK_RUNNING", message: MESSAGES.TASK_RUNNING };
  return { type: "ready", callId };
}

/**
 * Calls Claude for a prepared task, runs `finish`, and writes the ai_calls row.
 * Never throws: every problem becomes `{ ok: false, code }`.
 * callId null = no ai_calls row (the database failed before): nothing is saved.
 */
export async function executeTask<Req, Res, Out = Res>(
  deps: Deps,
  def: TaskDef<Req, Res>,
  req: Req,
  callId: string | null,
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
      text: def.text(PROMPT_TEXT[def.prompt], req, promptContext(deps.env)),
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
  if (callId === null) {
    return outcome.ok ? { ...outcome, usage: usageOf(model, inputTokens, outputTokens, durationMs) } : outcome;
  }
  const rowId = callId;
  try {
    const [saved] = await withDbTimeout(() =>
      deps.db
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
        .where(eq(aiCalls.id, rowId))
        .returning({
          inputTokens: aiCalls.inputTokens,
          outputTokens: aiCalls.outputTokens,
          costMicroUsd: aiCalls.costMicroUsd,
        }),
    );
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
    // The child still gets the answer. The row stays ok = NULL and becomes stale after RUNNING_WINDOW_MS.
    warnDbStep("save", def.kind, caller.taskId, err);
    if (outcome.ok) outcome = { ...outcome, usage: usageOf(model, inputTokens, outputTokens, durationMs) };
  }
  return outcome;
}

function usageOf(model: string, inputTokens: number, outputTokens: number, durationMs: number): AiUsage {
  return { inputTokens, outputTokens, costMicroUsd: costMicroUsd(MODEL, inputTokens, outputTokens), durationMs, model };
}

/** A database step that took longer than DB_STEP_TIMEOUT_MS. */
export class DbTimeoutError extends Error {
  constructor() {
    super("Database step timed out");
    this.name = "DbTimeoutError";
  }
}

/**
 * Runs one database step. It throws when the step throws or takes longer than DB_STEP_TIMEOUT_MS.
 * A slow query keeps running in the background; closeDb ends it when the request is done.
 */
export async function withDbTimeout<T>(run: () => PromiseLike<T>): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timeout = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(new DbTimeoutError()), DB_STEP_TIMEOUT_MS);
  });
  try {
    // .then(run): an error while building the query also becomes a rejection.
    return await Promise.race([Promise.resolve().then(run), timeout]);
  } finally {
    clearTimeout(timer);
  }
}

/** SQLSTATE ("53300") or a postgres.js code ("CONNECT_TIMEOUT"). Free text is never logged. */
const SAFE_CODE = /^[A-Z0-9_]{1,32}$/;

/**
 * Logs a failed database step with ids and codes only.
 * Never the error message: drizzle puts the SQL and its values (child text) into it.
 */
function warnDbStep(step: "lookup" | "budget" | "claim" | "save", kind: string, taskId: string, err: unknown): void {
  console.warn("ai_db_step_failed", step, kind, taskId, errorCode(err));
}

function errorCode(err: unknown): string {
  const codeOf = (e: unknown): string | null => {
    const code = (e as { code?: unknown } | null | undefined)?.code;
    return typeof code === "string" && SAFE_CODE.test(code) ? code : null;
  };
  if (!(err instanceof Error)) return typeof err;
  // drizzle wraps the driver error in DrizzleQueryError: the code is on `cause`.
  const code = codeOf(err) ?? codeOf(err.cause);
  return code ? `${err.name}:${code}` : err.name;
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
  // The web review needs this row, so a failure here stays INTERNAL (as before). The time limit
  // only stops a slow database from using the tablet's waiting time.
  await withDbTimeout(() =>
    deps.db
      .insert(lessonDrafts)
      .values({ lessonId: req.lessonId, ...values })
      .onConflictDoUpdate({ target: lessonDrafts.lessonId, set: values }),
  );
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

/**
 * Makes one similar item with prompt similar_item_v1 ("Tạo câu tương tự" on the web, CONTRACT.md §16).
 * - Like runGrade: deviceId null (the web), same budget, same ai_calls row and idempotency.
 *   taskId = the browser's UUID (one per click): the same taskId again gives the saved result.
 * - The texts come back trimmed. An empty question or answer is AI_BAD_RESPONSE.
 */
export async function runSimilarItem(
  deps: Deps,
  input: { taskId: string } & SimilarItemInput,
): Promise<TaskOutcome<SimilarItem>> {
  const { taskId, ...req } = input;
  const outcome = await runTask(deps, SIMILAR_ITEM_TASK, req, { taskId, deviceId: null });
  if (!outcome.ok) return outcome;
  // A cached row holds JSON from the DB: check it again (shape, trim, not empty).
  const result = SimilarItemChecked.safeParse(outcome.result);
  return result.success ? { ...outcome, result: result.data } : { ok: false, code: "AI_BAD_RESPONSE", message: MESSAGES.AI_BAD_RESPONSE };
}
