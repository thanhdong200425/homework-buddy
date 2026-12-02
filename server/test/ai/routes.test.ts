// The 5 routes under /api/device/ai: checks before Claude, the streamed answer, ai_calls rows,
// taskId retries and extract-lesson drafts. PGlite for Postgres, a fake Anthropic client, and
// mocks for server-core's photoExists / signedImageUrl / reserveAiCall.
import { RateLimitError, APIConnectionTimeoutError, OverloadedError } from "@anthropic-ai/sdk";
import type Anthropic from "@anthropic-ai/sdk";
import type { PGlite } from "@electric-sql/pglite";
import { eq } from "drizzle-orm";
import { Hono } from "hono";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { reserveAiCall } from "../../src/worker/ai/budget";
import { PROMPT_TEXT } from "../../src/worker/ai/prompt-text";
import { createAiRoutes, KEEP_ALIVE_MS } from "../../src/worker/ai/routes";
import { SCHEMAS } from "../../src/worker/ai/schemas";
import type { Db } from "../../src/worker/db/client";
import { aiCalls, lessonDrafts } from "../../src/worker/db/schema";
import type { AppEnv } from "../../src/worker/env";
import { photoExists, signedImageUrl } from "../../src/worker/photos";
import { createTestDb } from "../helpers/db";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { fakeAnthropic, GRADE_RESULT, LESSON_TEXT, lessonItem, message, READ_RESULT, REVIEW_GRADE } from "./fake-anthropic";

vi.mock("../../src/worker/photos", () => ({
  photoExists: vi.fn(async (env: { PHOTOS: { head: (key: string) => Promise<unknown> } }, id: string) => (await env.PHOTOS.head(`photos/${id}.jpg`)) !== null),
  signedImageUrl: vi.fn(async (_env: unknown, id: string, now: Date) => `https://hb.example.workers.dev/img/${id}/${Math.floor(now.getTime() / 1000) + 600}/sig`),
}));
vi.mock("../../src/worker/ai/budget", () => ({ reserveAiCall: vi.fn(async () => "ok") }));

const DEVICE = { id: "0c4f2b8e-2f6e-4a8b-9a51-6a1f1f8f3b11", name: "Tab S10 FE" };
const uuid = () => crypto.randomUUID();

let db: Db;
let pg: PGlite;

beforeAll(async () => {
  ({ db, client: pg } = await createTestDb());
}, 60_000);

beforeEach(async () => {
  await pg.exec("DELETE FROM ai_calls; DELETE FROM lesson_drafts;");
  vi.mocked(reserveAiCall).mockReset().mockResolvedValue("ok");
  vi.mocked(photoExists).mockClear();
  vi.mocked(signedImageUrl).mockClear();
});

async function envWithPhotos(...ids: string[]) {
  const env = fakeEnv();
  for (const id of ids) await env.PHOTOS.put(`photos/${id}.jpg`, "jpeg");
  return env;
}

function appFor(anthropic: Anthropic, opts: { keepAliveMs?: number; now?: () => Date } = {}) {
  return mountForTest(createAiRoutes({ keepAliveMs: opts.keepAliveMs ?? 60_000 }), "/ai", {
    db,
    device: DEVICE,
    anthropic,
    now: opts.now,
  });
}

async function post(app: Hono<AppEnv>, path: string, body: unknown, env: ReturnType<typeof fakeEnv>) {
  const { ctx, drain } = fakeCtx();
  const res = await app.request(
    `/ai/${path}`,
    { method: "POST", headers: { "Content-Type": "application/json" }, body: typeof body === "string" ? body : JSON.stringify(body) },
    env,
    ctx,
  );
  const text = await res.text();
  await drain();
  return { res, status: res.status, text, json: JSON.parse(text) as Record<string, unknown> };
}

const rows = () => db.select().from(aiCalls);
const readBody = (taskId = uuid()) => ({ taskId, taskPhotoIds: ["t1", "t2"], answerPhotoIds: ["a1"], grade: 4 });

