// runSimilarItem: the SIMILAR_ITEM task for "Tạo câu tương tự" on the web (CONTRACT.md §16.3), and
// POST /api/web/lessons/:id/similar end to end with the real task and a fake Anthropic client.
import type Anthropic from "@anthropic-ai/sdk";
import type { PGlite } from "@electric-sql/pglite";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { ErrorBody } from "../../src/shared/api";
import { WebGenerateReviewAnswer, WebSimilarAnswer } from "../../src/shared/web-api";
import { reserveAiCall } from "../../src/worker/ai/budget";
import { runSimilarItem } from "../../src/worker/ai/tasks";
import type { Db } from "../../src/worker/db/client";
import { aiCalls, lessonDrafts, lessonPages, lessons, profiles } from "../../src/worker/db/schema";
import type { Deps } from "../../src/worker/env";
import { webRoutes } from "../../src/worker/web/routes";
import { createTestDb } from "../helpers/db";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { fakeAnthropic, message } from "./fake-anthropic";

vi.mock("../../src/worker/photos", () => ({
  photoExists: vi.fn(async () => true),
  signedImageUrl: vi.fn(async () => "https://unused"),
}));
vi.mock("../../src/worker/ai/budget", () => ({ reserveAiCall: vi.fn(async () => "ok") }));
vi.mock("../../src/worker/auth/devices", () => ({ listDevices: vi.fn(async () => []), revokeDevice: vi.fn() }));

let db: Db;
let pg: PGlite;

beforeAll(async () => {
  ({ db, client: pg } = await createTestDb());
}, 60_000);

beforeEach(async () => {
  await pg.exec("DELETE FROM ai_calls; DELETE FROM lesson_pages; DELETE FROM lessons; DELETE FROM profiles;");
  vi.mocked(reserveAiCall).mockReset().mockResolvedValue("ok");
});

const SIMILAR = {
  question: "Có 3 hộp, mỗi hộp 6 cái bút. Có tất cả bao nhiêu cái bút?",
  answer: "Có tất cả 18 cái bút.",
  hint: "Em lấy số bút một hộp nhân với số hộp nhé.",
  criteria: "Nói được 18 cái bút. Chấp nhận câu trả lời ngắn.",
};

const deps = (anthropic: Anthropic): Deps => ({ db, env: fakeEnv(), now: () => new Date(), waitUntil: () => {}, anthropic });
const input = (taskId: string = crypto.randomUUID()) => ({
  taskId,
  grade: 2,
  subject: "TOAN",
  lessonTitle: "Bài 40: Phép nhân",
  lessonText: "Mỗi hộp có 5 cái bút. 4 hộp có 20 cái bút.",
  item: {
    question: "Có 4 hộp, mỗi hộp 5 cái bút. Có tất cả bao nhiêu cái bút?",
    answer: "Có tất cả 20 cái bút.",
    hint: "Em nhân số bút với số hộp.",
    criteria: "Nói được 20 cái bút.",
    sourceQuote: "4 hộp có 20 cái bút.",
  },
  avoid: ["5 × 2 = ?"],
});

