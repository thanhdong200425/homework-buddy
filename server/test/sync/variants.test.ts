// Review variants on the server (CONTRACT.md §18): the decision, the web routes, pull and push.
// The cron that makes variants is tested in test/review/variants.test.ts.
import { eq, sql } from "drizzle-orm";
import { DecisionAnswer, ErrorBody, PullAnswer } from "../../src/shared/api";
import { HelpDetail, HelpList, KidReviewQueue, LessonDetail, ReviewSessionDetail } from "../../src/shared/web-api";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { applyDecision } from "../../src/worker/decisions";
import { VARIANTS_FLAG } from "../../src/worker/review/variant-store";
import { syncRoutes } from "../../src/worker/sync/routes";
import { webRoutes } from "../../src/worker/web/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { DEVICE, jsonInit, NOW, pushBody, q, resetDb, room, testDeps, U } from "./support";

vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/stats/streak", () => import("./fakes/streak"));
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn(), runSimilarItem: vi.fn() }));
vi.mock("../../src/worker/notify/telegram", () => ({ messageFor: vi.fn(async () => null), queueNotification: vi.fn() }));

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const SRC = { srcInstall: "test-install", srcSeq: 1 };

let db: Db;
let env: ReturnType<typeof fakeEnv>;

type ItemRow = typeof s.reviewItems.$inferInsert;
type VariantRow = typeof s.reviewVariants.$inferInsert;

function item(id: string, over: Partial<ItemRow> = {}): ItemRow {
  return {
    id, lessonId: "l1", profileId: "p1", position: 0, question: `Gốc ${id}`, answer: "45", hint: "", criteria: "",
    sourceQuote: "", origin: "BOOK", box: 1, dueDate: null, lastResultCorrect: null, createdOrder: 1, ...over,
  };
}

function variant(id: string, itemId: string, position: number, status: string, over: Partial<VariantRow> = {}): VariantRow {
  return {
    id, itemId, profileId: "p1", lessonId: "l1", position, question: `Biến thể ${id}`, answer: `Đáp án ${id}`,
    hint: `Gợi ý ${id}`, criteria: "", expression: "", status, createdAt: new Date("2026-11-11T05:00:00Z"), ...over,
  };
}

const dto = (id: string, itemId: string, position: number) => ({
  id, itemId, position, question: `Biến thể ${id}`, answer: `Đáp án ${id}`, hint: `Gợi ý ${id}`, criteria: "",
});

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  vi.clearAllMocks();
  await db.insert(s.profiles).values({ id: "p1", nickname: "Bin", grade: 2, ...SRC });
  await db.insert(s.lessons).values({
    id: "l1", profileId: "p1", subject: "TOAN", title: "Phép cộng", status: "READY", createdAt: NOW, sourceText: "", extracted: true, ...SRC,
  });
  await db.insert(s.reviewItems).values([item("i1", { dueDate: "2026-11-12", lastResultCorrect: true }), item("i2", { position: 1 })]);
  await db.insert(s.reviewVariants).values([
    variant("v1", "i1", 1, "READY"),
    variant("v2", "i1", 2, "PENDING"),
    variant("v3", "i2", 1, "REJECTED", { decidedAt: new Date("2026-11-11T06:00:00Z"), decidedBy: "web" }),
  ]);
});

function web(now = NOW) {
  return mountForTest(webRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => now });
}

async function call(path: string, init: RequestInit = { method: "GET" }, now = NOW) {
  return web(now).request(`/api/web${path}`, init, env, fakeCtx().ctx);
}

async function decideOk(variantId: string, decisionId: string, action: "APPROVE" | "REJECT") {
  const res = await call(`/review-variants/${variantId}`, jsonInit("POST", { decisionId, action }));
  expect(res.status).toBe(200);
  return DecisionAnswer.parse(await res.json());
}

const feedCount = async () => (await db.select().from(s.changeFeed)).length;