describe("POST /ai/read", () => {
  it("sends the right request and answers the envelope; one ai_calls row with tokens and cost", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT, { inputTokens: 12_345, outputTokens: 2_345 }));
    const env = await envWithPhotos("t1", "t2", "a1");
    const body = readBody();

    const { status, json, res } = await post(appFor(fake.client), "read", body, env);

    expect(status).toBe(200);
    expect(res.headers.get("content-type")).toContain("application/json");
    expect(json).toEqual({
      ok: true,
      result: READ_RESULT,
      usage: { inputTokens: 12_345, outputTokens: 2_345, costMicroUsd: 2407, durationMs: expect.any(Number), model: "claude-haiku-5-5" },
    });

    expect(fake.calls).toHaveLength(1);
    const { params, options } = fake.calls[0]!;
    expect(options).toEqual({ timeout: 120_000, maxRetries: 1 });
    expect(params.model).toBe("claude-haiku-5-5");
    expect(params.max_tokens).toBe(12_000);
    expect(params.system).toBe(PROMPT_TEXT.system_child_safety);
    expect(params.output_config).toEqual({ effort: "low", format: { type: "json_schema", schema: SCHEMAS.read } });
    for (const key of ["temperature", "top_p", "top_k", "thinking"]) expect(params).not.toHaveProperty(key);
    const content = params.messages[0]!.content as { type: string; source?: { type: string; url: string }; text?: string }[];
    expect(content.map((b) => (b.type === "image" ? `${b.source!.type}:${b.source!.url.split("/")[4]}` : b.type))).toEqual([
      "url:t1",
      "url:t2",
      "url:a1",
      "text",
    ]);
    expect(content[3]!.text).toContain("- 2 ảnh đầu: trang ĐỀ");
    expect(content[3]!.text).toContain("- 1 ảnh sau: trang BÀI LÀM");

    const [row] = await rows();
    expect(row).toMatchObject({
      taskId: body.taskId,
      deviceId: DEVICE.id,
      kind: "READ",
      promptVersion: "read_v1",
      model: "claude-haiku-5-5",
      inputTokens: 12_345,
      outputTokens: 2_345,
      costMicroUsd: 2407,
      ok: true,
      errorCode: null,
      result: READ_RESULT,
    });
    expect(row!.finishedAt).toBeInstanceOf(Date);
    expect(row!.durationMs).toBeGreaterThanOrEqual(0);
  });

  it("signs the image URLs with the call time", async () => {
    const now = new Date("2026-11-12T03:00:00Z");
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("t1", "t2", "a1");

    await post(appFor(fake.client, { now: () => now }), "read", readBody(), env);

    expect(vi.mocked(signedImageUrl).mock.calls.map(([, id, at]) => [id, at.toISOString()])).toEqual([
      ["t1", now.toISOString()],
      ["t2", now.toISOString()],
      ["a1", now.toISOString()],
    ]);
  });
});

describe("the other 4 routes", () => {
  it("read-single: one url image, 6000 tokens, the read schema", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("fix1");
    const body = { taskId: uuid(), photoId: "fix1", label: "Bài 1a", type: "ARITHMETIC", taskText: "27 + 18 = ?", grade: 2 };

    const { json } = await post(appFor(fake.client), "read-single", body, env);

    expect(json.ok).toBe(true);
    const { params } = fake.calls[0]!;
    expect(params.max_tokens).toBe(6_000);
    expect(params.output_config?.format).toEqual({ type: "json_schema", schema: SCHEMAS.read });
    const content = params.messages[0]!.content as { type: string; text?: string }[];
    expect(content.map((b) => b.type)).toEqual(["image", "text"]);
    expect(content[1]!.text).toContain("- Nhãn: Bài 1a");
    expect(content[1]!.text).toContain("- Đề: 27 + 18 = ?");
    expect((await rows())[0]).toMatchObject({ kind: "READ_SINGLE", promptVersion: "read_single_v1", ok: true });
  });

  it("grade: no image, 4000 tokens, the grade schema", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const body = { taskId: uuid(), grade: 2, type: "WORD_PROBLEM", taskText: "Đề", passageText: "", answer: "12 quả" };

    const { json } = await post(appFor(fake.client), "grade", body, fakeEnv());

    expect(json).toMatchObject({ ok: true, result: GRADE_RESULT });
    const { params } = fake.calls[0]!;
    expect(params.max_tokens).toBe(4_000);
    expect(params.output_config?.format).toEqual({ type: "json_schema", schema: SCHEMAS.grade });
    const content = params.messages[0]!.content as { type: string; text?: string }[];
    expect(content.map((b) => b.type)).toEqual(["text"]);
    expect(content[0]!.text).toContain("- Đoạn đọc (nếu có): (không có)");
    expect(content[0]!.text).toContain("- Câu trả lời của em: 12 quả");
    expect(vi.mocked(photoExists)).not.toHaveBeenCalled();
    expect((await rows())[0]).toMatchObject({ kind: "GRADE", promptVersion: "grade_v1", ok: true });
  });

  it("grade-review: no image, 3000 tokens, the review schema", async () => {
    const fake = fakeAnthropic(() => message(REVIEW_GRADE));
    const body = {
      taskId: uuid(),
      grade: 4,
      subject: "KHOA_HOC",
      lessonTitle: "Bài 2",
      lessonText: "Nước sôi ở 100 độ.",
      question: "Nước sôi ở bao nhiêu độ?",
      expectedAnswer: "100 độ.",
      criteria: "Nói được 100 độ.",
      sourceQuote: "Nước sôi ở 100 độ.",
      answer: "một trăm độ",
    };

    const { json } = await post(appFor(fake.client), "grade-review", body, fakeEnv());

    expect(json).toMatchObject({ ok: true, result: REVIEW_GRADE });
    const { params } = fake.calls[0]!;
    expect(params.max_tokens).toBe(3_000);
    expect(params.output_config?.format).toEqual({ type: "json_schema", schema: SCHEMAS.gradeReview });
    const text = (params.messages[0]!.content as { text: string }[])[0]!.text;
    expect(text).toContain("- Môn: Khoa học");
    expect(text).toContain("<cau_hoi>Nước sôi ở bao nhiêu độ?</cau_hoi>");
    expect((await rows())[0]).toMatchObject({ kind: "GRADE_REVIEW", promptVersion: "grade_review_v1", ok: true });
  });

  it("grade-review with similar: true uses grade_review_similar_v1 (same kind and schema); false uses v1", async () => {
    const fake = fakeAnthropic(() => message(REVIEW_GRADE));
    const body = (similar: boolean) => ({
      taskId: uuid(),
      grade: 2,
      subject: "TOAN",
      lessonTitle: "Bài 12",
      lessonText: "25 + 12 = 37",
      question: "31 + 14 = ?",
      expectedAnswer: "45",
      criteria: "Nói được 45.",
      sourceQuote: "25 + 12 = 37",
      answer: "bốn mươi lăm",
      similar,
    });

    const similarBody = body(true);
    const plainBody = body(false);
    const { json } = await post(appFor(fake.client), "grade-review", similarBody, fakeEnv());
    await post(appFor(fake.client), "grade-review", plainBody, fakeEnv());

    expect(json).toMatchObject({ ok: true, result: REVIEW_GRADE });
    const [similar, plain] = fake.calls.map((c) => (c.params.messages[0]!.content as { text: string }[])[0]!.text);
    expect(similar).toBe(
      PROMPT_TEXT.grade_review_similar_v1
        .replace("{{GRADE}}", "2")
        .replace("{{SUBJECT}}", "Toán")
        .replace("{{LESSON_TITLE}}", "Bài 12")
        .replace("{{LESSON_TEXT}}", "25 + 12 = 37")
        .replace("{{QUESTION}}", "31 + 14 = ?")
        .replace("{{EXPECTED_ANSWER}}", "45")
        .replace("{{CRITERIA}}", "Nói được 45.")
        .replace("{{SOURCE_QUOTE}}", "25 + 12 = 37")
        .replace("{{ANSWER}}", "bốn mươi lăm"),
    );
    expect(plain).not.toContain("câu hỏi tương tự");
    expect(fake.calls.map((c) => c.params.output_config?.format)).toEqual([
      { type: "json_schema", schema: SCHEMAS.gradeReview },
      { type: "json_schema", schema: SCHEMAS.gradeReview },
    ]);
    expect(fake.calls.map((c) => c.params.max_tokens)).toEqual([3_000, 3_000]);
    const saved = new Map((await rows()).map((r) => [r.taskId, [r.kind, r.promptVersion]]));
    expect(saved.get(similarBody.taskId)).toEqual(["GRADE_REVIEW", "grade_review_similar_v1"]);
    expect(saved.get(plainBody.taskId)).toEqual(["GRADE_REVIEW", "grade_review_v1"]);
  });
});

