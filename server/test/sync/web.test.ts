import { eq } from "drizzle-orm";
import type { z } from "zod";
import { AlreadyDecidedBody, DecisionAnswer, ErrorBody, PullAnswer } from "../../src/shared/api";
import {
  AiUsageReport,
  AppEventList,
  CheckSessionDetail,
  DeviceList,
  HelpDetail,
  HelpList,
  KidReviewQueue,
  LessonDetail,
  LessonList,
  Overview,
  ProfileList,
  ReviewSessionDetail,
  SessionList,
  Stats,
  WebSimilarAnswer,
} from "../../src/shared/web-api";
import { runSimilarItem } from "../../src/worker/ai/tasks";
import { listDevices, revokeDevice } from "../../src/worker/auth/devices";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { applyDecision } from "../../src/worker/decisions";
import { syncRoutes } from "../../src/worker/sync/routes";
import { webRoutes } from "../../src/worker/web/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { DEVICE, DEVICE_ID, jsonInit, NOW, pushBody, resetDb, room, testDeps, U } from "./support";

vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/stats/streak", () => import("./fakes/streak"));
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn(), runSimilarItem: vi.fn() }));
vi.mock("../../src/worker/notify/telegram", () => ({ messageFor: vi.fn(async () => null), queueNotification: vi.fn() }));
vi.mock("../../src/worker/auth/devices", () => ({
  listDevices: vi.fn(),
  revokeDevice: vi.fn(),
}));

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const deviceInfo = {
  id: DEVICE_ID,
  name: DEVICE.name,
  createdAt: "2026-11-01T00:00:00.000Z",
  lastSeenAt: null,
  lastSyncAt: NOW.toISOString(),
  revokedAt: null,
};

let db: Db;
let env: ReturnType<typeof fakeEnv>;

const draftItems = [
  { id: "d1", question: "Cây cần gì?", answer: "Nước", hint: "", criteria: "", sourceQuote: "Cây cần nước", origin: "BOOK" },
  { id: "d2", question: "Lá màu gì?", answer: "Xanh", hint: "", criteria: "", sourceQuote: "", origin: "GENERATED" },
];

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  vi.clearAllMocks();
  vi.mocked(listDevices).mockResolvedValue([deviceInfo]);
  vi.mocked(revokeDevice).mockImplementation(async (_db, id) => id === DEVICE_ID);
  await seed();
});