describe("variant.decide (POST /api/web/review-variants/:id)", () => {
  it("APPROVE: the variant becomes READY, the change lists every READY variant of the item", async () => {
    const answer = await decideOk("v2", uuid(1), "APPROVE");
    expect(answer.applied).toBe(true);
    expect(answer.change?.change).toEqual({ kind: "REVIEW_VARIANTS_CHANGED", itemId: "i1", variants: [dto("v1", "i1", 1), dto("v2", "i1", 2)] });
    const [row] = await db.select().from(s.reviewVariants).where(eq(s.reviewVariants.id, "v2"));
    expect(row).toMatchObject({ status: "READY", decidedBy: "web", decidedAt: NOW });
    expect(env.HB_KV.data.get("head")).toBe(String(answer.change?.seq));
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(false);
  });

  it("REJECT: the variant becomes REJECTED, the change keeps the other READY ones, and the cron flag is set", async () => {
    const answer = await decideOk("v2", uuid(2), "REJECT");
    expect(answer.change?.change).toEqual({ kind: "REVIEW_VARIANTS_CHANGED", itemId: "i1", variants: [dto("v1", "i1", 1)] });
    const [row] = await db.select().from(s.reviewVariants).where(eq(s.reviewVariants.id, "v2"));
    expect(row?.status).toBe("REJECTED");
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(true);
  });

  it("a variant that is not PENDING: applied = false, no feed row, no change", async () => {
    for (const id of ["v1", "v3"]) {
      expect(await decideOk(id, uuid(id === "v1" ? 3 : 4), "REJECT")).toEqual({ applied: false, change: null, message: null });
    }
    expect(await feedCount()).toBe(0);
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(false);
    const [row] = await db.select().from(s.reviewVariants).where(eq(s.reviewVariants.id, "v1"));
    expect(row?.status).toBe("READY");
  });

  it("the same decisionId again gives the same answer; another decision on it then changes nothing", async () => {
    const first = await decideOk("v2", uuid(5), "APPROVE");
    expect(await decideOk("v2", uuid(5), "APPROVE")).toEqual(first);
    expect(await decideOk("v2", uuid(6), "REJECT")).toEqual({ applied: false, change: null, message: null });
    expect(await feedCount()).toBe(1);
  });

  it("404 for an unknown variant, 400 for a bad body", async () => {
    const missing = await call("/review-variants/nope", jsonInit("POST", { decisionId: uuid(7), action: "APPROVE" }));
    expect(missing.status).toBe(404);
    expect(ErrorBody.parse(await missing.json()).code).toBe("NOT_FOUND");
    const bad = await call("/review-variants/v2", jsonInit("POST", { decisionId: uuid(8), action: "EDIT" }));
    expect(bad.status).toBe(400);
  });

  it("the tablet cannot send it: the device decisions route answers 400", async () => {
    const tablet = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
    const res = await tablet.request(
      "/api/device/decisions",
      jsonInit("POST", { kind: "variant.decide", decisionId: uuid(9), variantId: "v2", action: "APPROVE" }),
      env,
      fakeCtx().ctx,
    );
    expect(res.status).toBe(400);
    expect(ErrorBody.parse(await res.json()).code).toBe("INVALID_BODY");
    const [row] = await db.select().from(s.reviewVariants).where(eq(s.reviewVariants.id, "v2"));
    expect(row?.status).toBe("PENDING");
  });
});