describe("English grade-review (CONTRACT §19)", () => {
  const enBody = (extra: Record<string, unknown> = {}) => ({
    taskId: uuid(),
    grade: 4,
    subject: "TIENG_ANH",
    lessonTitle: "Unit 5",
    lessonText: "What day is it today? It's Monday.",
    question: "{en:Monday} nghĩa là gì?",
    expectedAnswer: "thứ Hai",
    criteria: "",
    sourceQuote: "It's Monday.",
    answer: "ngày thứ hai",
    ...extra,
  });
  const textOf = (call: { params: Anthropic.MessageCreateParams }) => (call.params.messages[0]!.content as { text: string }[])[0]!.text;

  it("TIENG_ANH uses grade_review_en_v1 with the answer source; same kind, schema and tokens", async () => {
    const fake = fakeAnthropic(() => message(REVIEW_GRADE));
    const typed = enBody({ answerSource: "TYPED" });
    const voice = enBody({ answerSource: "VOICE", similar: true });

    const { json } = await post(appFor(fake.client), "grade-review", typed, fakeEnv());
    await post(appFor(fake.client), "grade-review", voice, fakeEnv());

    expect(json).toMatchObject({ ok: true, result: REVIEW_GRADE });
    expect(textOf(fake.calls[0]!)).toContain("- Em trả lời bằng: gõ phím\n");
    expect(textOf(fake.calls[1]!)).toContain("- Em trả lời bằng: giọng nói\n");
    expect(fake.calls.map((c) => c.params.max_tokens)).toEqual([3_000, 3_000]);
    expect(fake.calls[0]!.params.output_config?.format).toEqual({ type: "json_schema", schema: SCHEMAS.gradeReview });
    const saved = new Map((await rows()).map((r) => [r.taskId, [r.kind, r.promptVersion]]));
    expect(saved.get(typed.taskId)).toEqual(["GRADE_REVIEW", "grade_review_en_v1"]);
    expect(saved.get(voice.taskId)).toEqual(["GRADE_REVIEW", "grade_review_en_v1"]);
  });

  it("answerSource missing (an older app) is still valid: the prompt says không rõ", async () => {
    const fake = fakeAnthropic(() => message(REVIEW_GRADE));
    const { status, json } = await post(appFor(fake.client), "grade-review", enBody(), fakeEnv());
    expect(status).toBe(200);
    expect(json).toMatchObject({ ok: true, result: REVIEW_GRADE });
    expect(textOf(fake.calls[0]!)).toContain("- Em trả lời bằng: không rõ\n");
  });

  it("answerSource CHOICE or DONT_KNOW → 400 INVALID_BODY (a tap never calls the AI)", async () => {
    const fake = fakeAnthropic(() => message(REVIEW_GRADE));
    for (const answerSource of ["CHOICE", "DONT_KNOW", "voice"]) {
      const { status, json } = await post(appFor(fake.client), "grade-review", enBody({ answerSource }), fakeEnv());
      expect(status).toBe(400);
      expect(json.code).toBe("INVALID_BODY");
    }
    expect(fake.calls).toHaveLength(0);
  });
});