/** Kid data through the real push route, then server-only rows. */
async function seed() {
  const tablet = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
  const at = (iso: string) => Date.parse(iso);
  const rows = [
    U("profiles", room.profile("p1", { nickname: "Bin", grade: 2 }), 1),
    U("check_sessions", room.checkSession("s1", "p1", { startedAt: at("2026-11-12T01:00:00Z"), completedAt: at("2026-11-12T01:20:00Z") }), 2),
    U("photos", room.photo("ph2", "s1", "ANSWER"), 3),
    U("photos", room.photo("ph1", "s1", "TASK"), 4),
    U("questions", room.question("q1", "s1"), 5),
    U(
      "questions",
      room.question("q2", "s1", {
        questionIndex: 1,
        type: "READING",
        status: "CORRECT",
        outcome: "FIRST_TRY",
        mathJson: JSON.stringify({ left: "", op: "", right: "", result: "", blank: "NONE" }),
        confirmedAnswer: "màu vàng",
      }),
      6,
    ),
    U("attempts", room.attempt("a1", "q1"), 7),
    U("help_requests", room.help("h1", "p1", "s1", "q1"), 8),
    U("help_requests", room.help("hp", "p1", "s1", null, { reason: "UNREADABLE", createdAt: at("2026-11-12T01:30:00Z") }), 9),
    U("help_requests", room.help("h2", "p1", "s1", "q2", { createdAt: at("2026-11-12T01:40:00Z") }), 10),
    U("lessons", room.lesson("l1", "p1"), 11),
    U("lesson_pages", room.page("lp1", "l1", 7), 12),
    U("lesson_pages", room.page("lp2", "l1", 3), 13),
    U("lessons", room.lesson("l2", "p1", { title: "Bài 2" }), 14),
    U("review_sessions", room.reviewSession("rs1", "p1", { completedAt: at("2026-11-12T02:10:00Z") }), 15),
    U("app_events", room.appEvent("e1", { profileId: "p1" }), 16),
  ];
  const res = await tablet.request("/api/device/sync/push", jsonInit("POST", pushBody(rows)), env, fakeCtx().ctx);
  expect(res.status).toBe(200);

  await db.insert(s.lessonDrafts).values({
    lessonId: "l1",
    imageQuality: "CLEAR",
    subject: "TU_NHIEN_XA_HOI",
    title: "Cây xanh",
    sourceText: "Cây cần nước.",
    items: draftItems,
    taskId: uuid(900),
  });
  // l2 approved on the tablet: review items with server ids, then a review attempt on one of them.
  const approved = await applyDecision(
    testDeps(db, env),
    {
      kind: "lesson.approve",
      decisionId: uuid(901),
      lessonId: "l2",
      title: "Bài 2",
      subject: "TIENG_VIET",
      items: [{ id: "ri-1", question: "Q?", answer: "A", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" }],
    },
    DEVICE_ID,
  );
  expect(approved.kind).toBe("applied");
  await tablet.request(
    "/api/device/sync/push",
    jsonInit("POST", pushBody([U("review_attempts", room.reviewAttempt("ra1", "rs1", "ri-1"), 17)])),
    env,
    fakeCtx().ctx,
  );
  await db.insert(s.aiCalls).values([
    { taskId: "t1", kind: "READ", promptVersion: "read_v1", model: "claude-haiku-5-5", costMicroUsd: 1500, ok: true, createdAt: new Date("2026-11-12T01:00:00Z") },
    { taskId: "t2", kind: "GRADE", promptVersion: "grade_v1", model: "claude-haiku-5-5", costMicroUsd: 0, ok: false, errorCode: "AI_BUSY", createdAt: new Date("2026-11-12T01:05:00Z") },
  ]);
}

function web(now = NOW) {
  return mountForTest(webRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => now });
}

async function call(path: string, init: RequestInit = { method: "GET" }) {
  return web().request(`/api/web${path}`, init, env, fakeCtx().ctx);
}

async function getAs<T extends z.ZodType>(path: string, schema: T): Promise<z.infer<T>> {
  const res = await call(path);
  expect(res.status, path).toBe(200);
  return schema.parse(await res.json());
}

describe("web GET routes answer the web-api.ts shapes", () => {
  it("overview, history, stats, usage, events, profiles, devices", async () => {
    const overview = await getAs("/overview", Overview);
    expect(overview.kids).toEqual([
      {
        profileId: "p1",
        nickname: "Bin",
        grade: 2,
        animal: null,
        color: null,
        streakDays: 1,
        doneToday: true,
        lastSessionAt: "2026-11-12T02:00:00.000Z",
        pendingLessons: 1,
        openHelp: 3,
      },
    ]);
    expect(overview.devices).toEqual([deviceInfo]);

    const sessions = await getAs("/kids/p1/sessions", SessionList);
    expect(sessions.sessions.map((x) => [x.kind, x.id])).toEqual([
      ["REVIEW", "rs1"],
      ["CHECK", "s1"],
    ]);
    expect(sessions.nextBefore).toBeNull();
    await getAs("/kids/p1/stats", Stats);
    await getAs("/review-sessions/rs1", ReviewSessionDetail);
    const usage = await getAs("/ai-usage?days=7", AiUsageReport);
    expect(usage.daily).toEqual([{ day: "2026-11-12", calls: 2, errors: 1, costMicroUsd: 1500 }]);
    expect(usage.limits).toEqual({ dailyCalls: 300, monthlyUsd: 5 });
    expect(usage.errorsByCode).toEqual([{ code: "AI_BUSY", count: 1 }]);
    const events = await getAs("/app-events", AppEventList);
    expect(events.events).toEqual([
      { id: "e1", profileId: "p1", kind: "NETWORK", detail: "SocketTimeoutException", appVersion: "2.0.0", at: "2026-11-12T02:00:00.000Z" },
    ]);
    expect(await getAs("/profiles", ProfileList)).toEqual({ profiles: [{ id: "p1", nickname: "Bin", grade: 2, animal: null, color: null }] });
    expect(await getAs("/devices", DeviceList)).toEqual({ devices: [deviceInfo] });
  });

  it("check session detail: photos, questions with attempts and help, page-level help", async () => {
    const detail = await getAs("/check-sessions/s1", CheckSessionDetail);
    expect(detail).toMatchObject({ id: "s1", profileId: "p1", nickname: "Bin", completedAt: "2026-11-12T01:20:00.000Z" });
    expect(detail.photos).toEqual([
      { id: "ph1", kind: "TASK", url: "/api/web/photos/ph1" },
      { id: "ph2", kind: "ANSWER", url: "/api/web/photos/ph2" },
    ]);
    expect(detail.questions.map((x) => x.id)).toEqual(["q1", "q2"]);
    const q1 = detail.questions[0];
    expect(q1).toMatchObject({ status: "NEEDS_HELP", math: { result: "44" }, hints: ["Cộng hàng đơn vị trước"], wrongAttempts: 2 });
    expect(q1?.attempts).toEqual([{ id: "a1", answer: "44", source: "KEYPAD", correct: false, at: "2026-11-12T02:05:00.000Z" }]);
    expect(q1?.help).toMatchObject({ helpId: "h1", reason: "TOO_MANY_TRIES", status: "OPEN", verdict: null });
    expect(detail.pageHelp.map((h) => h.helpId)).toEqual(["hp"]);
  });

  it("review session detail joins the item and the lesson title", async () => {
    const detail = await getAs("/review-sessions/rs1", ReviewSessionDetail);
    expect(detail.attempts).toEqual([
      { id: "ra1", itemId: "ri-1", lessonTitle: "Bài 2", question: "Q?", expectedAnswer: "A", answer: "nước", source: "TYPED", verdict: "CORRECT", note: "", at: "2026-11-12T02:01:00.000Z" },
    ]);
  });

  it("400 for bad query values, 404 for unknown ids", async () => {
    for (const path of ["/lessons?status=DRAFT", "/help?status=x", "/kids/p1/stats?weeks=0", "/kids/p1/sessions?limit=500", "/kids/p1/sessions?before=nope", "/ai-usage?days=abc", "/app-events?limit=0"]) {
      expect((await call(path)).status, path).toBe(400);
    }
    for (const path of ["/kids/nobody/stats", "/kids/nobody/sessions", "/kids/nobody/review-queue", "/check-sessions/x", "/review-sessions/x", "/lessons/x", "/help/x"]) {
      const res = await call(path);
      expect(res.status, path).toBe(404);
      expect(ErrorBody.parse(await res.json()).code).toBe("NOT_FOUND");
    }
  });
});

describe("the child's next review queue", () => {
  it("shows all due cards as of Vietnam midnight and fills the next session after a skip", async () => {
    const source = { srcInstall: "test-install", srcSeq: 100 };
    await db.insert(s.profiles).values({ id: "p2", nickname: "An", grade: 4, ...source });
    await db.insert(s.lessons).values({
      id: "other-lesson", profileId: "p2", subject: "TOAN", title: "Bài khác",
      status: "READY", createdAt: NOW, sourceText: "", extracted: true, ...source,
    });
    const [sample] = await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "ri-1"));
    if (!sample) throw new Error("Missing review item");
    await db.update(s.reviewItems).set({ dueDate: "2026-11-12", lastResultCorrect: true }).where(eq(s.reviewItems.id, sample.id));
    await db.insert(s.reviewItems).values([
      { ...sample, id: "w-today", dueDate: "2026-11-12", lastResultCorrect: false },
      { ...sample, id: "w-old", dueDate: "2026-11-11", lastResultCorrect: false },
      { ...sample, id: "new-b", createdOrder: 1 },
      { ...sample, id: "new-a", createdOrder: 1 },
      { ...sample, id: "new-c", createdOrder: 2 },
      { ...sample, id: "future", dueDate: "2026-11-13", lastResultCorrect: false },
      { ...sample, id: "retired", retired: true },
      { ...sample, id: "pending-lesson", lessonId: "l1" },
      { ...sample, id: "other-child", lessonId: "other-lesson", profileId: "p2" },
    ]);
    const preview = async () => {
      const reply = await web(new Date("2026-11-11T17:30:00Z"))
        .request("/api/web/kids/p1/review-queue", { method: "GET" }, env, fakeCtx().ctx);
      expect(reply.status).toBe(200);
      return KidReviewQueue.parse(await reply.json()).items;
    };
    const showPositions = (items: Awaited<ReturnType<typeof preview>>) => items.map(({ id, nextPosition }) => [id, nextPosition]);
    expect(showPositions(await preview())).toEqual([
      ["w-old", 1], ["w-today", 2], ["new-a", 3], ["new-b", 4], ["new-c", 5], ["ri-1", null],
    ]);
    const skip = await call("/lessons/l2/review-items/w-old", jsonInit("POST", { decisionId: uuid(91), action: "SKIP_NEXT" }));
    expect(skip.status).toBe(200);
    const afterSkip = await preview();
    expect(showPositions(afterSkip)).toEqual([
      ["w-old", null], ["w-today", 1], ["new-a", 2], ["new-b", 3], ["new-c", 4], ["ri-1", 5],
    ]);
    expect(afterSkip[0]?.queue).toMatchObject({ skipRevision: 1, skippedRevision: 0 });
    const retire = await call("/lessons/l2/review-items/new-b", jsonInit("POST", { decisionId: uuid(92), action: "RETIRE" }));
    expect(retire.status).toBe(200);
    expect(showPositions(await preview())).toEqual([
      ["w-old", null], ["w-today", 1], ["new-a", 2], ["new-c", 3], ["ri-1", 4],
    ]);
  });
});