describe("other decisions (CONTRACT.md §18)", () => {
  const manage = (n: number, itemId: string) =>
    call(`/lessons/l1/review-items/${itemId}`, jsonInit("POST", { decisionId: uuid(n), action: "RETIRE" }));

  it("RETIRE from the web sets retired_by_parent; a second RETIRE changes nothing", async () => {
    const res = await manage(10, "i1");
    expect(res.status).toBe(200);
    const answer = DecisionAnswer.parse(await res.json());
    expect(answer.change?.change).toEqual({
      kind: "REVIEW_ITEM_MANAGED",
      queue: { itemId: "i1", retired: true, skipRevision: 0, skippedRevision: 0, retiredByParent: true },
    });
    const [row] = await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "i1"));
    expect(row).toMatchObject({ retired: true, retiredByParent: true });
    expect(DecisionAnswer.parse(await (await manage(11, "i1")).json()).applied).toBe(false);
  });

  it("RETIRE of an item the schedule retired already: applied = false, retired_by_parent stays false", async () => {
    await db.update(s.reviewItems).set({ retired: true }).where(eq(s.reviewItems.id, "i2"));
    const answer = DecisionAnswer.parse(await (await manage(12, "i2")).json());
    expect(answer).toEqual({ applied: false, change: null, message: null });
    const [row] = await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "i2"));
    expect(row).toMatchObject({ retired: true, retiredByParent: false });
  });

  it("lesson.approve sets the cron flag", async () => {
    await db.insert(s.lessons).values({
      id: "l2", profileId: "p1", subject: "TIENG_VIET", title: "Bài 2", status: "PENDING_REVIEW", createdAt: NOW, sourceText: "", extracted: true, ...SRC,
    });
    const result = await applyDecision(testDeps(db, env), {
      kind: "lesson.approve", decisionId: uuid(13), lessonId: "l2", title: "Bài 2", subject: "TIENG_VIET",
      items: [{ id: "n1", question: "Q?", answer: "A", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" }],
    }, "web");
    expect(result.kind).toBe("applied");
    expect(env.HB_KV.data.has(VARIANTS_FLAG)).toBe(true);
  });
});