describe("POST /ai/extract-lesson", () => {
  const extract = (items: ReturnType<typeof lessonItem>[], imageQuality = "CLEAR") => ({
    imageQuality,
    subject: "TIENG_VIET",
    title: "Bài 1: Cây bàng",
    sourceText: LESSON_TEXT,
    items,
  });

  it("grounds the items, gives each one a UUID and stores the draft", async () => {
    const raw = extract([
      lessonItem("Lá bàng mùa thu có màu gì?", "Mùa thu, lá bàng chuyển sang màu đỏ."),
      lessonItem("Cây bàng cao bao nhiêu?", "Cây bàng cao mười mét."),
      lessonItem("  ", "Giữa sân trường em có một cây bàng rất to."),
      lessonItem("Cây bàng ở đâu?", "giữa SÂN trường em có một cây bàng", "BOOK"),
    ]);
    const fake = fakeAnthropic(() => message(raw));
    const env = await envWithPhotos("page1", "page2");
    const body = { taskId: uuid(), lessonId: "lesson-1", photoIds: ["page2", "page1"], grade: 2 };

    const { json } = await post(appFor(fake.client), "extract-lesson", body, env);

    expect(json.ok).toBe(true);
    const result = json.result as { items: { id: string; question: string }[] };
    expect(result.items.map((i) => i.question)).toEqual(["Lá bàng mùa thu có màu gì?", "Cây bàng ở đâu?"]);
    for (const item of result.items) expect(item.id).toMatch(/^[0-9a-f-]{36}$/);
    expect(new Set(result.items.map((i) => i.id)).size).toBe(2);
    expect(result).toMatchObject({ imageQuality: "CLEAR", subject: "TIENG_VIET", title: "Bài 1: Cây bàng", sourceText: LESSON_TEXT });

    // Pages in the order the child took them, 16000 tokens, the extract schema.
    const { params } = fake.calls[0]!;
    expect(params.max_tokens).toBe(16_000);
    expect(params.output_config?.format).toEqual({ type: "json_schema", schema: SCHEMAS.extractLesson });
    const urls = (params.messages[0]!.content as { type: string; source?: { url: string } }[]).filter((b) => b.type === "image").map((b) => b.source!.url.split("/")[4]);
    expect(urls).toEqual(["page2", "page1"]);
    expect((params.messages[0]!.content as { type: string; text?: string }[])[2]!.text).toContain("- 2 ảnh: các trang in");

    const [draft] = await db.select().from(lessonDrafts).where(eq(lessonDrafts.lessonId, "lesson-1"));
    expect(draft).toMatchObject({ imageQuality: "CLEAR", subject: "TIENG_VIET", title: "Bài 1: Cây bàng", sourceText: LESSON_TEXT, taskId: body.taskId });
    expect(draft!.items).toEqual(result.items);
    // The saved ai_calls result has the same ids, so a retry with the same taskId gets them again.
    expect((await rows())[0]!.result).toEqual(json.result);
  });

  it("the prompt gets ENGLISH_FOCUS from the Worker var; missing → SKILLS", async () => {
    const fake = fakeAnthropic(() => message(extract([])));
    const textOf = (i: number) => (fake.calls[i]!.params.messages[0]!.content as { type: string; text?: string }[]).find((b) => b.type === "text")!.text!;
    const env = await envWithPhotos("p1");
    await post(appFor(fake.client), "extract-lesson", { taskId: uuid(), lessonId: "lesson-en", photoIds: ["p1"], grade: 4 }, { ...env, ENGLISH_FOCUS: "SPEAKING" });
    await post(appFor(fake.client), "extract-lesson", { taskId: uuid(), lessonId: "lesson-en", photoIds: ["p1"], grade: 4 }, env);
    expect(textOf(0)).toContain("Giai đoạn ôn hiện tại: SPEAKING.");
    expect(textOf(1)).toContain("Giai đoạn ôn hiện tại: SKILLS.");
  });

  it("a second extraction of the same lesson replaces the draft items", async () => {
    const env = await envWithPhotos("p1");
    const first = fakeAnthropic(() => message(extract([lessonItem("Câu A?", "Mùa thu, lá bàng chuyển sang màu đỏ.")])));
    const a = await post(appFor(first.client), "extract-lesson", { taskId: uuid(), lessonId: "L", photoIds: ["p1"], grade: 2 }, env);
    const second = fakeAnthropic(() =>
      message(extract([lessonItem("Câu B?", "Giữa sân trường em có một cây bàng rất to."), lessonItem("Câu C?", "Bài 1: Cây bàng")])),
    );
    const b = await post(appFor(second.client), "extract-lesson", { taskId: uuid(), lessonId: "L", photoIds: ["p1"], grade: 2 }, env);

    const drafts = await db.select().from(lessonDrafts);
    expect(drafts).toHaveLength(1);
    const items = drafts[0]!.items as { id: string; question: string }[];
    expect(items.map((i) => i.question)).toEqual(["Câu B?", "Câu C?"]);
    expect(items).toEqual((b.json.result as { items: unknown[] }).items);
    const firstId = (a.json.result as { items: { id: string }[] }).items[0]!.id;
    expect(items.map((i) => i.id)).not.toContain(firstId);
  });

  it("keeps at most 8 items", async () => {
    const env = await envWithPhotos("p1");
    const many = Array.from({ length: 11 }, (_, i) => lessonItem(`Câu ${i}?`, "Mùa thu, lá bàng chuyển sang màu đỏ."));
    const fake = fakeAnthropic(() => message(extract(many)));

    const { json } = await post(appFor(fake.client), "extract-lesson", { taskId: uuid(), lessonId: "L8", photoIds: ["p1"], grade: 4 }, env);

    expect((json.result as { items: { question: string }[] }).items.map((i) => i.question)).toEqual(
      Array.from({ length: 8 }, (_, i) => `Câu ${i}?`),
    );
  });

  it("an UNREADABLE result is stored too, with no items", async () => {
    const env = await envWithPhotos("p1");
    const fake = fakeAnthropic(() => message(extract([lessonItem("Câu?", "Mùa thu, lá bàng chuyển sang màu đỏ.")], "UNREADABLE")));

    const { json } = await post(appFor(fake.client), "extract-lesson", { taskId: uuid(), lessonId: "LU", photoIds: ["p1"], grade: 2 }, env);

    expect(json).toMatchObject({ ok: true, result: { imageQuality: "UNREADABLE", items: [] } });
    const [draft] = await db.select().from(lessonDrafts);
    expect(draft).toMatchObject({ lessonId: "LU", imageQuality: "UNREADABLE", items: [] });
  });
});