describe("the child's next review queue: English easy first (CONTRACT §19)", () => {
  it("sorts the picked English cards by level and never sends the answer", async () => {
    const source = { srcInstall: "test-install", srcSeq: 100 };
    await db.insert(s.lessons).values({
      id: "en-lesson", profileId: "p1", subject: "TIENG_ANH", title: "Unit 5",
      status: "READY", createdAt: NOW, sourceText: "", extracted: true, ...source,
    });
    const [sample] = await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "ri-1"));
    if (!sample) throw new Error("Missing review item");
    // ri-1 (the Math card) is not due today, so only the English cards are listed.
    await db.update(s.reviewItems).set({ dueDate: "2026-11-20" }).where(eq(s.reviewItems.id, sample.id));
    const en = (id: string, createdOrder: number, question: string, answer: string) =>
      ({ ...sample, id, lessonId: "en-lesson", createdOrder, question, answer });
    await db.insert(s.reviewItems).values([
      en("en-4", 1, "Sắp xếp thành câu: {en:time / it / What / is}", "What time is it"),
      en("en-2", 2, "{en:Monday} nghĩa là gì?", "thứ Hai"),
      en("en-1", 3, "{chon:Monday|Sunday|Friday} Em nghe được từ nào? {nghe:Monday}", "Monday"),
    ]);
    const reply = await web(new Date("2026-11-11T17:30:00Z"))
      .request("/api/web/kids/p1/review-queue", { method: "GET" }, env, fakeCtx().ctx);
    expect(reply.status).toBe(200);
    const raw = await reply.json() as { items: Record<string, unknown>[] };
    expect(raw.items.map(({ id, nextPosition }) => [id, nextPosition])).toEqual([["en-1", 1], ["en-2", 2], ["en-4", 3]]);
    for (const item of raw.items) expect(item).not.toHaveProperty("answer");
  });
});