describe("web pages", () => {
  async function addAttempt(id: string, itemId: string, at: string, variantId: string | null = null) {
    await db.insert(s.reviewSessions).values({ id: `rs-${id}`, profileId: "p1", startedAt: new Date(at), completedAt: new Date(at), ...SRC })
      .onConflictDoNothing();
    await db.insert(s.reviewAttempts).values({
      id, sessionId: `rs-${id}`, itemId, answer: "45", source: "TYPED", verdict: "CORRECT", note: "", at: new Date(at), variantId, ...SRC,
    });
  }

  it("review queue: bonus cards after the due cards, the pending line, and no bonus card with an answer today", async () => {
    // Bonus candidates: retired by the schedule, wrong once, last due date at most 14 days ago, a READY variant.
    await db.insert(s.reviewItems).values([
      item("b1", { retired: true, everWrong: true, dueDate: "2026-11-05", lastResultCorrect: true, createdOrder: 5 }),
      item("b2", { retired: true, everWrong: true, dueDate: "2026-11-06", lastResultCorrect: true, createdOrder: 6 }),
      item("old", { retired: true, everWrong: true, dueDate: "2026-10-28", lastResultCorrect: true }), // 15 days ago
      item("parent", { retired: true, everWrong: true, retiredByParent: true, dueDate: "2026-11-06" }),
      item("no-variant", { retired: true, everWrong: true, dueDate: "2026-11-06" }),
    ]);
    await db.insert(s.reviewVariants).values([
      variant("b1-v", "b1", 1, "READY"),
      variant("b2-v", "b2", 1, "READY"),
      variant("old-v", "old", 1, "READY"),
      variant("parent-v", "parent", 1, "READY"),
      variant("nv-v", "no-variant", 1, "PENDING"),
    ]);
    const queue = async () => {
      const res = await call("/kids/p1/review-queue");
      expect(res.status).toBe(200);
      return KidReviewQueue.parse(await res.json());
    };
    const first = await queue();
    expect(first.items.map((i) => [i.id, i.nextPosition, i.bonus ?? false])).toEqual([
      ["i2", 1, false], // new
      ["i1", 2, false], // due today
      ["b1", 3, true],
      ["b2", 4, true],
    ]);
    expect(first.pendingVariants).toEqual([{ lessonId: "l1", lessonTitle: "Phép cộng", subject: "TOAN", count: 2 }]);

    // b1 answered today (00:30 Vietnam time): not a bonus card, and it uses one slot.
    // b2 answered yesterday (23:30 Vietnam time): still a bonus card.
    await addAttempt("a-b1", "b1", "2026-11-11T17:30:00Z");
    await addAttempt("a-b2", "b2", "2026-11-11T16:30:00Z");
    expect((await queue()).items.map((i) => [i.id, i.bonus ?? false])).toEqual([["i2", false], ["i1", false], ["b2", true]]);

    // Three items answered today: 5 − 2 due − 3 = 0 slots.
    await addAttempt("a-x", "i1", "2026-11-12T01:00:00Z");
    await addAttempt("a-y", "i2", "2026-11-12T01:00:00Z");
    expect((await queue()).items.some((i) => i.bonus)).toBe(false);
  });

  it("lesson detail lists the variants of a READY lesson; Duyệt then shows it READY", async () => {
    const before = LessonDetail.parse(await (await call("/lessons/l1")).json());
    expect(before.variants?.map((v) => [v.id, v.itemId, v.position, v.status, v.decidedAt])).toEqual([
      ["v1", "i1", 1, "READY", null],
      ["v2", "i1", 2, "PENDING", null],
      ["v3", "i2", 1, "REJECTED", "2026-11-11T06:00:00.000Z"],
    ]);
    expect(before.variants?.[0]).toEqual({ ...dto("v1", "i1", 1), status: "READY", createdAt: "2026-11-11T05:00:00.000Z", decidedAt: null, openFlag: null });
    await decideOk("v2", uuid(20), "APPROVE");
    const after = LessonDetail.parse(await (await call("/lessons/l1")).json());
    expect(after.variants?.find((v) => v.id === "v2")).toMatchObject({ status: "READY", decidedAt: NOW.toISOString() });
  });

  it("help request about a variant: the list and the detail show the variant question, and the root", async () => {
    await db.insert(s.helpRequests).values({
      id: "hx", profileId: "p1", sessionId: null, questionId: null, reviewItemId: "i1", reviewSessionId: "rs-a1", reviewVariantId: "v1",
      reason: "REVIEW_EXPLAIN", status: "OPEN", createdAt: new Date("2026-11-12T02:20:00Z"), seenByKid: false, ...SRC,
    });
    const list = HelpList.parse(await (await call("/help")).json());
    expect(list.requests.find((r) => r.id === "hx")?.review).toEqual({ lessonTitle: "Phép cộng", question: "Biến thể v1" });
    const detail = HelpDetail.parse(await (await call("/help/hx")).json());
    expect(detail.review?.item?.question).toBe("Gốc i1");
    expect(detail.review?.variant).toEqual({ id: "v1", question: "Biến thể v1", answer: "Đáp án v1", hint: "Gợi ý v1", criteria: "" });
  });

  it("review session detail shows the variant question and answer the card showed", async () => {
    await addAttempt("a1", "i1", "2026-11-12T02:01:00Z", "v1");
    await db.insert(s.reviewAttempts).values({
      id: "a2", sessionId: "rs-a1", itemId: "i2", answer: "45", source: "TYPED", verdict: "INCORRECT", note: "", at: new Date("2026-11-12T02:02:00Z"), ...SRC,
    });
    const detail = ReviewSessionDetail.parse(await (await call("/review-sessions/rs-a1")).json());
    expect(detail.attempts.map((a) => [a.id, a.question, a.expectedAnswer])).toEqual([
      ["a1", "Biến thể v1", "Đáp án v1"],
      ["a2", "Gốc i2", "45"],
    ]);
  });
});