describe("answer handling", () => {
  const cases = [
    ["refusal → AI_REFUSED", () => message(GRADE_RESULT, { stopReason: "refusal" }), "AI_REFUSED", 1000],
    ["max_tokens → AI_TRUNCATED", () => message('{"verdict":', { stopReason: "max_tokens" }), "AI_TRUNCATED", 1000],
    ["bad JSON → AI_BAD_RESPONSE", () => message("{not json"), "AI_BAD_RESPONSE", 1000],
    ["wrong shape → AI_BAD_RESPONSE", () => message({ verdict: "MAYBE" }), "AI_BAD_RESPONSE", 1000],
    [
      "SDK 429 → AI_RATE_LIMITED",
      () => {
        throw new RateLimitError(429, { type: "error", error: { type: "rate_limit_error" } }, "rate", new Headers());
      },
      "AI_RATE_LIMITED",
      0,
    ],
    [
      "SDK 529 overloaded → AI_BUSY",
      () => {
        throw new OverloadedError(529, { type: "error", error: { type: "overloaded_error" } }, "busy", new Headers());
      },
      "AI_BUSY",
      0,
    ],
    [
      "SDK timeout → AI_BUSY",
      () => {
        throw new APIConnectionTimeoutError();
      },
      "AI_BUSY",
      0,
    ],
  ] as const;

  it.each(cases)("%s (200 envelope, ai_calls row ok = false)", async (_name, handler, code, tokens) => {
    const fake = fakeAnthropic(handler);
    const body = { taskId: uuid(), grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "x" };

    const { status, json } = await post(appFor(fake.client), "grade", body, fakeEnv());

    expect(status).toBe(200);
    expect(json).toEqual({ ok: false, code, message: expect.any(String) });
    const [row] = await rows();
    expect(row).toMatchObject({ ok: false, errorCode: code, inputTokens: tokens, result: null });
    expect(row!.finishedAt).toBeInstanceOf(Date);
  });
});

describe("checks before Claude (normal status codes, no call)", () => {
  it("bad body → 400 INVALID_BODY", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("t1", "t2", "a1");
    const app = appFor(fake.client);
    const bad = [
      "not json",
      { ...readBody(), taskId: "not-a-uuid" },
      { ...readBody(), grade: 6 },
      { ...readBody(), answerPhotoIds: [] },
      { taskId: uuid() },
    ];
    for (const body of bad) {
      const { status, json } = await post(app, "read", body, env);
      expect(status).toBe(400);
      expect(json.code).toBe("INVALID_BODY");
    }
    expect(fake.calls).toHaveLength(0);
    expect(await rows()).toHaveLength(0);
  });

  it("a missing photo → 409 PHOTO_MISSING before the budget and any call", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("t1", "t2"); // a1 is missing

    const { status, json } = await post(appFor(fake.client), "read", readBody(), env);

    expect(status).toBe(409);
    expect(json).toEqual({ code: "PHOTO_MISSING", message: expect.any(String) });
    expect(fake.calls).toHaveLength(0);
    expect(vi.mocked(reserveAiCall)).not.toHaveBeenCalled();
    expect(await rows()).toHaveLength(0);
  });

  it("budget used up → 429 BUDGET_EXCEEDED, no call, no row", async () => {
    vi.mocked(reserveAiCall).mockResolvedValue("exceeded");
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("t1", "t2", "a1");

    const { status, json } = await post(appFor(fake.client), "read", readBody(), env);

    expect(status).toBe(429);
    expect(json.code).toBe("BUDGET_EXCEEDED");
    expect(fake.calls).toHaveLength(0);
    expect(await rows()).toHaveLength(0);
  });
});

