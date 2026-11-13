// OWNER: server-ai. Mounted at /api/device/ai: read, read-single, grade, extract-lesson, grade-review.
// grade-review uses prompt grade_review_similar_v1 when the body has similar: true (CONTRACT.md §16).
// SIMILAR_ITEM has no device route: the web calls runSimilarItem (web/routes.ts).
//
// Answer of a route (CONTRACT §5):
// - A check before Claude fails → the normal status code and the error envelope (400, 409, 429).
// - The same taskId finished before → 200 with the saved envelope (no Claude call).
// - Else → 200 at once with a streamed body: " " every 20 s while Claude works, then one JSON line
//   `{ ok: true, result, usage }` or `{ ok: false, code, message }`. JSON allows leading spaces.
import { Hono } from "hono";
import type { Context } from "hono";
import type { z } from "zod";
import { ExtractLessonRequest, GradeRequest, GradeReviewRequest, ReadRequest, ReadSingleRequest } from "../../shared/api";
import { depsOf } from "../deps";
import type { AppEnv } from "../env";
import { fail } from "../http/errors";
import { MESSAGES } from "./client";
import { EXTRACT_LESSON_TASK, GRADE_REVIEW_TASK, GRADE_TASK, gradeReviewTaskFor, READ_SINGLE_TASK, READ_TASK } from "./task-defs";
import type { TaskDef } from "./task-defs";
import { executeTask, finishExtractLesson, prepareTask } from "./tasks";
import type { Finish, TaskCaller, TaskOutcome } from "./tasks";

/** One space every 20 s. The tablet's read timeout is 30 s. */
export const KEEP_ALIVE_MS = 20_000;

export interface AiRoutesOptions {
  /** Tests use a few milliseconds. */
  keepAliveMs?: number;
}

interface Route<Req extends { taskId: string }, Res, Out> {
  body: z.ZodType<Req>;
  def: TaskDef<Req, Res>;
  /** Picks another def (same kind and result) from the body. Only grade-review uses it (similar: true). */
  defFor?: (req: Req) => TaskDef<Req, Res>;
  finish?: Finish<Req, Res, Out>;
}

function route<Req extends { taskId: string }, Res, Out = Res>(r: Route<Req, Res, Out>) {
  return r;
}

const ROUTES = {
  read: route({ body: ReadRequest, def: READ_TASK }),
  "read-single": route({ body: ReadSingleRequest, def: READ_SINGLE_TASK }),
  grade: route({ body: GradeRequest, def: GRADE_TASK }),
  "extract-lesson": route({ body: ExtractLessonRequest, def: EXTRACT_LESSON_TASK, finish: finishExtractLesson }),
  "grade-review": route({ body: GradeReviewRequest, def: GRADE_REVIEW_TASK, defFor: gradeReviewTaskFor }),
};

export function createAiRoutes(options: AiRoutesOptions = {}) {
  const keepAliveMs = options.keepAliveMs ?? KEEP_ALIVE_MS;
  const app = new Hono<AppEnv>();
  app.post("/read", (c) => handle(c, ROUTES.read, keepAliveMs));
  app.post("/read-single", (c) => handle(c, ROUTES["read-single"], keepAliveMs));
  app.post("/grade", (c) => handle(c, ROUTES.grade, keepAliveMs));
  app.post("/extract-lesson", (c) => handle(c, ROUTES["extract-lesson"], keepAliveMs));
  app.post("/grade-review", (c) => handle(c, ROUTES["grade-review"], keepAliveMs));
  return app;
}

export const aiRoutes = createAiRoutes();

async function handle<Req extends { taskId: string }, Res, Out>(
  c: Context<AppEnv>,
  r: Route<Req, Res, Out>,
  keepAliveMs: number,
): Promise<Response> {
  // 1. zod body
  let json: unknown;
  try {
    json = await c.req.json();
  } catch {
    return fail(c, "INVALID_BODY", MESSAGES.INVALID_BODY);
  }
  const parsed = r.body.safeParse(json);
  if (!parsed.success) return fail(c, "INVALID_BODY", MESSAGES.INVALID_BODY);
  const req = parsed.data;
  const def = r.defFor ? r.defFor(req) : r.def;

  // 2.–5. taskId, photos, budget, ai_calls row
  const deps = depsOf(c);
  const caller: TaskCaller = { taskId: req.taskId, deviceId: c.get("device")?.id ?? null };
  const prepared = await prepareTask(deps, def as TaskDef<Req, unknown>, req, caller);
  if (prepared.type === "cached") return c.json(prepared.outcome);
  if (prepared.type === "error") return fail(c, prepared.code, prepared.message);

  // From here the db is used after the handler returns: we close it ourselves (index.ts skips it).
  c.set("dbHeld", true);
  const closeDb = c.get("closeDb");
  const { readable, writable } = new TransformStream<Uint8Array, Uint8Array>();
  const writer = writable.getWriter();
  const encoder = new TextEncoder();
  // Never wait for a write: if the tablet has gone, nobody reads, and the task must still finish
  // (the result is saved for a retry with the same taskId).
  const write = (text: string) => void writer.write(encoder.encode(text)).catch(() => {});

  const work = (async () => {
    const timer = setInterval(() => write(" "), keepAliveMs);
    let outcome: TaskOutcome<unknown>;
    try {
      outcome = await executeTask(deps, def, req, prepared.callId, caller, r.finish);
    } catch (err) {
      // executeTask does not throw; this is only a safety net.
      console.error("ai_stream_failed", err instanceof Error ? err.name : typeof err);
      outcome = { ok: false, code: "INTERNAL", message: MESSAGES.INTERNAL };
    } finally {
      clearInterval(timer);
    }
    write(`${JSON.stringify(outcome)}\n`);
    void writer.close().catch(() => {});
    try {
      await closeDb();
    } catch (err) {
      console.warn("close_db_failed", err instanceof Error ? err.name : typeof err);
    }
  })();
  // Keep the Worker alive until the row is written, even when the tablet disconnects.
  try {
    c.executionCtx.waitUntil(work);
  } catch {
    // No ExecutionContext (some tests): the stream itself keeps the work going.
  }

  return c.body(readable, 200, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
  });
}