describe("runSimilarItem", () => {
  it("makes one item with similar_item_v1: no image, 4000 tokens, the schema, deviceId null in ai_calls", async () => {
    const fake = fakeAnthropic(() => message(SIMILAR, { inputTokens: 1500, outputTokens: 300 }));
    const req = input();

    const outcome = await runSimilarItem(deps(fake.client), req);

    expect(outcome).toEqual({
      ok: true,
      result: SIMILAR,
      usage: { inputTokens: 1500, outputTokens: 300, costMicroUsd: 300, durationMs: expect.any(Number), model: "claude-haiku-5-5" },
    });
    const { params } = fake.calls[0]!;
    expect(params.model).toBe("claude-haiku-5-5");
    expect(params.max_tokens).toBe(4_000);
    expect(params.output_config?.format).toMatchObject({ type: "json_schema", schema: { required: ["question", "answer", "hint", "criteria"] } });
    const content = params.messages[0]!.content as { type: string; text: string }[];
    expect(content.map((b) => b.type)).toEqual(["text"]);
    expect(content[0]!.text).toContain("- Môn: Toán");
    expect(content[0]!.text).toContain("<cau_hoi>Có 4 hộp, mỗi hộp 5 cái bút. Có tất cả bao nhiêu cái bút?</cau_hoi>");
    expect(content[0]!.text).toContain("<cau_hoi_da_co>\n- 5 × 2 = ?\n</cau_hoi_da_co>");
    const all = await db.select().from(aiCalls);
    expect(all).toHaveLength(1);
    expect(all[0]).toMatchObject({ taskId: req.taskId, deviceId: null, kind: "SIMILAR_ITEM", promptVersion: "similar_item_v1", ok: true, result: SIMILAR });
  });

  it("trims the texts of the answer", async () => {
    const fake = fakeAnthropic(() => message({ question: "  Q? \n", answer: " A. ", hint: " h ", criteria: "\tc" }));
    const outcome = await runSimilarItem(deps(fake.client), input());
    expect(outcome).toMatchObject({ ok: true, result: { question: "Q?", answer: "A.", hint: "h", criteria: "c" } });
  });

  it("the same taskId again → the saved result, no second call", async () => {
    const fake = fakeAnthropic(() => message(SIMILAR));
    const req = input();

    const first = await runSimilarItem(deps(fake.client), req);
    const second = await runSimilarItem(deps(fake.client), req);

    expect(fake.calls).toHaveLength(1);
    expect(second).toEqual(first);
  });

  it.each([
    ["an empty question", { ...SIMILAR, question: "  " }],
    ["an empty answer", { ...SIMILAR, answer: "" }],
    ["a missing field", { question: "Q?", answer: "A", hint: "" }],
  ])("%s → AI_BAD_RESPONSE, stored as failed, so the same taskId calls Claude again", async (_name, body) => {
    let answer: unknown = body;
    const fake = fakeAnthropic(() => message(answer));
    const req = input();

    const outcome = await runSimilarItem(deps(fake.client), req);

    expect(outcome).toEqual({ ok: false, code: "AI_BAD_RESPONSE", message: expect.any(String) });
    expect((await db.select().from(aiCalls))[0]).toMatchObject({ ok: false, errorCode: "AI_BAD_RESPONSE", result: null });

    answer = SIMILAR;
    expect(await runSimilarItem(deps(fake.client), req)).toMatchObject({ ok: true, result: SIMILAR });
    expect(fake.calls).toHaveLength(2);
  });

  it("a saved row with a broken result (DB JSON) is checked again → AI_BAD_RESPONSE", async () => {
    const taskId = crypto.randomUUID();
    await db.insert(aiCalls).values({
      taskId,
      kind: "SIMILAR_ITEM",
      promptVersion: "similar_item_v1",
      model: "claude-haiku-5-5",
      ok: true,
      result: { question: "", answer: "A", hint: "", criteria: "" },
      createdAt: new Date(),
    });
    const fake = fakeAnthropic(() => message(SIMILAR));

    expect(await runSimilarItem(deps(fake.client), input(taskId))).toEqual({ ok: false, code: "AI_BAD_RESPONSE", message: expect.any(String) });
    expect(fake.calls).toHaveLength(0);
  });

  it("uses the budget: exceeded → BUDGET_EXCEEDED and no call", async () => {
    vi.mocked(reserveAiCall).mockResolvedValue("exceeded");
    const fake = fakeAnthropic(() => message(SIMILAR));

    expect(await runSimilarItem(deps(fake.client), input())).toEqual({ ok: false, code: "BUDGET_EXCEEDED", message: expect.any(String) });
    expect(fake.calls).toHaveLength(0);
  });

  it("an AI error comes back as a code (never throws)", async () => {
    const fake = fakeAnthropic(() => message(SIMILAR, { stopReason: "refusal" }));
    expect(await runSimilarItem(deps(fake.client), input())).toEqual({ ok: false, code: "AI_REFUSED", message: expect.any(String) });
  });
});