describe("taskId", () => {
  it("the same taskId twice → one Claude call and the same answer", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT, { inputTokens: 900, outputTokens: 300 }));
    const env = await envWithPhotos("t1", "t2", "a1");
    const app = appFor(fake.client);
    const body = readBody();

    const first = await post(app, "read", body, env);
    // Photos can be gone later (R2 lifecycle): a saved result is still answered.
    env.PHOTOS.objects.clear();
    const second = await post(app, "read", body, env);

    expect(fake.calls).toHaveLength(1);
    expect(second.status).toBe(200);
    expect(second.json).toEqual(first.json);
    expect(vi.mocked(reserveAiCall)).toHaveBeenCalledTimes(1);
    expect(await rows()).toHaveLength(1);
  });

  it("the same taskId again gives the same lesson item ids", async () => {
    const env = await envWithPhotos("p1");
    const fake = fakeAnthropic(() => message({ imageQuality: "CLEAR", subject: "TOAN", title: "", sourceText: LESSON_TEXT, items: [lessonItem("Câu?", "Bài 1: Cây bàng")] }));
    const app = appFor(fake.client);
    const body = { taskId: uuid(), lessonId: "L", photoIds: ["p1"], grade: 2 };

    const first = await post(app, "extract-lesson", body, env);
    const second = await post(app, "extract-lesson", body, env);

    expect(fake.calls).toHaveLength(1);
    expect(second.json.result).toEqual(first.json.result);
  });

  it("running (ok = NULL, younger than the running window) → 409 TASK_RUNNING, checked before the photos", async () => {
    const taskId = uuid();
    await db.insert(aiCalls).values({ taskId, kind: "READ", promptVersion: "read_v1", model: "claude-haiku-5-5", createdAt: new Date(Date.now() - 60_000) });
    const fake = fakeAnthropic(() => message(READ_RESULT));

    const { status, json } = await post(appFor(fake.client), "read", readBody(taskId), fakeEnv());

    expect(status).toBe(409);
    expect(json.code).toBe("TASK_RUNNING");
    expect(fake.calls).toHaveLength(0);
  });

  it("stale (ok = NULL, older than the running window) → runs again in the same row", async () => {
    const taskId = uuid();
    await db.insert(aiCalls).values({ taskId, kind: "READ", promptVersion: "read_v1", model: "claude-haiku-5-5", createdAt: new Date(Date.now() - 6 * 60_000) });
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("t1", "t2", "a1");

    const { json } = await post(appFor(fake.client), "read", readBody(taskId), env);

    expect(json.ok).toBe(true);
    expect(fake.calls).toHaveLength(1);
    const all = await rows();
    expect(all).toHaveLength(1);
    expect(all[0]).toMatchObject({ taskId, ok: true, deviceId: DEVICE.id });
  });

  it("failed → runs again; one row keeps the tokens and cost of both calls", async () => {
    const answers = [
      message(GRADE_RESULT, { stopReason: "refusal", inputTokens: 1000, outputTokens: 200 }),
      message(GRADE_RESULT, { inputTokens: 500, outputTokens: 100 }),
    ];
    const fake = fakeAnthropic(() => answers.shift()!);
    const app = appFor(fake.client);
    const body = { taskId: uuid(), grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "x" };

    const failed = await post(app, "grade", body, fakeEnv());
    const ok = await post(app, "grade", body, fakeEnv());
    const cached = await post(app, "grade", body, fakeEnv());

    expect(failed.json).toMatchObject({ ok: false, code: "AI_REFUSED" });
    expect(ok.json).toMatchObject({ ok: true, result: GRADE_RESULT, usage: { inputTokens: 1500, outputTokens: 300, costMicroUsd: 300 } });
    expect(cached.json).toEqual(ok.json);
    expect(fake.calls).toHaveLength(2);
    const all = await rows();
    expect(all).toHaveLength(1);
    expect(all[0]).toMatchObject({ ok: true, errorCode: null, inputTokens: 1500, outputTokens: 300, costMicroUsd: 300 });
  });

  it("a taskId of another kind → 400 INVALID_BODY", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const app = appFor(fake.client);
    const taskId = uuid();
    await post(app, "grade", { taskId, grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "x" }, fakeEnv());

    const { status, json } = await post(app, "read", readBody(taskId), await envWithPhotos("t1", "t2", "a1"));

    expect(status).toBe(400);
    expect(json.code).toBe("INVALID_BODY");
    expect(fake.calls).toHaveLength(1);
  });
});

