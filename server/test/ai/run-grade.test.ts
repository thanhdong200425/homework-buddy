// runGrade: the grade task for the help.regrade decision (no HTTP, no streaming).
import type Anthropic from "@anthropic-ai/sdk";
import type { PGlite } from "@electric-sql/pglite";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { reserveAiCall } from "../../src/worker/ai/budget";
import { DB_STEP_TIMEOUT_MS, runGrade } from "../../src/worker/ai/tasks";
import type { Db } from "../../src/worker/db/client";
import { aiCalls } from "../../src/worker/db/schema";
import type { Deps } from "../../src/worker/env";
import { createTestDb } from "../helpers/db";
import { fakeEnv } from "../helpers/fakes";
import { fakeAnthropic, GRADE_RESULT, message } from "./fake-anthropic";

vi.mock("../../src/worker/photos", () => ({
  photoExists: vi.fn(async () => true),
  signedImageUrl: vi.fn(async () => "https://unused"),
}));
vi.mock("../../src/worker/ai/budget", () => ({ reserveAiCall: vi.fn(async () => "ok") }));

let db: Db;
let pg: PGlite;

beforeAll(async () => {
  ({ db, client: pg } = await createTestDb());
}, 60_000);

beforeEach(async () => {
  await pg.exec("DELETE FROM ai_calls;");
  vi.mocked(reserveAiCall).mockReset().mockResolvedValue("ok");
});

const deps = (anthropic: Anthropic): Deps => ({ db, env: fakeEnv(), now: () => new Date(), waitUntil: () => {}, anthropic });
const input = (taskId = `decision:${crypto.randomUUID()}`) => ({
  taskId,
  deviceId: null,
  grade: 4,
  type: "READING",
  taskText: "Vì sao lá bàng đỏ?",
  passageText: "Mùa thu, lá bàng chuyển sang màu đỏ.",
  answer: "vì mùa thu",
});

describe("runGrade", () => {
  it("grades with grade_v1 and logs one ai_calls row (deviceId null for the web)", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT, { inputTokens: 2000, outputTokens: 400 }));
    const req = input();

    const outcome = await runGrade(deps(fake.client), req);

    expect(outcome).toEqual({
      ok: true,
      result: GRADE_RESULT,
      usage: { inputTokens: 2000, outputTokens: 400, costMicroUsd: 400, durationMs: expect.any(Number), model: "claude-haiku-5-5" },
    });
    const { params } = fake.calls[0]!;
    expect(params.max_tokens).toBe(4_000);
    const text = (params.messages[0]!.content as { type: string; text: string }[])[0]!;
    expect(text.type).toBe("text");
    expect(text.text).toContain("- Loại câu: READING");
    expect(text.text).toContain("- Câu trả lời của em: vì mùa thu");
    const all = await db.select().from(aiCalls);
    expect(all).toHaveLength(1);
    expect(all[0]).toMatchObject({ taskId: req.taskId, deviceId: null, kind: "GRADE", promptVersion: "grade_v1", ok: true, costMicroUsd: 400 });
  });

  it("stores the device id when the tablet made the decision", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const deviceId = crypto.randomUUID();

    await runGrade(deps(fake.client), { ...input(), deviceId });

    expect((await db.select().from(aiCalls))[0]!.deviceId).toBe(deviceId);
  });

  it("uses the budget: exceeded → BUDGET_EXCEEDED and no call", async () => {
    vi.mocked(reserveAiCall).mockResolvedValue("exceeded");
    const fake = fakeAnthropic(() => message(GRADE_RESULT));

    const outcome = await runGrade(deps(fake.client), input());

    expect(outcome).toEqual({ ok: false, code: "BUDGET_EXCEEDED", message: expect.any(String) });
    expect(fake.calls).toHaveLength(0);
  });

  it("the same decision taskId again → the saved result, no second call", async () => {
    const fake = fakeAnthropic(() => message({ ...GRADE_RESULT, verdict: "CANNOT_GRADE", hints: [], cannotGradeReason: "Không rõ" }));
    const req = input();

    const first = await runGrade(deps(fake.client), req);
    const second = await runGrade(deps(fake.client), req);

    expect(fake.calls).toHaveLength(1);
    expect(second).toEqual(first);
    expect(second).toMatchObject({ ok: true, result: { verdict: "CANNOT_GRADE" } });
  });

  it("an AI error comes back as a code (never throws)", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT, { stopReason: "max_tokens" }));

    const outcome = await runGrade(deps(fake.client), input());

    expect(outcome).toEqual({ ok: false, code: "AI_TRUNCATED", message: expect.any(String) });
    expect((await db.select().from(aiCalls))[0]).toMatchObject({ ok: false, errorCode: "AI_TRUNCATED" });
  });
});

describe("runGrade with a database that does not answer", () => {
  /** Every query waits forever (a network that went silent). Builder calls return the same object. */
  function hangingDb(): Db {
    const never: unknown = new Proxy(() => {}, {
      get: (_target, prop) => (prop === "then" ? () => {} : () => never),
      apply: () => never,
    });
    return never as Db;
  }

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("waits at most DB_STEP_TIMEOUT_MS once, then calls Claude and returns the result", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const slow: Deps = { db: hangingDb(), env: fakeEnv(), now: () => new Date(), waitUntil: () => {}, anthropic: fake.client };
    const req = input();

    const pending = runGrade(slow, req);
    await vi.advanceTimersByTimeAsync(DB_STEP_TIMEOUT_MS);
    // No second wait: after the lookup timed out, the budget, the insert and the save are skipped.
    // If the code waited again, this await would never finish and the test would time out.
    const outcome = await pending;

    expect(outcome).toMatchObject({ ok: true, result: GRADE_RESULT });
    expect(fake.calls).toHaveLength(1);
    expect(vi.mocked(reserveAiCall)).not.toHaveBeenCalled();
    expect(warn).toHaveBeenCalledWith("ai_db_step_failed", "lookup", "GRADE", req.taskId, "DbTimeoutError");
  });

  it("a slow budget check counts as ok after DB_STEP_TIMEOUT_MS", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    vi.mocked(reserveAiCall).mockImplementation(() => new Promise(() => {}));
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const req = input();

    const pending = runGrade(deps(fake.client), req);
    await vi.advanceTimersByTimeAsync(DB_STEP_TIMEOUT_MS);
    const outcome = await pending;

    expect(outcome).toMatchObject({ ok: true, result: GRADE_RESULT });
    expect(fake.calls).toHaveLength(1);
    expect(warn).toHaveBeenCalledWith("ai_db_step_failed", "budget", "GRADE", req.taskId, "DbTimeoutError");
    // The database is treated as down for this call: no ai_calls row.
    expect(await db.select().from(aiCalls)).toHaveLength(0);
  });
});