describe("pull (variants=1|restore)", () => {
  const pullWith = async (after: number, query = "") => {
    const app = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
    const res = await app.request(`/api/device/sync/pull?after=${after}${query}`, { method: "GET" }, env, fakeCtx().ctx);
    expect(res.status).toBe(200);
    return PullAnswer.parse(await res.json());
  };

  it("an older tablet never gets REVIEW_VARIANTS_CHANGED, but its cursor moves past it", async () => {
    const answer = await decideOk("v2", uuid(30), "APPROVE");
    const seq = answer.change?.seq ?? 0;
    expect(await pullWith(0)).toEqual({ changes: [], cursor: seq });
    expect(await pullWith(0, "&reviewQueue=1")).toEqual({ changes: [], cursor: seq });
    const upgraded = await pullWith(0, "&variants=1");
    expect(upgraded.changes.map((c) => c.change.kind)).toEqual(["REVIEW_VARIANTS_CHANGED"]);
    expect(upgraded.reviewVariants).toBeUndefined();
  });

  it("restore (also on the KV fast path): every READY variant of READY lessons", async () => {
    await db.insert(s.lessons).values({
      id: "l9", profileId: "p1", subject: "TOAN", title: "Chờ duyệt", status: "PENDING_REVIEW", createdAt: NOW, sourceText: "", extracted: true, ...SRC,
    });
    await db.insert(s.reviewVariants).values(variant("v9", "i9", 1, "READY", { lessonId: "l9" }));
    env.HB_KV.data.set("head", "5");
    const answer = await pullWith(5, "&variants=restore");
    expect(answer.changes).toEqual([]);
    expect(answer.reviewVariants).toEqual([dto("v1", "i1", 1)]);
  });

  it("restore after the last page: the list comes with the changes", async () => {
    await decideOk("v2", uuid(31), "APPROVE");
    const answer = await pullWith(0, "&variants=restore");
    expect(answer.changes).toHaveLength(1);
    expect(answer.reviewVariants).toEqual([dto("v1", "i1", 1), dto("v2", "i1", 2)]);
  });
});

describe("push (Room v8 columns)", () => {
  const day = (iso: string) => Date.parse(`${iso}T00:00:00Z`) / 86_400_000;

  async function push(rows: Parameters<typeof pushBody>[0]) {
    const app = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
    const res = await app.request("/api/device/sync/push", jsonInit("POST", pushBody(rows)), env, fakeCtx().ctx);
    expect(res.status).toBe(200);
  }

  it("review_items: ever_wrong only turns on, bonus_date only moves later, retired_by_parent is never written", async () => {
    const itemRow = (seq: number, over: Record<string, unknown>) =>
      U("review_items", room.schedule("i1", { box: 2, dueDate: day("2026-11-13"), ...over }), seq);
    const read = async () => (await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "i1")))[0];

    await push([itemRow(5, { everWrong: 1, bonusDate: day("2026-11-10"), retiredByParent: 1 })]);
    expect(await read()).toMatchObject({ everWrong: true, bonusDate: "2026-11-10", retiredByParent: false });
    // A newer row with the flag off and an older bonus date: the merge keeps the larger values.
    await push([itemRow(6, { everWrong: 0, bonusDate: day("2026-11-08") })]);
    expect(await read()).toMatchObject({ everWrong: true, bonusDate: "2026-11-10", srcSeq: 6 });
    // An older app sends neither column.
    await push([itemRow(7, {})]);
    expect(await read()).toMatchObject({ everWrong: true, bonusDate: "2026-11-10", srcSeq: 7 });
    await push([itemRow(8, { bonusDate: day("2026-11-12") })]);
    expect(await read()).toMatchObject({ bonusDate: "2026-11-12" });
  });

  it("review_attempts store variantId; help_requests keep reviewVariantId when a later row has none", async () => {
    await push([
      U("review_sessions", room.reviewSession("rs1", "p1"), 1),
      U("review_attempts", room.reviewAttempt("ra1", "rs1", "i1", { variantId: "v1" }), 2),
      U("review_attempts", room.reviewAttempt("ra2", "rs1", "i2"), 3),
      U("help_requests", room.help("hx", "p1", null, null, { reason: "REVIEW_EXPLAIN", reviewItemId: "i1", reviewSessionId: "rs1", reviewVariantId: "v1" }), 4),
    ]);
    expect(await q(db, sql`SELECT id, variant_id FROM review_attempts ORDER BY id`)).toEqual([
      { id: "ra1", variant_id: "v1" },
      { id: "ra2", variant_id: null },
    ]);
    await push([U("help_requests", room.help("hx", "p1", null, null, { reason: "REVIEW_EXPLAIN", reviewItemId: "i1", reviewSessionId: "rs1", seenByKid: 1 }), 5)]);
    expect(await q(db, sql`SELECT review_variant_id, seen_by_kid FROM help_requests`)).toEqual([{ review_variant_id: "v1", seen_by_kid: true }]);
  });
});