describe("streamed body", () => {
  it("the default keep-alive interval is 20 s", () => {
    expect(KEEP_ALIVE_MS).toBe(20_000);
  });

  it("answers 200 at once, writes spaces while Claude works, then one JSON line", async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    const fake = fakeAnthropic(async () => {
      await gate;
      return message(READ_RESULT);
    });
    const env = await envWithPhotos("t1", "t2", "a1");
    const app = appFor(fake.client, { keepAliveMs: 5 });
    const body = readBody();
    const { ctx, drain } = fakeCtx();

    const res = await app.request(
      "/ai/read",
      { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) },
      env,
      ctx,
    );
    // The headers are here, but Claude has not answered yet.
    expect(res.status).toBe(200);
    const reader = res.body!.getReader();
    const decoder = new TextDecoder();
    const first = await reader.read();
    expect(decoder.decode(first.value)).toBe(" ");

    // While it runs: the row has ok = NULL and the same taskId gets 409 TASK_RUNNING.
    expect((await rows())[0]!.ok).toBeNull();
    const again = await app.request(
      "/ai/read",
      { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) },
      env,
      fakeCtx().ctx,
    );
    expect(again.status).toBe(409);
    expect(((await again.json()) as { code: string }).code).toBe("TASK_RUNNING");

    await new Promise((resolve) => setTimeout(resolve, 30));
    release();
    let text = " ";
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      text += decoder.decode(value, { stream: true });
    }
    await drain();

    const spaces = text.length - text.trimStart().length;
    expect(spaces).toBeGreaterThanOrEqual(2);
    expect(text.endsWith("}\n")).toBe(true);
    expect(text.trim().split("\n")).toHaveLength(1);
    expect(JSON.parse(text)).toMatchObject({ ok: true, result: READ_RESULT });
    // The row is written before the stream ends.
    expect((await rows())[0]!.ok).toBe(true);
    expect(fake.calls).toHaveLength(1);
  });

  it("sets dbHeld and closes the db itself, once, after the row is written", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const events: string[] = [];
    const closeDb = vi.fn(async () => {
      const [row] = await rows();
      events.push(`close:${row?.ok}`);
    });
    let held: boolean | undefined;
    const app = new Hono<AppEnv>();
    app.use("*", async (c, next) => {
      c.set("db", db);
      c.set("closeDb", closeDb);
      c.set("now", () => new Date());
      c.set("device", DEVICE);
      c.set("anthropic", fake.client);
      await next();
      held = c.get("dbHeld");
    });
    app.route("/ai", createAiRoutes({ keepAliveMs: 5 }));

    const { json } = await post(app, "grade", { taskId: uuid(), grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "x" }, fakeEnv());

    expect(json.ok).toBe(true);
    expect(held).toBe(true);
    expect(closeDb).toHaveBeenCalledTimes(1);
    expect(events).toEqual(["close:true"]);
  });

  it("an error before Claude does not hold the db (index.ts closes it)", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT));
    let held: boolean | undefined;
    const app = new Hono<AppEnv>();
    app.use("*", async (c, next) => {
      c.set("db", db);
      c.set("closeDb", async () => {});
      c.set("now", () => new Date());
      c.set("device", DEVICE);
      c.set("anthropic", fake.client);
      await next();
      held = c.get("dbHeld");
    });
    app.route("/ai", createAiRoutes());

    const { status } = await post(app, "read", readBody(), fakeEnv());

    expect(status).toBe(409);
    expect(held).toBeUndefined();
  });
});

