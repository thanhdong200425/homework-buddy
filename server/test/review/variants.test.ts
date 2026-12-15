// The variant cron (CONTRACT.md §18): which items it picks, the math check, the feed row, Telegram,
// the failure counter and the KV flag. A fake Anthropic client: no real Claude call, no cost.
import { eq, sql } from "drizzle-orm";
import type { MessageCreateParamsNonStreaming } from "@anthropic-ai/sdk/resources/messages";
import { reserveAiCall } from "../../src/worker/ai/budget";
import { MAX_VARIANTS_PER_CALL, REVIEW_VARIANTS_TASK, VariantsChecked } from "../../src/worker/ai/task-defs";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import type { Deps } from "../../src/worker/env";
import { queueNotification } from "../../src/worker/notify/telegram";
import { VARIANTS_FLAG, VARIANTS_PAUSED, VARIANTS_SEEDED } from "../../src/worker/review/variant-store";
import { generateVariants, runVariantsCron } from "../../src/worker/review/variants";
import { fakeAnthropic, type FakeHandler, message } from "../ai/fake-anthropic";
import { createTestDb } from "../helpers/db";
import { fakeCtx, fakeEnv } from "../helpers/fakes";

vi.mock("../../src/worker/ai/budget", () => ({ reserveAiCall: vi.fn(async () => "ok") }));
vi.mock("../../src/worker/notify/telegram", async (original) => ({
  ...(await original<typeof import("../../src/worker/notify/telegram")>()),
  queueNotification: vi.fn(async () => {}),
}));

const NOW = new Date("2026-11-12T03:00:00Z");
const SRC = { srcInstall: "test-install", srcSeq: 1 };

let db: Db;
let shared: Promise<Db> | null = null;
let env: ReturnType<typeof fakeEnv>;

beforeEach(async () => {
  shared ??= createTestDb().then((t) => t.db);
  db = await shared;
  await db.execute(sql`TRUNCATE profiles, lessons, review_items, review_variants, ai_calls, change_feed, notifications RESTART IDENTITY CASCADE`);
  env = fakeEnv();
  env.HB_KV.data.set(VARIANTS_FLAG, "1");
  vi.mocked(reserveAiCall).mockReset().mockResolvedValue("ok");
  vi.mocked(queueNotification).mockClear();
  await db.insert(s.profiles).values({ id: "p1", nickname: "Bin", grade: 2, ...SRC });
  await addLesson("math", "TOAN", "Phép cộng có nhớ");
});

async function addLesson(id: string, subject: string, title = "Bài", status = "READY") {
  await db.insert(s.lessons).values({ id, profileId: "p1", subject, title, status, createdAt: NOW, sourceText: "Bài đọc", extracted: true, ...SRC });
}

async function addItem(id: string, lessonId: string, over: Partial<typeof s.reviewItems.$inferInsert> = {}) {
  await db.insert(s.reviewItems).values({
    id, lessonId, profileId: "p1", position: 0, question: `Gốc ${id}`, answer: "45", hint: "", criteria: "", sourceQuote: "",
    origin: "BOOK", box: 1, dueDate: null, lastResultCorrect: null, createdOrder: 1, ...over,
  });
}

async function addVariants(itemId: string, lessonId: string, statuses: string[]) {
  await db.insert(s.reviewVariants).values(statuses.map((status, i) => ({
    id: `${itemId}-old-${i}`, itemId, profileId: "p1", lessonId, position: i + 1, question: `Cũ ${itemId} ${i}`, answer: "1", hint: "", criteria: "", status,
  })));
}

const v = (question: string, answer: string, expression = "") => ({ question, answer, hint: "Gợi ý", criteria: "Đúng số", expression });

function deps(handler: FakeHandler) {
  const fake = fakeAnthropic(handler);
  const d: Deps = { db, env, now: () => NOW, waitUntil: () => {}, anthropic: fake.client };
  return { deps: d, calls: fake.calls };
}

const promptOf = (params: MessageCreateParamsNonStreaming) => (params.messages[0]!.content as { text: string }[])[0]!.text;
const variantsOf = async (itemId: string) =>
  db.select().from(s.reviewVariants).where(eq(s.reviewVariants.itemId, itemId)).orderBy(s.reviewVariants.position);