describe("lessons", () => {
  it("skips once, allows a later skip, syncs to an upgraded tablet, and retires without losing history", async () => {
    const tablet = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
    const answerOf = async (id: number, action: "SKIP_NEXT" | "RETIRE") => {
      const response = await call("/lessons/l2/review-items/ri-1", jsonInit("POST", { decisionId: uuid(id), action }));
      expect(response.status).toBe(200);
      return DecisionAnswer.parse(await response.json());
    };
    const manage = async (id: number, action: "SKIP_NEXT" | "RETIRE") => (await answerOf(id, action)).change!;
    const feedRows = async () => (await db.select().from(s.changeFeed)).length;
    const pull = async (query: string) => {
      const response = await tablet.request(`/api/device/sync/pull?${query}`, { method: "GET" }, env, fakeCtx().ctx);
      return PullAnswer.parse(await response.json());
    };

    const skip = await manage(112, "SKIP_NEXT");
    expect(await manage(112, "SKIP_NEXT")).toEqual(skip);
    // A second skip while the first one is pending changes nothing: no feed row, no new KV head.
    const rowsBefore = await feedRows();
    const headBefore = await env.HB_KV.get("head");
    expect(await answerOf(113, "SKIP_NEXT")).toEqual({ applied: false, change: null, message: null });
    expect(await feedRows()).toBe(rowsBefore);
    expect(await env.HB_KV.get("head")).toBe(headBefore);
    expect((await getAs("/lessons/l2", LessonDetail)).items[0]?.queue).toMatchObject({ skipRevision: 1, skippedRevision: 0 });
    const old = await pull("after=0");
    expect(old.changes).toEqual([]);
    expect(old.cursor).toBeGreaterThanOrEqual(skip.seq);
    expect((await pull(`after=${old.cursor}&reviewQueue=restore`)).reviewQueue).toEqual([
      { itemId: "ri-1", skipRevision: 1, skippedRevision: 0, retired: false, retiredByParent: false },
    ]);

    const pushed = await tablet.request("/api/device/sync/push", jsonInit("POST", pushBody([
      U("review_items", room.schedule("ri-1", { skippedRevision: 1 }), 30),
    ])), env, fakeCtx().ctx);
    expect(pushed.status).toBe(200);
    const next = await manage(114, "SKIP_NEXT");
    expect(next.change).toMatchObject({ queue: { skipRevision: 2, skippedRevision: 1 } });
    expect((await pull(`after=${old.cursor}&reviewQueue=1`)).changes).toContainEqual(next);

    await manage(115, "RETIRE");
    // Retired already: a skip or a second retire changes nothing.
    expect((await answerOf(116, "SKIP_NEXT")).applied).toBe(false);
    expect((await answerOf(117, "RETIRE")).applied).toBe(false);
    const staleSchedule = await tablet.request("/api/device/sync/push", jsonInit("POST", pushBody([
      U("review_items", room.schedule("ri-1", { retired: 0, skippedRevision: 0 }), 31),
    ])), env, fakeCtx().ctx);
    expect(staleSchedule.status).toBe(200);
    const detail = await getAs("/lessons/l2", LessonDetail);
    expect(detail.items[0]?.queue).toMatchObject({ retired: true, skippedRevision: 1 });
    expect((await getAs("/review-sessions/rs1", ReviewSessionDetail)).attempts[0]).toMatchObject({ answer: "nước", question: "Q?" });
  });

  it("list and detail of a pending lesson: pages in tablet order, AI draft", async () => {
    const list = await getAs("/lessons", LessonList);
    expect(list.lessons.map((l) => l.id).sort()).toEqual(["l1"]);
    expect(list.lessons[0]).toMatchObject({ nickname: "Bin", status: "PENDING_REVIEW", extracted: true, pageCount: 2, itemCount: 2 });
    const ready = await getAs("/lessons?status=READY", LessonList);
    expect(ready.lessons).toMatchObject([{ id: "l2", itemCount: 1, pageCount: 0 }]);

    const detail = await getAs("/lessons/l1", LessonDetail);
    expect(detail.pages).toEqual([
      { id: "lp2", url: "/api/web/photos/lp2" },
      { id: "lp1", url: "/api/web/photos/lp1" },
    ]);
    expect(detail.draft).toEqual({ imageQuality: "CLEAR", items: draftItems });
    expect(detail.items).toEqual([]);
    expect(detail.lesson).toMatchObject({ sourceText: "Cây cần nước và ánh sáng.", reviewedAt: null, decidedBy: null });

    const decided = await getAs("/lessons/l2", LessonDetail);
    expect(decided.lesson.decidedBy).toBe(DEVICE.name);
    expect(decided.draft).toBeNull();
    expect(decided.items.map((i) => [i.id, i.box, i.dueDate])).toEqual([["ri-1", 1, null]]);
  });

  it("approve → DecisionAnswer; a second approve or a reject → 409 with the winner", async () => {
    const body = { decisionId: uuid(1), title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", items: draftItems };
    const res = await call("/lessons/l1/approve", jsonInit("POST", body));
    expect(res.status).toBe(200);
    const answer = DecisionAnswer.parse(await res.json());
    expect(answer.change?.change).toMatchObject({ kind: "LESSON_DECIDED", status: "READY", items: [{ id: "d1" }, { id: "d2" }] });

    const again = await call("/lessons/l1/approve", jsonInit("POST", { ...body, decisionId: uuid(2) }));
    expect(again.status).toBe(409);
    expect(AlreadyDecidedBody.parse(await again.json()).winner).toEqual(answer.change);
    const reject = await call("/lessons/l1/reject", jsonInit("POST", { decisionId: uuid(3) }));
    expect(reject.status).toBe(409);

    const detail = await getAs("/lessons/l1", LessonDetail);
    expect(detail.lesson).toMatchObject({ status: "READY", decidedBy: "web", reviewedAt: NOW.toISOString(), itemCount: 2 });
    expect(detail.draft).toBeNull();
    expect(detail.items.map((i) => i.id)).toEqual(["d1", "d2"]);
  });

  it("reject; bad bodies are 400", async () => {
    const res = await call("/lessons/l1/reject", jsonInit("POST", { decisionId: uuid(4) }));
    expect(DecisionAnswer.parse(await res.json()).change?.change).toMatchObject({ status: "REJECTED", items: [] });
    expect((await call("/lessons/l1/reject", jsonInit("POST", { decisionId: "x" }))).status).toBe(400);
    expect((await call("/lessons/l1/approve", jsonInit("POST", { decisionId: uuid(5), title: "", subject: "KHAC", items: [] }))).status).toBe(400);
    expect((await call("/lessons/l1/approve", { method: "POST", headers: { "content-length": "3" }, body: "{x}" })).status).toBe(400);
  });
});

describe("help requests", () => {
  it("list and detail with mathCheck (same rule as onMarkCorrect)", async () => {
    const list = await getAs("/help", HelpList);
    expect(list.requests.map((r) => r.id)).toEqual(["h1", "h2", "hp"]);
    expect(list.requests[0]).toMatchObject({ nickname: "Bin", questionLabel: "Bài 1", questionType: "ARITHMETIC" });
    expect(list.requests.find((r) => r.id === "hp")).toMatchObject({ questionLabel: null, questionType: null });

    const detail = await getAs("/help/h1", HelpDetail);
    expect(detail.grade).toBe(2);
    expect(detail.mathCheck).toEqual({ kind: "INCORRECT", expected: "45", line: "27 + 18 = 44" });
    expect(detail.question?.attempts).toHaveLength(1);
    expect(detail.photos.map((p) => p.id)).toEqual(["ph1", "ph2"]);
    expect(detail.request).toMatchObject({ sessionId: "s1", verdict: null, questionPatch: null, decidedBy: null });

    expect((await getAs("/help/h2", HelpDetail)).mathCheck).toBeNull(); // READING
    const page = await getAs("/help/hp", HelpDetail);
    expect(page.question).toBeNull();
    expect(page.mathCheck).toBeNull();
  });

  it("Đúng from the web, then Sai → 409; the detail shows the decision", async () => {
    const ok = await call("/help/h1/correct", jsonInit("POST", { decisionId: uuid(10) }));
    expect(ok.status).toBe(200);
    const wrong = await call("/help/h1/wrong", jsonInit("POST", { decisionId: uuid(11), note: "" }));
    expect(wrong.status).toBe(409);
    AlreadyDecidedBody.parse(await wrong.json());

    const detail = await getAs("/help/h1", HelpDetail);
    expect(detail.request).toMatchObject({ status: "RESOLVED", verdict: "CORRECT", decidedBy: "web", note: "", resolvedAt: NOW.toISOString() });
    expect(detail.request.questionPatch).toMatchObject({ status: "CORRECT", outcome: "BY_PARENT" });
    const resolved = await getAs("/help?status=RESOLVED", HelpList);
    expect(resolved.requests.map((r) => r.id)).toEqual(["h1"]);
  });

  it("Sai with a note, regrade (math, no AI), resolve-page; decided on the tablet shows the device name", async () => {
    const wrong = await call("/help/h2/wrong", jsonInit("POST", { decisionId: uuid(12), note: "Đọc lại" }));
    expect(DecisionAnswer.parse(await wrong.json()).change?.change).toMatchObject({ note: "Đọc lại" });

    const regrade = await call("/help/h1/regrade", jsonInit("POST", { decisionId: uuid(13), answer: "45" }));
    expect(DecisionAnswer.parse(await regrade.json()).change?.change).toMatchObject({ questionPatch: { status: "CORRECT", confirmedAnswer: "27 + 18 = 45" } });
    expect((await call("/help/h1/regrade", jsonInit("POST", { decisionId: uuid(14), answer: "" }))).status).toBe(400);

    const page = await call("/help/hp/resolve-page", jsonInit("POST", { decisionId: uuid(15), note: "Chụp lại" }));
    expect(page.status).toBe(200);

    await db.insert(s.helpRequests).values({ id: "h3", profileId: "p1", sessionId: "s1", questionId: "q1", reason: "KID_ASKED", status: "OPEN", createdAt: NOW, seenByKid: false, srcInstall: "i", srcSeq: 1 });
    await applyDecision(testDeps(db, env), { kind: "help.correct", decisionId: uuid(16), helpId: "h3" }, DEVICE_ID);
    expect((await getAs("/help/h3", HelpDetail)).request.decidedBy).toBe(DEVICE.name);
  });
});

describe("similar questions (CONTRACT §16.3)", () => {
  const SIMILAR = { question: "Cây cần gì để lớn?", answer: "Nước và ánh sáng.", hint: "Em đọc lại câu đầu.", criteria: "Nói được nước." };
  const usage = { inputTokens: 10, outputTokens: 5, costMicroUsd: 4, durationMs: 100, model: "claude-haiku-5-5" };
  const body = (over: Record<string, unknown> = {}) => ({
    taskId: uuid(30),
    item: { question: " Cây cần gì? ", answer: "Nước ", hint: "", criteria: "", sourceQuote: "Cây cần nước", origin: "BOOK" },
    avoid: ["Lá màu gì?"],
    ...over,
  });

  it("POST /lessons/:id/similar → 200 { item }; runSimilarItem gets the grade, the lesson and the trimmed item", async () => {
    vi.mocked(runSimilarItem).mockResolvedValueOnce({ ok: true, result: SIMILAR, usage });
    const res = await call("/lessons/l1/similar", jsonInit("POST", body()));
    expect(res.status).toBe(200);
    expect(WebSimilarAnswer.parse(await res.json())).toEqual({ item: SIMILAR });
    expect(runSimilarItem).toHaveBeenCalledWith(expect.anything(), {
      taskId: uuid(30),
      grade: 2,
      subject: "TU_NHIEN_XA_HOI",
      lessonTitle: "Cây xanh",
      lessonText: "Cây cần nước và ánh sáng.",
      item: { question: "Cây cần gì?", answer: "Nước", hint: "", criteria: "", sourceQuote: "Cây cần nước" },
      avoid: ["Lá màu gì?"],
    });
    // Nothing is saved: the lesson and its draft stay as they are.
    const detail = await getAs("/lessons/l1", LessonDetail);
    expect(detail.lesson.status).toBe("PENDING_REVIEW");
    expect(detail.draft?.items).toEqual(draftItems);
  });

  it("404 unknown lesson; 409 ALREADY_DECIDED without winner when not PENDING_REVIEW; 400 bad body", async () => {
    const unknown = await call("/lessons/nope/similar", jsonInit("POST", body()));
    expect(unknown.status).toBe(404);
    expect(ErrorBody.parse(await unknown.json()).code).toBe("NOT_FOUND");

    const ready = await call("/lessons/l2/similar", jsonInit("POST", body()));
    expect(ready.status).toBe(409);
    const json = (await ready.json()) as Record<string, unknown>;
    expect(json.code).toBe("ALREADY_DECIDED");
    expect("winner" in json).toBe(false);

    for (const bad of [body({ taskId: "not-a-uuid" }), body({ avoid: Array(31).fill("x") }), { taskId: uuid(31) }]) {
      expect((await call("/lessons/l1/similar", jsonInit("POST", bad))).status).toBe(400);
    }
    expect((await call("/lessons/l1/similar", jsonInit("POST", body({ item: { ...body().item, answer: "  " } })))).status).toBe(400);
    expect(runSimilarItem).not.toHaveBeenCalled();
  });

  it.each([
    ["BUDGET_EXCEEDED", 429],
    ["AI_BUSY", 503],
    ["AI_BAD_RESPONSE", 502],
    ["TASK_RUNNING", 409],
    ["INVALID_BODY", 400],
  ] as const)("an AI error %s → status %i with the error envelope", async (code, status) => {
    vi.mocked(runSimilarItem).mockResolvedValueOnce({ ok: false, code, message: "m" });
    const res = await call("/lessons/l1/similar", jsonInit("POST", body()));
    expect(res.status).toBe(status);
    expect(ErrorBody.parse(await res.json())).toEqual({ code, message: "m" });
  });

  it("GET /lessons/:id items carry similarOf after an approval with a SIMILAR item", async () => {
    const items = [
      draftItems[0],
      { id: uuid(32), question: "Cây cần gì để sống?", answer: "Nước", hint: "", criteria: "", sourceQuote: "Cây cần nước", origin: "SIMILAR", similarOf: "d1" },
    ];
    const res = await call("/lessons/l1/approve", jsonInit("POST", { decisionId: uuid(33), title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", items }));
    expect(res.status).toBe(200);
    const detail = await getAs("/lessons/l1", LessonDetail);
    expect(detail.items.map((i) => [i.id, i.origin, i.similarOf])).toEqual([
      ["d1", "BOOK", null],
      [uuid(32), "SIMILAR", "d1"],
    ]);
    expect((await getAs("/lessons/l2", LessonDetail)).items[0]?.similarOf).toBeNull();
  });
});

describe("explain requests (CONTRACT §16)", () => {
  /** A REVIEW_EXPLAIN request from the tablet, about ri-1 (lesson l2) in review session rs1. */
  async function pushExplain(id: string, over: Record<string, unknown> = {}) {
    const tablet = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
    const row = room.help(id, "p1", null, null, {
      reason: "REVIEW_EXPLAIN",
      reviewItemId: "ri-1",
      reviewSessionId: "rs1",
      createdAt: Date.parse("2026-11-12T02:20:00Z"),
      ...over,
    });
    const res = await tablet.request("/api/device/sync/push", jsonInit("POST", pushBody([U("help_requests", row, 40)])), env, fakeCtx().ctx);
    expect(res.status).toBe(200);
  }

  it("GET /help and /help/:id: the review fields for REVIEW_EXPLAIN, null for the other requests", async () => {
    await pushExplain("hx");
    const list = await getAs("/help", HelpList);
    expect(list.requests[0]).toMatchObject({
      id: "hx",
      reason: "REVIEW_EXPLAIN",
      questionLabel: null,
      questionType: null,
      review: { lessonTitle: "Bài 2", question: "Q?" },
    });
    expect(list.requests.filter((r) => r.id !== "hx").map((r) => r.review)).toEqual([null, null, null]);

    const detail = await getAs("/help/hx", HelpDetail);
    expect(detail.request).toMatchObject({ id: "hx", sessionId: null, review: { lessonTitle: "Bài 2", question: "Q?" } });
    expect(detail.question).toBeNull();
    expect(detail.photos).toEqual([]);
    expect(detail.mathCheck).toBeNull();
    expect(detail.review).toEqual({
      reviewSessionId: "rs1",
      lessonId: "l2",
      lessonTitle: "Bài 2",
      subject: "TIENG_VIET",
      item: { id: "ri-1", question: "Q?", answer: "A", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" },
      attempts: [{ answer: "nước", source: "TYPED", verdict: "CORRECT", note: "", at: "2026-11-12T02:01:00.000Z" }],
      variant: null,
    });
    expect((await getAs("/help/h1", HelpDetail)).review).toBeNull();
  });

  it("an unknown item: review with nulls and no attempts", async () => {
    await pushExplain("hx", { reviewItemId: "ri-gone" });
    const list = await getAs("/help", HelpList);
    expect(list.requests.find((r) => r.id === "hx")?.review).toEqual({ lessonTitle: null, question: null });
    const detail = await getAs("/help/hx", HelpDetail);
    expect(detail.review).toEqual({
      reviewSessionId: "rs1", lessonId: null, lessonTitle: null, subject: null, item: null, attempts: [], variant: null,
    });
  });

  it("POST /help/:id/explain: WRITTEN, then 409 with the winner; IN_PERSON; empty WRITTEN → 400; wrong request → 404", async () => {
    await pushExplain("hx");
    await pushExplain("hy");

    const blank = await call("/help/hx/explain", jsonInit("POST", { decisionId: uuid(40), mode: "WRITTEN", note: "  " }));
    expect(blank.status).toBe(400);
    expect(ErrorBody.parse(await blank.json()).code).toBe("INVALID_BODY");

    const ok = await call("/help/hx/explain", jsonInit("POST", { decisionId: uuid(41), mode: "WRITTEN", note: " Vì cây cần nước. " }));
    expect(ok.status).toBe(200);
    const answer = DecisionAnswer.parse(await ok.json());
    expect(answer.change?.change).toEqual({
      kind: "HELP_RESOLVED",
      helpId: "hx",
      questionId: null,
      note: "Vì cây cần nước.",
      resolvedAt: NOW.getTime(),
      questionPatch: null,
    });
    const again = await call("/help/hx/explain", jsonInit("POST", { decisionId: uuid(42), mode: "IN_PERSON", note: "" }));
    expect(again.status).toBe(409);
    expect(AlreadyDecidedBody.parse(await again.json()).winner).toEqual(answer.change);
    const detail = await getAs("/help/hx", HelpDetail);
    expect(detail.request).toMatchObject({ status: "RESOLVED", verdict: null, questionPatch: null, note: "Vì cây cần nước.", decidedBy: "web" });

    const inPerson = await call("/help/hy/explain", jsonInit("POST", { decisionId: uuid(43), mode: "IN_PERSON", note: "x" }));
    expect(DecisionAnswer.parse(await inPerson.json()).change?.change).toMatchObject({ helpId: "hy", note: "" });

    expect((await call("/help/h1/explain", jsonInit("POST", { decisionId: uuid(44), mode: "IN_PERSON", note: "" }))).status).toBe(404);
    expect((await call("/help/hp/explain", jsonInit("POST", { decisionId: uuid(45), mode: "IN_PERSON", note: "" }))).status).toBe(404);
    expect((await call("/help/hx/explain", jsonInit("POST", { decisionId: uuid(46), mode: "LATER", note: "" }))).status).toBe(400);
    expect((await call("/help/hx/explain", jsonInit("POST", { decisionId: uuid(47), mode: "WRITTEN", note: "x".repeat(1001) }))).status).toBe(400);
  });

  it("the old help routes answer 404 for a REVIEW_EXPLAIN request", async () => {
    await pushExplain("hx");
    for (const [path, b] of [
      ["correct", { decisionId: uuid(50) }],
      ["wrong", { decisionId: uuid(51), note: "" }],
      ["regrade", { decisionId: uuid(52), answer: "1" }],
      ["resolve-page", { decisionId: uuid(53), note: "" }],
    ] as const) {
      expect((await call(`/help/hx/${path}`, jsonInit("POST", b))).status, path).toBe(404);
    }
    expect((await getAs("/help/hx", HelpDetail)).request.status).toBe("OPEN");
  });
});

describe("settings", () => {
  it("PATCH /profiles/:id and PUT /pin are decisions from the web", async () => {
    const res = await call("/profiles/p1", jsonInit("PATCH", { decisionId: uuid(20), nickname: "Bông", grade: 3 }));
    expect(DecisionAnswer.parse(await res.json()).change?.change).toEqual({ kind: "PROFILE_UPDATED", profileId: "p1", nickname: "Bông", grade: 3 });
    const [profile] = await db.select().from(s.profiles).where(eq(s.profiles.id, "p1"));
    expect(profile).toMatchObject({ nickname: "Bông", grade: 3 });
    expect((await call("/profiles/nobody", jsonInit("PATCH", { decisionId: uuid(21), nickname: "A", grade: 3 }))).status).toBe(404);
    expect((await call("/profiles/p1", jsonInit("PATCH", { decisionId: uuid(22), nickname: "A", grade: 9 }))).status).toBe(400);

    const pin = await call("/pin", jsonInit("PUT", { decisionId: uuid(23), salt: "c2FsdA==", hash: "aGFzaA==", iterations: 120_000 }));
    expect(DecisionAnswer.parse(await pin.json()).change?.change.kind).toBe("PIN_SET");
    const [feed] = await db.select().from(s.changeFeed).where(eq(s.changeFeed.kind, "PIN_SET"));
    expect(feed?.source).toBe("web");
  });

  it("POST /devices/:id/revoke → 204, unknown or not a uuid → 404", async () => {
    expect((await call(`/devices/${DEVICE_ID}/revoke`, { method: "POST" })).status).toBe(204);
    expect(revokeDevice).toHaveBeenCalledWith(db, DEVICE_ID, NOW, env.HB_KV);
    expect((await call(`/devices/${uuid(99)}/revoke`, { method: "POST" })).status).toBe(404);
    expect((await call("/devices/not-a-uuid/revoke", { method: "POST" })).status).toBe(404);
  });
});