describe("database failures (the kids can still work when Postgres is down)", () => {
  // Child text that must never reach a log line.
  const CHILD_TEXT = "em làm 27 + 18 = 35";
  const pgError = () => Object.assign(new Error(`could not extend file, params: ${CHILD_TEXT}`), { code: "53100" });

  /** The real test db, but the given methods fail the way Postgres does (an error with a SQLSTATE). */
  function failingDb(...methods: ("select" | "insert" | "update")[]): Db {
    return new Proxy(db, {
      get(target, prop, receiver) {
        if ((methods as (string | symbol)[]).includes(prop)) {
          return () => {
            throw pgError();
          };
        }
        return Reflect.get(target, prop, receiver);
      },
    });
  }

  function appWith(dbForApp: Db, anthropic: Anthropic) {
    return mountForTest(createAiRoutes({ keepAliveMs: 60_000 }), "/ai", { db: dbForApp, device: DEVICE, anthropic });
  }

  let warn: ReturnType<typeof vi.spyOn>;
  beforeEach(() => {
    warn = vi.spyOn(console, "warn").mockImplementation(() => {});
  });
  afterEach(() => {
    warn.mockRestore();
  });

  /** Every console.warn line as one string, to check that no child text is logged. */
  const warnText = () => JSON.stringify(warn.mock.calls);

  it("db down → AI read still calls Claude and returns ok", async () => {
    // A closed PGlite: every query fails with a real driver error.
    const down = await createTestDb();
    await down.client.close();
    const fake = fakeAnthropic(() => message(READ_RESULT, { inputTokens: 1_000, outputTokens: 200 }));
    const env = await envWithPhotos("t1", "t2", "a1");
    const body = readBody();

    const { status, json } = await post(appWith(down.db, fake.client), "read", body, env);

    expect(status).toBe(200);
    expect(json).toEqual({
      ok: true,
      result: READ_RESULT,
      usage: { inputTokens: 1_000, outputTokens: 200, costMicroUsd: 200, durationMs: expect.any(Number), model: "claude-haiku-5-5" },
    });
    expect(fake.calls).toHaveLength(1);
    // The photos are still checked (R2). The budget is skipped: on a Postgres error it is "ok" anyway.
    expect(vi.mocked(photoExists)).toHaveBeenCalledTimes(3);
    expect(vi.mocked(reserveAiCall)).not.toHaveBeenCalled();
    expect(warn).toHaveBeenCalledWith("ai_db_step_failed", "lookup", "READ", body.taskId, expect.any(String));
    // Only the lookup was tried: no insert and no final save on a database that is down.
    expect(warn).toHaveBeenCalledTimes(1);
  });

  it("db down → a missing photo is still 409 PHOTO_MISSING (R2 checks do not need Postgres)", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const env = await envWithPhotos("t1", "t2");

    const { status, json } = await post(appWith(failingDb("select", "insert", "update"), fake.client), "read", readBody(), env);

    expect(status).toBe(409);
    expect(json.code).toBe("PHOTO_MISSING");
    expect(fake.calls).toHaveLength(0);
  });

  it("db fails only on the final save → result still returned", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT, { inputTokens: 500, outputTokens: 100 }));
    const body = { taskId: uuid(), grade: 2, type: "OTHER", taskText: "27 + 18 = ?", passageText: "", answer: CHILD_TEXT };

    const { status, json } = await post(appWith(failingDb("update"), fake.client), "grade", body, fakeEnv());

    expect(status).toBe(200);
    expect(json).toEqual({
      ok: true,
      result: GRADE_RESULT,
      usage: { inputTokens: 500, outputTokens: 100, costMicroUsd: 100, durationMs: expect.any(Number), model: "claude-haiku-5-5" },
    });
    expect(fake.calls).toHaveLength(1);
    // The insert worked, the save did not: the row stays ok = NULL (stale after the running window).
    const [row] = await rows();
    expect(row).toMatchObject({ taskId: body.taskId, ok: null, inputTokens: 0 });
    expect(warn).toHaveBeenCalledWith("ai_db_step_failed", "save", "GRADE", body.taskId, "Error:53100");
    expect(warnText()).not.toContain(CHILD_TEXT);
  });

  it("db fails only on the insert → Claude is still called, no row, no save", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const body = { taskId: uuid(), grade: 2, type: "OTHER", taskText: "", passageText: "", answer: CHILD_TEXT };

    const { status, json } = await post(appWith(failingDb("insert"), fake.client), "grade", body, fakeEnv());

    expect(status).toBe(200);
    expect(json).toMatchObject({ ok: true, result: GRADE_RESULT });
    expect(fake.calls).toHaveLength(1);
    // The lookup worked, so the budget was checked as usual.
    expect(vi.mocked(reserveAiCall)).toHaveBeenCalledTimes(1);
    expect(await rows()).toHaveLength(0);
    expect(warn).toHaveBeenCalledWith("ai_db_step_failed", "claim", "GRADE", body.taskId, "Error:53100");
    expect(warn).toHaveBeenCalledTimes(1);
    expect(warnText()).not.toContain(CHILD_TEXT);
  });

  it("db fails on the re-run update of a failed row → Claude is still called", async () => {
    const taskId = uuid();
    await db.insert(aiCalls).values({ taskId, kind: "GRADE", promptVersion: "grade_v1", model: "claude-haiku-5-5", ok: false, errorCode: "AI_BUSY" });
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const body = { taskId, grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "x" };

    const { json } = await post(appWith(failingDb("update"), fake.client), "grade", body, fakeEnv());

    expect(json).toMatchObject({ ok: true, result: GRADE_RESULT });
    expect(fake.calls).toHaveLength(1);
    expect(warn).toHaveBeenCalledWith("ai_db_step_failed", "claim", "GRADE", taskId, "Error:53100");
    // No row is ours, so there is no second (save) update.
    expect(warn).toHaveBeenCalledTimes(1);
    expect((await rows())[0]).toMatchObject({ ok: false, errorCode: "AI_BUSY" });
  });

  it("a Claude error with the db down is still the normal error envelope", async () => {
    const fake = fakeAnthropic(() => {
      throw new OverloadedError(529, { type: "error", error: { type: "overloaded_error" } }, "busy", new Headers());
    });
    const body = { taskId: uuid(), grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "x" };

    const { status, json } = await post(appWith(failingDb("select", "insert", "update"), fake.client), "grade", body, fakeEnv());

    expect(status).toBe(200);
    expect(json).toEqual({ ok: false, code: "AI_BUSY", message: expect.any(String) });
  });
});