const itemRow = async (id: string) => (await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, id)))[0]!;

describe("REVIEW_VARIANTS task", () => {
  it("uses review_variants_v1, 6000 tokens, no photos", () => {
    expect(REVIEW_VARIANTS_TASK).toMatchObject({ kind: "REVIEW_VARIANTS", prompt: "review_variants_v1", maxTokens: 6_000 });
    expect(REVIEW_VARIANTS_TASK.photoIds({} as never)).toEqual([]);
  });

  it("VariantsChecked trims, drops empty or bad variants, keeps the good ones, at most 3", () => {
    const parsed = VariantsChecked.parse({
      variants: [
        { question: "  12 + 5 = ?  ", answer: " 17 ", hint: " h ", criteria: " c ", expression: " 12 + 5 " },
        { question: "   ", answer: "3", hint: "", criteria: "", expression: "" },
        { question: "Q", answer: "", hint: "", criteria: "", expression: "" },
        { question: "Q", answer: "A" }, // missing fields
        v("A", "1"),
        v("B", "2"),
        v("C", "3"),
      ],
    });
    expect(parsed.variants).toEqual([
      { question: "12 + 5 = ?", answer: "17", hint: "h", criteria: "c", expression: "12 + 5" },
      v("A", "1"),
      v("B", "2"),
    ]);
    expect(parsed.variants).toHaveLength(MAX_VARIANTS_PER_CALL);
    expect(VariantsChecked.parse({ variants: [] }).variants).toEqual([]);
    expect(VariantsChecked.safeParse({}).success).toBe(false);
  });
});