describe("POST /api/web/lessons/:id/similar (real task, fake Claude)", () => {
  const SRC = { srcInstall: "i", srcSeq: 1 };
  const NOW = new Date("2026-11-13T03:00:00Z");

  async function seedLesson(status = "PENDING_REVIEW") {
    await db.insert(profiles).values({ id: "p4", nickname: "Na", grade: 4, ...SRC });
    await db.insert(lessons).values({
      id: "l1",
      profileId: "p4",
      subject: "TIENG_VIET",
      title: "Bài 1: Cây bàng",
      sourceText: "Giữa sân trường em có một cây bàng rất to.",
      status,
      extracted: true,
      createdAt: NOW,
      submittedAt: NOW,
      ...SRC,
    });
  }

  const body = (taskId: string = crypto.randomUUID()) => ({
    taskId,
    item: { question: " Cây bàng ở đâu? ", answer: "Giữa sân trường.", hint: "", criteria: "", sourceQuote: "", origin: "BOOK" },
    avoid: ["Cây bàng to hay nhỏ?"],
  });

  async function post(anthropic: Anthropic, payload: unknown, lessonId = "l1", route = "similar") {
    const app = mountForTest(webRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => NOW, anthropic });
    const text = JSON.stringify(payload);
    return app.request(
      `/api/web/lessons/${lessonId}/${route}`,
      { method: "POST", headers: { "content-type": "application/json", "content-length": String(Buffer.byteLength(text)) }, body: text },
      fakeEnv(),
      fakeCtx().ctx,
    );
  }

  it("200 with the item; the prompt has the child's grade, the lesson and the trimmed item", async () => {
    await seedLesson();
    const item = { question: "Cây bàng trong sân trường to hay nhỏ?", answer: "Cây bàng rất to.", hint: "Em đọc lại câu đầu.", criteria: "Nói được rất to." };
    const fake = fakeAnthropic(() => message(item));

    const res = await post(fake.client, body());

    expect(res.status).toBe(200);
    expect(WebSimilarAnswer.parse(await res.json())).toEqual({ item });
    const text = (fake.calls[0]!.params.messages[0]!.content as { text: string }[])[0]!.text;
    expect(text).toContain("- Lớp: 4 (sách");
    expect(text).toContain("- Môn: Tiếng Việt");
    expect(text).toContain("- Bài: Bài 1: Cây bàng");
    expect(text).toContain("<bai_hoc>\nGiữa sân trường em có một cây bàng rất to.\n</bai_hoc>");
    expect(text).toContain("<cau_hoi>Cây bàng ở đâu?</cau_hoi>");
    expect((await db.select().from(aiCalls))[0]).toMatchObject({ kind: "SIMILAR_ITEM", deviceId: null, ok: true });
  });

  it("an empty answer from Claude → 502 AI_BAD_RESPONSE", async () => {
    await seedLesson();
    const fake = fakeAnthropic(() => message({ question: "Q?", answer: " ", hint: "", criteria: "" }));

    const res = await post(fake.client, body());

    expect(res.status).toBe(502);
    expect(ErrorBody.parse(await res.json()).code).toBe("AI_BAD_RESPONSE");
  });

  it.each([
    { prompt: "Tạo câu phép nhân", existingQuestions: [], types: ["text"] },
    { prompt: "", existingQuestions: ["Câu hiện có?"], types: ["image", "text"] },
    { prompt: "Tạo câu phép nhân", existingQuestions: ["Câu hiện có?"], types: ["image", "text"] },
  ])("generates draft items with the expected inputs ($types)", async ({ prompt, existingQuestions, types }) => {
    await seedLesson();
    await db.insert(lessonPages).values({ id: "page-1", lessonId: "l1", pageOrder: 1, ...SRC });
    const fake = fakeAnthropic(() => message({
      items: [SIMILAR, { ...SIMILAR, question: SIMILAR.question.toUpperCase() }],
    }));
    const payload = { taskId: crypto.randomUUID(), subject: "TOAN", prompt, existingQuestions, limit: 4 };
    const send = () => post(fake.client, payload, "l1", "generate-review");
    const response = await send();

    expect(response.status).toBe(200);
    expect(WebGenerateReviewAnswer.parse(await response.json())).toEqual({ items: [SIMILAR] });
    expect(await send().then((retry) => retry.json())).toEqual({ items: [SIMILAR] });
    expect(fake.calls).toHaveLength(1);
    const content = fake.calls[0]!.params.messages[0]!.content as { type: string; text: string }[];
    expect(content.map((block) => block.type)).toEqual(types);
    expect(content.at(-1)!.text).toContain(JSON.stringify(prompt));
    expect(await db.select().from(lessonDrafts)).toEqual([]);
  });

  it("drops a generated item with an empty answer and items over the limit, keeps the good ones", async () => {
    await seedLesson();
    const good = (n: number) => ({ ...SIMILAR, question: `Câu ${n}: ${SIMILAR.question}` });
    // 10 items from Claude: item 2 has an empty answer after trim, and there are more than 8.
    const fake = fakeAnthropic(() => message({
      items: [good(1), { ...good(2), answer: "  " }, ...[3, 4, 5, 6, 7, 8, 9, 10].map(good)],
    }));
    const response = await post(fake.client, {
      taskId: crypto.randomUUID(), subject: "TOAN", prompt: "Tạo câu phép nhân", existingQuestions: [], limit: 8,
    }, "l1", "generate-review");

    expect(response.status).toBe(200);
    const { items } = WebGenerateReviewAnswer.parse(await response.json());
    expect(items.map((item) => item.question.split(":")[0])).toEqual(
      ["Câu 1", "Câu 3", "Câu 4", "Câu 5", "Câu 6", "Câu 7", "Câu 8", "Câu 9"],
    );
    expect((await db.select().from(aiCalls))[0]).toMatchObject({ kind: "GENERATE_REVIEW_ITEMS", ok: true });
  });

  it("rejects a blank prompt with no complete question before calling AI", async () => {
    await seedLesson();
    const fake = fakeAnthropic(() => message({ items: [SIMILAR] }));
    const response = await post(fake.client, {
      taskId: crypto.randomUUID(), subject: "TOAN", prompt: "  ", existingQuestions: [], limit: 4,
    }, "l1", "generate-review");
    expect(response.status).toBe(400);
    expect(fake.calls).toHaveLength(0);
  });

  it("budget used up → 429 BUDGET_EXCEEDED; a blank item after trim → 400 with no AI call", async () => {
    await seedLesson();
    const fake = fakeAnthropic(() => message({ question: "Q?", answer: "A", hint: "", criteria: "" }));
    vi.mocked(reserveAiCall).mockResolvedValue("exceeded");
    const budget = await post(fake.client, body());
    expect(budget.status).toBe(429);
    expect(ErrorBody.parse(await budget.json()).code).toBe("BUDGET_EXCEEDED");

    const blank = await post(fake.client, { ...body(), item: { ...body().item, question: "   " } });
    expect(blank.status).toBe(400);
    expect(fake.calls).toHaveLength(0);
  });
});