describe("generateVariants", () => {
  it("math: READY when the code check agrees, DROP when not, PENDING without an expression", async () => {
    await addItem("i1", "math", { question: "27 + 18 = ?", answer: "45" });
    const { deps: d, calls } = deps(() => message({
      variants: [
        v("36 + 17 = ?", "53", "36 + 17"),
        v("28 + 15 = ?", "44", "28 + 15"), // wrong: 43
        v("Hình nào có 3 cạnh?", "Hình tam giác"),
      ],
    }));

    expect(await generateVariants(d)).toEqual({ items: 1, ready: 1, pending: 1, dropped: 1, failed: 0 });

    // The AI call: the prompt asks for 3 and lists the root question to avoid.
    expect(calls).toHaveLength(1);
    expect(calls[0]!.params.model).toBe("claude-haiku-5-5");
    expect(calls[0]!.params.max_tokens).toBe(6_000);
    expect(promptOf(calls[0]!.params)).toContain("soạn 3 câu");
    expect(promptOf(calls[0]!.params)).toContain("27 + 18 = ?");
    const [call] = await db.select().from(s.aiCalls);
    expect(call).toMatchObject({ kind: "REVIEW_VARIANTS", promptVersion: "review_variants_v1", ok: true, deviceId: null });

    const saved = await variantsOf("i1");
    expect(saved.map((x) => [x.position, x.question, x.status, x.expression])).toEqual([
      [1, "36 + 17 = ?", "READY", "36 + 17"],
      [2, "Hình nào có 3 cạnh?", "PENDING", ""],
    ]);
    expect(saved.every((x) => x.lessonId === "math" && x.profileId === "p1" && x.decidedAt === null)).toBe(true);

    // One feed row with the READY list only, from the server.
    const feed = await db.select().from(s.changeFeed);
    expect(feed).toHaveLength(1);
    expect(feed[0]).toMatchObject({ kind: "REVIEW_VARIANTS_CHANGED", targetId: "i1", source: "server" });
    expect(feed[0]!.payload).toEqual({
      kind: "REVIEW_VARIANTS_CHANGED",
      itemId: "i1",
      variants: [{ id: saved[0]!.id, itemId: "i1", position: 1, question: "36 + 17 = ?", answer: "53", hint: "Gợi ý", criteria: "Đúng số" }],
    });
    expect(env.HB_KV.data.get("head")).toBe(String(feed[0]!.seq));

    // One Telegram message for the PENDING one: count, lesson and link, no question text.
    expect(queueNotification).toHaveBeenCalledTimes(1);
    const [, n] = vi.mocked(queueNotification).mock.calls[0]!;
    expect(n.kind).toBe("VARIANT_REVIEW");
    expect(n.targetId).toBe(saved[1]!.id);
    expect(n.text).toContain("📝 Có 1 câu ôn mới chờ anh/chị duyệt");
    expect(n.text).toContain("Phép cộng có nhớ");
    expect(n.text).toContain("https://hb.example.workers.dev/lessons/math");
    expect(n.text).not.toContain("tam giác");
    expect(await itemRow("i1")).toMatchObject({ variantGenAt: NOW, variantGenFails: 0 });
  });

  it("other subjects: every variant is PENDING, no feed row; one message per lesson", async () => {
    await addLesson("tv", "TIENG_VIET", "Mùa thu");
    await addItem("t1", "tv", { createdOrder: 1 });
    await addItem("t2", "tv", { createdOrder: 2 });
    const { deps: d } = deps((params) => {
      const root = promptOf(params).includes("Gốc t1") ? "t1" : "t2";
      return message({ variants: [v(`Câu A ${root}`, "Đáp A", "1 + 1"), v(`Câu B ${root}`, "Đáp B")] });
    });
    expect(await generateVariants(d)).toEqual({ items: 2, ready: 0, pending: 4, dropped: 0, failed: 0 });
    expect((await variantsOf("t1")).map((x) => x.status)).toEqual(["PENDING", "PENDING"]);
    expect(await db.select().from(s.changeFeed)).toEqual([]);
    expect(queueNotification).toHaveBeenCalledTimes(1);
    expect(vi.mocked(queueNotification).mock.calls[0]![1].text).toContain("Có 4 câu ôn mới");
  });

  it("noVariantReviewMessageWhenBotOn: no Telegram message, one webhook ping instead (CONTRACT.md §21)", async () => {
    env = fakeEnv({ BOT_EMAIL: "bot@example.com", BOT_PASSWORD_HASH: "pbkdf2-sha256$1$a$b", GROK_ROUTINE_WEBHOOK_URL: "https://grok.example.com/hook" });
    const fetchMock = vi.fn(async () => new Response("{}", { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    try {
      await addLesson("tv", "TIENG_VIET", "Mùa thu");
      await addItem("t1", "tv", { createdOrder: 1 });
      const { deps: d } = deps(() => message({ variants: [v("Câu A", "Đáp A")] }));
      const pending: Promise<unknown>[] = [];
      d.waitUntil = (p) => void pending.push(p);
      expect(await generateVariants(d)).toMatchObject({ pending: 1 });
      await Promise.all(pending);
      expect(queueNotification).not.toHaveBeenCalled();
      expect(fetchMock).toHaveBeenCalledTimes(1);
      expect(JSON.parse((fetchMock.mock.calls[0] as unknown as [string, RequestInit])[1].body as string)).toEqual({
        reason: "VARIANT",
        link: "https://hb.example.workers.dev/lessons?status=READY",
      });
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it("picks at most 4 items in created order; skips English, retired, unapproved, full, failed and recent items", async () => {
    await addLesson("en", "TIENG_ANH");
    await addLesson("draft", "TOAN", "Bài", "PENDING_REVIEW");
    await addItem("en-1", "en", { createdOrder: 0 });
    await addItem("draft-1", "draft", { createdOrder: 0 });
    await addItem("retired", "math", { retired: true, createdOrder: 0 });
    await addItem("full", "math", { createdOrder: 0 });
    await addVariants("full", "math", ["READY", "PENDING", "READY"]);
    await addItem("six", "math", { createdOrder: 0 });
    await addVariants("six", "math", ["READY", "REJECTED", "REJECTED", "REJECTED", "REJECTED", "REJECTED"]);
    await addItem("failed", "math", { variantGenFails: 3, createdOrder: 0 });
    await addItem("recent", "math", { variantGenAt: new Date(NOW.getTime() - 30 * 60_000), createdOrder: 0 });
    await addItem("m5", "math", { createdOrder: 5 });
    await addItem("m2", "math", { createdOrder: 2, variantGenAt: new Date(NOW.getTime() - 2 * 60 * 60_000) });
    await addItem("m1b", "math", { createdOrder: 1 });
    await addItem("m1a", "math", { createdOrder: 1 });
    await addItem("m3", "math", { createdOrder: 3 });
    const order: string[] = [];
    const { deps: d } = deps((params) => {
      const id = /Gốc ([^<\s]+)/.exec(promptOf(params))?.[1] ?? "?";
      order.push(id);
      return message({ variants: [v(`Câu mới ${id}`, "Đáp", "")] });
    });
    const summary = await generateVariants(d);
    expect(order).toEqual(["m1a", "m1b", "m2", "m3"]);
    expect(summary.items).toBe(4);
    // m5 still needs variants: the flag stays for the next run.
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(true);
  });

  it("asks only for what is missing: min(3 − not rejected, 6 − all)", async () => {
    await addItem("i1", "math");
    await addVariants("i1", "math", ["READY", "REJECTED", "REJECTED", "REJECTED", "REJECTED"]);
    const { deps: d, calls } = deps(() => message({ variants: [v("1 + 2 = ?", "3", "1 + 2"), v("2 + 2 = ?", "4", "2 + 2")] }));
    await generateVariants(d);
    expect(promptOf(calls[0]!.params)).toContain("soạn 1 câu");
    expect(promptOf(calls[0]!.params)).toContain("Cũ i1 1"); // a REJECTED question is avoided too
    const saved = await variantsOf("i1");
    expect(saved).toHaveLength(6);
    expect(saved.at(-1)).toMatchObject({ position: 6, question: "1 + 2 = ?", status: "READY" });
  });

  it("does not save a question that repeats the root, an old variant, or another new one", async () => {
    await addItem("i1", "math", { question: "27 + 18 = ?" });
    await addVariants("i1", "math", ["PENDING"]);
    const { deps: d } = deps(() => message({
      variants: [v("  27  +  18 = ? ", "45", "27 + 18"), v("cũ I1 0", "1", ""), v("10 + 5 = ?", "15", "10 + 5"), v("10 + 5 = ?", "15", "10 + 5")],
    }));
    expect(await generateVariants(d)).toMatchObject({ ready: 1, pending: 0, dropped: 0 });
    expect((await variantsOf("i1")).map((x) => x.question)).toEqual(["Cũ i1 0", "10 + 5 = ?"]);
  });

  it("a run that saves nothing counts a failure; after 3 failures the item is left alone", async () => {
    await addItem("i1", "math");
    let now = NOW;
    const run = async (handler: FakeHandler) => {
      const { deps: d, calls } = deps(handler);
      d.now = () => now;
      const summary = await generateVariants(d);
      now = new Date(now.getTime() + 61 * 60_000); // the next try is allowed after one hour
      return { summary, calls };
    };
    // 1: every variant fails the math check.
    expect((await run(() => message({ variants: [v("1 + 1 = ?", "3", "1 + 1")] }))).summary).toMatchObject({ failed: 1, dropped: 1 });
    expect((await itemRow("i1")).variantGenFails).toBe(1);
    // 2: an answer that is not valid JSON (an AI error).
    expect((await run(() => message("not json"))).summary).toMatchObject({ failed: 1 });
    expect((await itemRow("i1")).variantGenFails).toBe(2);
    // The budget is used up: the run stops, no failure is counted, no AI call.
    vi.mocked(reserveAiCall).mockResolvedValueOnce("exceeded");
    const budget = await run(() => message({ variants: [] }));
    expect(budget.calls).toHaveLength(0);
    expect((await itemRow("i1")).variantGenFails).toBe(2);
    // The cron pauses for one hour (the KV key expires by itself).
    expect(env.HB_KV.data.get(VARIANTS_PAUSED)).toBe("1");
    expect(env.HB_KV.ttl.get(VARIANTS_PAUSED)).toBe(3600);
    // 3: an empty list.
    await run(() => message({ variants: [] }));
    expect((await itemRow("i1")).variantGenFails).toBe(3);
    // Left alone now, and nothing else needs variants: the flag goes away.
    const last = await run(() => message({ variants: [v("2 + 2 = ?", "4", "2 + 2")] }));
    expect(last.calls).toHaveLength(0);
    expect(await variantsOf("i1")).toEqual([]);
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(false);
  });

  it("a new taskId after a saved variant, so the next call is not answered from the cache", async () => {
    await addItem("i1", "math");
    let now = NOW;
    let n = 0;
    const { deps: d, calls } = deps(() => {
      n += 1;
      return message({ variants: [v(`${n} + 1 = ?`, String(n + 1), `${n} + 1`)] });
    });
    d.now = () => now;
    await generateVariants(d);
    now = new Date(now.getTime() + 61 * 60_000);
    await generateVariants(d);
    expect(calls).toHaveLength(2);
    expect((await variantsOf("i1")).map((x) => [x.position, x.question])).toEqual([[1, "1 + 1 = ?"], [2, "2 + 1 = ?"]]);
    expect((await db.select().from(s.aiCalls)).map((c) => c.taskId).sort()).toEqual(["variants:i1:0:0", "variants:i1:1:0"]);
  });
});

describe("runVariantsCron and the KV flag", () => {
  const noDb = () => vi.fn((): never => {
    throw new Error("Postgres was opened");
  });

  beforeEach(() => {
    env.HB_KV.data.set(VARIANTS_SEEDED, "1");
  });

  it("first run after the deploy: sets the flag once, so items approved before get variants too", async () => {
    env.HB_KV.data.delete(VARIANTS_SEEDED);
    env.HB_KV.data.delete(VARIANTS_FLAG);
    await addItem("old", "math");
    const close = vi.fn(async () => {});
    const opener = vi.fn(() => ({ db, close }));
    // The budget is used up, so the run stops before any AI call (the cron deps have no fake client).
    vi.mocked(reserveAiCall).mockResolvedValue("exceeded");
    await runVariantsCron(env, fakeCtx().ctx, opener);
    expect(opener).toHaveBeenCalledTimes(1);
    expect(close).toHaveBeenCalledTimes(1);
    expect(env.HB_KV.data.get(VARIANTS_SEEDED)).toBe("1");
    expect((await itemRow("old")).variantGenAt).not.toBeNull(); // the item was picked
    expect(env.HB_KV.data.get(VARIANTS_FLAG)).toBe("1"); // and still needs variants
    expect(await db.select().from(s.aiCalls)).toEqual([]);

    // The budget pause also stops the cron before Postgres.
    expect(env.HB_KV.ttl.get(VARIANTS_PAUSED)).toBe(3600);
    const paused = noDb();
    await runVariantsCron(env, fakeCtx().ctx, paused);
    expect(paused).not.toHaveBeenCalled();

    // Seeded already: after the pause, no flag means no Postgres, and the flag is not set again.
    env.HB_KV.data.delete(VARIANTS_PAUSED);
    env.HB_KV.data.delete(VARIANTS_FLAG);
    const second = noDb();
    await runVariantsCron(env, fakeCtx().ctx, second);
    expect(second).not.toHaveBeenCalled();
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(false);
  });

  it("paused (budget used up): returns without opening Postgres, the flag stays", async () => {
    env.HB_KV.data.set(VARIANTS_PAUSED, "1");
    const opener = noDb();
    await runVariantsCron(env, fakeCtx().ctx, opener);
    expect(opener).not.toHaveBeenCalled();
    expect(env.HB_KV.data.get(VARIANTS_FLAG)).toBe("1");
  });

  it("no flag: returns without opening Postgres", async () => {
    env.HB_KV.data.delete(VARIANTS_FLAG);
    const opener = noDb();
    await runVariantsCron(env, fakeCtx().ctx, opener);
    expect(opener).not.toHaveBeenCalled();
  });

  it("flag and nothing to do: opens Postgres once, deletes the flag, closes the connection", async () => {
    const close = vi.fn(async () => {});
    await runVariantsCron(env, fakeCtx().ctx, () => ({ db, close }));
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(false);
    expect(close).toHaveBeenCalledTimes(1);
  });

  it("the flag goes away only when every item has its 3 variants", async () => {
    await addItem("i1", "math");
    const { deps: d } = deps(() => message({ variants: [v("1 + 1 = ?", "2", "1 + 1"), v("Câu chữ", "Đáp")] }));
    await generateVariants(d);
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(true); // 2 of 3: one more next hour

    const later = deps(() => message({ variants: [v("3 + 3 = ?", "6", "3 + 3")] })).deps;
    later.now = () => new Date(NOW.getTime() + 61 * 60_000);
    await generateVariants(later);
    expect((await variantsOf("i1")).map((x) => x.status)).toEqual(["READY", "PENDING", "READY"]);
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(false);
  });
});
