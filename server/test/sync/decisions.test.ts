import { eq, sql } from "drizzle-orm";
import { AlreadyDecidedBody, Decision, DecisionAnswer, ErrorBody } from "../../src/shared/api";
import { runGrade } from "../../src/worker/ai/tasks";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import {
  applyDecision,
  CANNOT_GRADE_MESSAGE,
  InvalidDecisionError,
  KID_CORRECT,
  KID_WRONG,
  PIN_FLAG_KEY,
  REGRADE_NOTE,
  similarRoots,
} from "../../src/worker/decisions";
import { messageFor, queueNotification } from "../../src/worker/notify/telegram";
import { syncRoutes } from "../../src/worker/sync/routes";
import { webRoutes } from "../../src/worker/web/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { DEVICE, DEVICE_ID, jsonInit, NOW, q, resetDb, testDeps } from "./support";

vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/stats/streak", () => import("./fakes/streak"));
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn(), runSimilarItem: vi.fn() }));
vi.mock("../../src/worker/notify/telegram", () => ({ messageFor: vi.fn(), queueNotification: vi.fn() }));
vi.mock("../../src/worker/auth/devices", () => ({ listDevices: vi.fn(async () => []), revokeDevice: vi.fn() }));

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const SRC = { srcInstall: "i", srcSeq: 1 };
const usage = { inputTokens: 10, outputTokens: 5, costMicroUsd: 4, durationMs: 100, model: "claude-haiku-5-5" };

let db: Db;
let env: ReturnType<typeof fakeEnv>;

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  vi.clearAllMocks();
  await seed();
});

const question = (id: string, over: Partial<typeof s.questions.$inferInsert> = {}): typeof s.questions.$inferInsert => ({
  id,
  sessionId: "s1",
  questionIndex: 0,
  label: "Bài 1",
  type: "ARITHMETIC",
  taskText: "27 + 18 = ?",
  passageText: "",
  readAnswer: "27 + 18 = 44",
  math: { left: "27", op: "+", right: "18", result: "44", blank: "RESULT" },
  unsure: [],
  confirmedMath: null,
  readFixedByKid: false,
  status: "NEEDS_HELP",
  outcome: null,
  helpLevel: 2,
  hints: ["Cộng hàng đơn vị trước"],
  messageForKid: "",
  wrongAttempts: 2,
  ...SRC,
  ...over,
});

const help = (id: string, questionId: string | null): typeof s.helpRequests.$inferInsert => ({
  id,
  profileId: "p1",
  sessionId: "s1",
  questionId,
  reason: questionId ? "TOO_MANY_TRIES" : "UNREADABLE",
  status: "OPEN",
  createdAt: new Date("2026-11-12T02:00:00Z"),
  seenByKid: false,
  ...SRC,
});

async function seed() {
  await db.insert(s.profiles).values({ id: "p1", nickname: "Bin", grade: 2, ...SRC });
  await db.insert(s.checkSessions).values({ id: "s1", profileId: "p1", startedAt: new Date("2026-11-12T01:00:00Z"), ...SRC });
  await db.insert(s.questions).values([
    question("qMath"),
    question("qRead", { type: "READING", taskText: "Con mèo màu gì?", passageText: "Con mèo màu vàng.", math: { left: "", op: "", right: "", result: "", blank: "NONE" }, hints: ["Đọc lại câu 2"] }),
    question("qParse", { math: { left: "x", op: "+", right: "1", result: "", blank: "RESULT" } }),
  ]);
  await db.insert(s.helpRequests).values([help("hMath", "qMath"), help("hRead", "qRead"), help("hParse", "qParse"), help("hPage", null)]);
  for (const id of ["l1", "l2"]) {
    await db.insert(s.lessons).values({
      id,
      profileId: "p1",
      subject: "KHAC",
      title: "",
      sourceText: "Cây cần nước.",
      status: "PENDING_REVIEW",
      extracted: true,
      createdAt: new Date("2026-11-12T00:00:00Z"),
      submittedAt: new Date("2026-11-12T00:01:00Z"),
      ...SRC,
    });
  }
}

const decide = (d: Decision, source = "web") => applyDecision(testDeps(db, env), d, source);

async function appliedEntry(d: Decision, source = "web") {
  const result = await decide(d, source);
  if (result.kind !== "applied") throw new Error(`expected applied, got ${result.kind}`);
  const answer = DecisionAnswer.parse(result.answer);
  return answer;
}

async function feedCount() {
  const [row] = await q<{ n: number }>(db, sql`SELECT count(*)::int AS n FROM change_feed`);
  return row?.n ?? 0;
}

const items = [
  { id: "draft-1", question: " Cây cần gì? ", answer: " Nước ", hint: "", criteria: "", sourceQuote: "Cây cần nước.", origin: "BOOK" as const },
  { question: "Thêm câu", answer: "Có", hint: "h", criteria: "c", sourceQuote: "", origin: "PARENT" as const },
  { question: "   ", answer: "bỏ", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" as const },
];

describe("lesson decisions", () => {
  it("lesson.approve: READY, items like RoomLessonRepository.approve, change_feed row and KV head", async () => {
    const answer = await appliedEntry({ kind: "lesson.approve", decisionId: uuid(1), lessonId: "l1", title: " Cây xanh ", subject: "TU_NHIEN_XA_HOI", items });
    expect(answer.applied).toBe(true);
    const change = answer.change?.change;
    if (change?.kind !== "LESSON_DECIDED") throw new Error("wrong change");
    expect(change).toMatchObject({ lessonId: "l1", status: "READY", title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", reviewedAt: NOW.getTime() });
    // Trimmed like onApproveLesson; the blank item is dropped.
    expect(change.items).toHaveLength(2);
    expect(change.items[0]).toMatchObject({
      id: "draft-1",
      lessonId: "l1",
      profileId: "p1",
      position: 0,
      question: "Cây cần gì?",
      answer: "Nước",
      origin: "BOOK",
      box: 1,
      dueDate: null,
      lastResultCorrect: null,
      createdOrder: NOW.getTime() * 1000,
    });
    expect(change.items[1]?.id).toMatch(/^[0-9a-f-]{36}$/);
    expect(change.items[1]?.createdOrder).toBe(NOW.getTime() * 1000 + 1);

    const [lesson] = await db.select().from(s.lessons).where(eq(s.lessons.id, "l1"));
    expect(lesson).toMatchObject({ status: "READY", title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", decisionId: uuid(1), decidedBy: "web" });
    expect(lesson?.reviewedAt?.toISOString()).toBe(NOW.toISOString());
    const stored = await db.select().from(s.reviewItems).orderBy(s.reviewItems.position);
    expect(stored.map((r) => r.id)).toEqual(change.items.map((i) => i.id));

    const [feed] = await db.select().from(s.changeFeed);
    expect(feed).toMatchObject({ seq: answer.change?.seq, kind: "LESSON_DECIDED", targetId: "l1", source: "web", decisionId: uuid(1) });
    expect(feed?.payload).toEqual(change);
    expect(env.HB_KV.data.get("head")).toBe(String(answer.change?.seq));
  });

  it("lesson.reject: REJECTED with no items", async () => {
    const answer = await appliedEntry({ kind: "lesson.reject", decisionId: uuid(2), lessonId: "l2" }, DEVICE_ID);
    expect(answer.change?.change).toEqual({ kind: "LESSON_DECIDED", lessonId: "l2", status: "REJECTED", title: "", subject: "KHAC", reviewedAt: NOW.getTime(), items: [] });
    const [lesson] = await db.select().from(s.lessons).where(eq(s.lessons.id, "l2"));
    expect(lesson).toMatchObject({ status: "REJECTED", decidedBy: DEVICE_ID });
  });

  it("first decision wins: web approves, then the tablet gets 409 with the web's change", async () => {
    const web = mountForTest(webRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => NOW });
    const tablet = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
    const first = await web.request(
      "/api/web/lessons/l1/approve",
      jsonInit("POST", { decisionId: uuid(3), title: "Cây", subject: "TU_NHIEN_XA_HOI", items }),
      env,
      fakeCtx().ctx,
    );
    expect(first.status).toBe(200);
    const winner = DecisionAnswer.parse(await first.json()).change;

    const second = await tablet.request(
      "/api/device/decisions",
      jsonInit("POST", { kind: "lesson.reject", decisionId: uuid(4), lessonId: "l1" }),
      env,
      fakeCtx().ctx,
    );
    expect(second.status).toBe(409);
    const body = AlreadyDecidedBody.parse(await second.json());
    expect(body.winner).toEqual(winner);
    const [lesson] = await db.select().from(s.lessons).where(eq(s.lessons.id, "l1"));
    expect(lesson?.status).toBe("READY");
    expect(await feedCount()).toBe(1);
  });

  it("two approvals at the same time: exactly one wins", async () => {
    const d = (n: number): Decision => ({ kind: "lesson.approve", decisionId: uuid(n), lessonId: "l1", title: `T${n}`, subject: "KHAC", items });
    const results = await Promise.all([decide(d(5)), decide(d(6), DEVICE_ID)]);
    expect(results.map((r) => r.kind).sort()).toEqual(["already_decided", "applied"]);
    expect(await feedCount()).toBe(1);
  });

  it("a retry with the same decisionId answers the same and writes nothing more", async () => {
    const d: Decision = { kind: "lesson.approve", decisionId: uuid(7), lessonId: "l1", title: "Cây", subject: "KHAC", items };
    const first = await decide(d);
    env.HB_KV.data.delete("head");
    const again = await decide(d);
    expect(again).toEqual(first);
    expect(await feedCount()).toBe(1);
    expect(await db.select().from(s.reviewItems)).toHaveLength(2);
    expect(env.HB_KV.data.has("head")).toBe(false); // no second write
  });

  it("an unknown target is not_found, and nothing is written", async () => {
    expect(await decide({ kind: "lesson.reject", decisionId: uuid(8), lessonId: "nope" })).toEqual({ kind: "not_found" });
    expect(await decide({ kind: "help.correct", decisionId: uuid(9), helpId: "nope" })).toEqual({ kind: "not_found" });
    expect(await decide({ kind: "profile.update", decisionId: uuid(10), profileId: "nope", nickname: "A", grade: 2 })).toEqual({ kind: "not_found" });
    expect(await feedCount()).toBe(0);
    expect(env.HB_KV.data.size).toBe(0);
  });

  it("a lesson decided before v2 (no decision row) is not_found, not a fake winner", async () => {
    await db.update(s.lessons).set({ status: "READY" }).where(eq(s.lessons.id, "l2"));
    expect(await decide({ kind: "lesson.reject", decisionId: uuid(11), lessonId: "l2" })).toEqual({ kind: "not_found" });
  });
});

describe("help decisions", () => {
  async function helpRow(id: string) {
    const [row] = await db.select().from(s.helpRequests).where(eq(s.helpRequests.id, id));
    return row;
  }

  it("help.correct: patch like markCorrect, note empty", async () => {
    const answer = await appliedEntry({ kind: "help.correct", decisionId: uuid(20), helpId: "hMath" }, DEVICE_ID);
    const patch = { status: "CORRECT", outcome: "BY_PARENT", hints: [], messageForKid: KID_CORRECT };
    expect(answer.change?.change).toEqual({ kind: "HELP_RESOLVED", helpId: "hMath", questionId: "qMath", note: "", resolvedAt: NOW.getTime(), questionPatch: patch });
    expect(await helpRow("hMath")).toMatchObject({ status: "RESOLVED", verdict: "CORRECT", questionPatch: patch, note: "", decidedBy: DEVICE_ID, decisionId: uuid(20) });
    // The server never changes the kid's question.
    const [qRow] = await db.select().from(s.questions).where(eq(s.questions.id, "qMath"));
    expect(qRow?.status).toBe("NEEDS_HELP");
  });

  it("help.wrong: the note (trimmed) for the child, or the fixed text; the question's hints stay", async () => {
    const withNote = await appliedEntry({ kind: "help.wrong", decisionId: uuid(21), helpId: "hMath", note: "  Xem lại hàng chục  " });
    expect(withNote.change?.change).toMatchObject({
      note: "Xem lại hàng chục",
      questionPatch: { status: "INCORRECT", outcome: null, hints: ["Cộng hàng đơn vị trước"], messageForKid: "Xem lại hàng chục" },
    });
    expect((await helpRow("hMath"))?.verdict).toBe("INCORRECT");

    const empty = await appliedEntry({ kind: "help.wrong", decisionId: uuid(22), helpId: "hRead", note: "  " });
    expect(empty.change?.change).toMatchObject({ note: "", questionPatch: { messageForKid: KID_WRONG, hints: ["Đọc lại câu 2"] } });
  });

  it("help.regrade, math type: the code grades the answer in the blank, no AI call", async () => {
    const right = await appliedEntry({ kind: "help.regrade", decisionId: uuid(23), helpId: "hMath", answer: " 45 " });
    expect(right.change?.change).toMatchObject({
      note: REGRADE_NOTE,
      questionPatch: {
        status: "CORRECT",
        outcome: "BY_PARENT",
        confirmedAnswer: "27 + 18 = 45",
        confirmedMath: { left: "27", op: "+", right: "18", result: "45", blank: "RESULT" },
        messageForKid: KID_CORRECT,
        hints: [],
      },
    });
    expect((await helpRow("hMath"))?.verdict).toBe("CORRECT");
    expect(runGrade).not.toHaveBeenCalled();
  });

  it("help.regrade, wrong math: INCORRECT with the math hints", async () => {
    await db.insert(s.helpRequests).values(help("hMath2", "qMath"));
    const answer = await appliedEntry({ kind: "help.regrade", decisionId: uuid(24), helpId: "hMath2", answer: "46" });
    expect(answer.change?.change).toMatchObject({
      questionPatch: { status: "INCORRECT", outcome: null, confirmedAnswer: "27 + 18 = 46", messageForKid: KID_WRONG, hints: ["Tính lại 27 + 18"] },
    });
    expect(runGrade).not.toHaveBeenCalled();
  });

  it("help.regrade, other types: the AI grades with taskId decision:<id> and the profile's grade", async () => {
    vi.mocked(runGrade).mockResolvedValueOnce({
      ok: true,
      result: { verdict: "CORRECT", messageForKid: " ", hints: ["x"], cannotGradeReason: "" },
      usage,
    });
    const answer = await appliedEntry({ kind: "help.regrade", decisionId: uuid(25), helpId: "hRead", answer: "màu vàng" }, DEVICE_ID);
    expect(runGrade).toHaveBeenCalledWith(expect.anything(), {
      taskId: `decision:${uuid(25)}`,
      deviceId: DEVICE_ID,
      grade: 2,
      type: "READING",
      taskText: "Con mèo màu gì?",
      passageText: "Con mèo màu vàng.",
      answer: "màu vàng",
    });
    // Blank AI message → the fixed text. No confirmedMath: the tablet keeps its own.
    expect(answer.change?.change).toMatchObject({
      questionPatch: { status: "CORRECT", outcome: "BY_PARENT", confirmedAnswer: "màu vàng", messageForKid: KID_CORRECT, hints: [] },
    });
    const patch = (answer.change?.change as { questionPatch: Record<string, unknown> }).questionPatch;
    expect("confirmedMath" in patch).toBe(false);
  });

  it("help.regrade, AI INCORRECT without hints: the question's hints; web has deviceId null", async () => {
    vi.mocked(runGrade).mockResolvedValueOnce({
      ok: true,
      result: { verdict: "INCORRECT", messageForKid: "Chưa đúng nhé", hints: [], cannotGradeReason: "" },
      usage,
    });
    const answer = await appliedEntry({ kind: "help.regrade", decisionId: uuid(26), helpId: "hRead", answer: "màu đen" });
    expect(vi.mocked(runGrade).mock.calls[0]?.[1].deviceId).toBeNull();
    expect(answer.change?.change).toMatchObject({ questionPatch: { status: "INCORRECT", messageForKid: "Chưa đúng nhé", hints: ["Đọc lại câu 2"] } });
  });

  it("webBotSourceHasNoDeviceId: a help.regrade with source web-bot calls the AI with deviceId null", async () => {
    vi.mocked(runGrade).mockResolvedValueOnce({
      ok: true,
      result: { verdict: "INCORRECT", messageForKid: "Chưa đúng nhé", hints: [], cannotGradeReason: "" },
      usage,
    });
    await appliedEntry({ kind: "help.regrade", decisionId: uuid(126), helpId: "hRead", answer: "màu đen" }, "web-bot");
    expect(vi.mocked(runGrade).mock.calls[0]?.[1].deviceId).toBeNull();
  });

  it("help.regrade, math that cannot be parsed: the AI grades the math line", async () => {
    vi.mocked(runGrade).mockResolvedValueOnce({ ok: true, result: { verdict: "CORRECT", messageForKid: "Giỏi", hints: [], cannotGradeReason: "" }, usage });
    const answer = await appliedEntry({ kind: "help.regrade", decisionId: uuid(27), helpId: "hParse", answer: "5" });
    expect(vi.mocked(runGrade).mock.calls[0]?.[1].answer).toBe("x + 1 = 5");
    expect(answer.change?.change).toMatchObject({
      questionPatch: { confirmedAnswer: "x + 1 = 5", confirmedMath: { left: "x", op: "+", right: "1", result: "5", blank: "RESULT" }, messageForKid: "Giỏi" },
    });
  });

  it.each([
    ["CANNOT_GRADE", async () => ({ ok: true as const, result: { verdict: "CANNOT_GRADE" as const, messageForKid: "", hints: [], cannotGradeReason: "mờ" }, usage })],
    ["AI error", async () => ({ ok: false as const, code: "AI_BUSY" as const, message: "busy" })],
    ["thrown error", async () => Promise.reject(new TypeError("boom"))],
  ])("help.regrade, %s: applied false with the fixed message, nothing written", async (_name, impl) => {
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    vi.mocked(runGrade).mockImplementationOnce(impl);
    const result = await decide({ kind: "help.regrade", decisionId: uuid(28), helpId: "hRead", answer: "màu vàng" });
    expect(result).toEqual({ kind: "applied", answer: { applied: false, change: null, message: CANNOT_GRADE_MESSAGE } });
    expect(await helpRow("hRead")).toMatchObject({ status: "OPEN", verdict: null, questionPatch: null, decisionId: null });
    expect(await feedCount()).toBe(0);
    expect(env.HB_KV.data.has("head")).toBe(false);
    error.mockRestore();
    warn.mockRestore();
  });

  it("help.resolve_page: only for a request without a question", async () => {
    const answer = await appliedEntry({ kind: "help.resolve_page", decisionId: uuid(29), helpId: "hPage", note: " Chụp lại nhé " });
    expect(answer.change?.change).toEqual({ kind: "HELP_RESOLVED", helpId: "hPage", questionId: null, note: "Chụp lại nhé", resolvedAt: NOW.getTime(), questionPatch: null });
    expect(await helpRow("hPage")).toMatchObject({ status: "RESOLVED", verdict: null, questionPatch: null, note: "Chụp lại nhé" });

    expect(await decide({ kind: "help.resolve_page", decisionId: uuid(30), helpId: "hMath", note: "" })).toEqual({ kind: "not_found" });
    await db.insert(s.helpRequests).values(help("hPage2", null));
    expect(await decide({ kind: "help.correct", decisionId: uuid(31), helpId: "hPage2" })).toEqual({ kind: "not_found" });
  });

  it("help.resolve_page: also for a request whose question row is gone (replaced by a re-read)", async () => {
    await db.insert(s.helpRequests).values(help("hGone", "qGone"));
    const answer = await appliedEntry({ kind: "help.resolve_page", decisionId: uuid(32), helpId: "hGone", note: "" });
    expect(answer.change?.change).toMatchObject({ kind: "HELP_RESOLVED", helpId: "hGone", questionId: "qGone", questionPatch: null });
    expect(await helpRow("hGone")).toMatchObject({ status: "RESOLVED", verdict: null });
  });

  it("first wins: web Đúng, then the tablet's Sai gets the web's change; a retry of the winner is applied", async () => {
    const first = await appliedEntry({ kind: "help.correct", decisionId: uuid(32), helpId: "hMath" });
    const second = await decide({ kind: "help.wrong", decisionId: uuid(33), helpId: "hMath", note: "" }, DEVICE_ID);
    expect(second).toEqual({ kind: "already_decided", winner: first.change });
    // A regrade on a decided request answers before calling the AI.
    expect(await decide({ kind: "help.regrade", decisionId: uuid(34), helpId: "hMath", answer: "1" })).toEqual({ kind: "already_decided", winner: first.change });
    expect(runGrade).not.toHaveBeenCalled();
    expect(await decide({ kind: "help.correct", decisionId: uuid(32), helpId: "hMath" })).toEqual({ kind: "applied", answer: first });
  });
});

describe("lesson.approve with SIMILAR items (CONTRACT §16.3)", () => {
  type Item = Extract<Decision, { kind: "lesson.approve" }>["items"][number];
  const item = (over: Partial<Item>): Item => ({ question: "Câu?", answer: "Đáp án", hint: "", criteria: "", sourceQuote: "", origin: "BOOK", ...over });
  const approve = (n: number, lessonId: string, list: Item[]): Decision => ({ kind: "lesson.approve", decisionId: uuid(n), lessonId, title: "T", subject: "TOAN", items: list });

  async function approvedItems(d: Decision) {
    const answer = await appliedEntry(d);
    const change = answer.change?.change;
    if (change?.kind !== "LESSON_DECIDED") throw new Error("wrong change");
    const stored = await db.select().from(s.reviewItems).where(eq(s.reviewItems.lessonId, change.lessonId)).orderBy(s.reviewItems.position);
    // The change, the stored rows and the feed payload agree.
    expect(stored.map((r) => [r.id, r.origin, r.similarOf])).toEqual(change.items.map((i) => [i.id, i.origin, i.similarOf]));
    return change.items;
  }

  it("root found, root SIMILAR, missing root, self link, a PARENT root with a browser id", async () => {
    const parentId = "11111111-2222-4333-8444-555555555555";
    const items = await approvedItems(
      approve(60, "l1", [
        item({ id: "draft-a", question: "12 + 5 = ?" }),
        item({ id: "sim-1", origin: "SIMILAR", similarOf: "draft-a", question: "13 + 6 = ?" }),
        // Made from a similar item: points to the same root.
        item({ id: "sim-2", origin: "SIMILAR", similarOf: "sim-1", question: "14 + 3 = ?" }),
        item({ origin: "SIMILAR", similarOf: "gone", question: "Gốc đã bị xoá" }),
        item({ id: "self", origin: "SIMILAR", similarOf: "self", question: "Tự trỏ" }),
        item({ id: parentId, origin: "PARENT", question: "Câu anh/chị thêm" }),
        item({ origin: "SIMILAR", similarOf: parentId, question: "Giống câu anh/chị thêm" }),
        // similarOf is ignored for other origins.
        item({ id: "book-b", origin: "BOOK", similarOf: "draft-a", question: "Câu sách" }),
      ]),
    );
    expect(items.map((i) => [i.origin, i.similarOf])).toEqual([
      ["BOOK", null],
      ["SIMILAR", "draft-a"],
      ["SIMILAR", "draft-a"],
      ["SIMILAR", null],
      ["SIMILAR", null],
      ["PARENT", null],
      ["SIMILAR", parentId],
      ["BOOK", null],
    ]);
    expect(items[5]?.id).toBe(parentId);
    const [feed] = await db.select().from(s.changeFeed);
    expect((feed?.payload as { items: { similarOf: string | null }[] }).items[1]?.similarOf).toBe("draft-a");
  });

  it("the root id is taken by another lesson: the SIMILAR item links to the root's new id", async () => {
    await appliedEntry(approve(61, "l2", [item({ id: "taken" })]));
    const items = await approvedItems(
      approve(62, "l1", [item({ id: "taken", question: "Gốc" }), item({ origin: "SIMILAR", similarOf: "taken", question: "Tương tự" })]),
    );
    expect(items[0]?.id).not.toBe("taken");
    expect(items[0]?.id).toMatch(/^[0-9a-f-]{36}$/);
    expect(items[1]?.similarOf).toBe(items[0]?.id);
    // The other lesson keeps its item.
    const [other] = await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "taken"));
    expect(other?.lessonId).toBe("l2");
  });

  it("a root dropped by the trim (blank question) leaves the SIMILAR item without a group", async () => {
    const items = await approvedItems(
      approve(63, "l1", [item({ id: "blank", question: "  " }), item({ origin: "SIMILAR", similarOf: "blank" }), item({ id: "ok" })]),
    );
    expect(items.map((i) => [i.origin, i.similarOf])).toEqual([
      ["SIMILAR", null],
      ["BOOK", null],
    ]);
  });

  it("similarRoots: a loop of SIMILAR items has no root; a repeated id points to the first item", () => {
    const list = [
      item({ id: "a", origin: "SIMILAR", similarOf: "b" }),
      item({ id: "b", origin: "SIMILAR", similarOf: "a" }),
      item({ id: "r" }),
      item({ id: "r", origin: "SIMILAR", similarOf: "r" }),
    ];
    expect(similarRoots(list, ["A", "B", "R", "R2"])).toEqual([null, null, null, "R"]);
  });
});

describe("help.explain (CONTRACT §16.3)", () => {
  const explain = (n: number, helpId: string, mode: "WRITTEN" | "IN_PERSON", note: string): Decision => ({
    kind: "help.explain",
    decisionId: uuid(n),
    helpId,
    mode,
    note,
  });

  async function addExplainRequest(id: string, over: Partial<typeof s.helpRequests.$inferInsert> = {}) {
    await db.insert(s.helpRequests).values({
      ...help(id, null),
      sessionId: null,
      reason: "REVIEW_EXPLAIN",
      reviewItemId: "ri-1",
      reviewSessionId: "rs-1",
      ...over,
    });
  }

  async function helpRow(id: string) {
    const [row] = await db.select().from(s.helpRequests).where(eq(s.helpRequests.id, id));
    return row;
  }

  it("WRITTEN: RESOLVED with the trimmed note, no verdict, no patch; HELP_RESOLVED with questionId null; no Telegram", async () => {
    await addExplainRequest("hEx");
    const answer = await appliedEntry(explain(70, "hEx", "WRITTEN", "  Lá đổi màu vì trời lạnh.  "));
    expect(answer.change?.change).toEqual({
      kind: "HELP_RESOLVED",
      helpId: "hEx",
      questionId: null,
      note: "Lá đổi màu vì trời lạnh.",
      resolvedAt: NOW.getTime(),
      questionPatch: null,
    });
    expect(await helpRow("hEx")).toMatchObject({
      status: "RESOLVED",
      verdict: null,
      questionPatch: null,
      note: "Lá đổi màu vì trời lạnh.",
      decisionId: uuid(70),
      decidedBy: "web",
      resolvedAt: NOW,
    });
    expect(env.HB_KV.data.get("head")).toBe(String(answer.change?.seq));
    expect(messageFor).not.toHaveBeenCalled();
    expect(queueNotification).not.toHaveBeenCalled();
  });

  it("IN_PERSON: the note is always empty", async () => {
    await addExplainRequest("hEx");
    const answer = await appliedEntry(explain(71, "hEx", "IN_PERSON", "ignored text"));
    expect(answer.change?.change).toMatchObject({ kind: "HELP_RESOLVED", note: "", questionPatch: null });
    expect(await helpRow("hEx")).toMatchObject({ status: "RESOLVED", note: "" });
  });

  it("WRITTEN with an empty note after trim is invalid (the routes answer 400); nothing is written", async () => {
    await addExplainRequest("hEx");
    await expect(decide(explain(72, "hEx", "WRITTEN", "   "))).rejects.toBeInstanceOf(InvalidDecisionError);
    expect(await helpRow("hEx")).toMatchObject({ status: "OPEN", decisionId: null });
    expect(await feedCount()).toBe(0);
  });

  it("a retry with the same decisionId answers the same; another decision gets 409 with the winner", async () => {
    await addExplainRequest("hEx");
    const first = await decide(explain(73, "hEx", "WRITTEN", "Giải thích"));
    expect(await decide(explain(73, "hEx", "WRITTEN", "Giải thích"))).toEqual(first);
    expect(await feedCount()).toBe(1);

    const winner = first.kind === "applied" ? first.answer.change : null;
    expect(await decide(explain(74, "hEx", "IN_PERSON", ""), DEVICE_ID)).toEqual({ kind: "already_decided", winner });
    expect(await helpRow("hEx")).toMatchObject({ note: "Giải thích", decisionId: uuid(73) });
  });

  it("help.explain on a request that is not REVIEW_EXPLAIN → not_found", async () => {
    expect(await decide(explain(75, "hMath", "WRITTEN", "x"))).toEqual({ kind: "not_found" });
    expect(await decide(explain(76, "hPage", "IN_PERSON", ""))).toEqual({ kind: "not_found" });
    expect(await decide(explain(77, "nope", "IN_PERSON", ""))).toEqual({ kind: "not_found" });
    expect(await helpRow("hPage")).toMatchObject({ status: "OPEN" });
    expect(await feedCount()).toBe(0);
  });

  it("the old help kinds on a REVIEW_EXPLAIN request → not_found (open or resolved), no AI call", async () => {
    await addExplainRequest("hEx");
    const old: Decision[] = [
      { kind: "help.correct", decisionId: uuid(80), helpId: "hEx" },
      { kind: "help.wrong", decisionId: uuid(81), helpId: "hEx", note: "" },
      { kind: "help.regrade", decisionId: uuid(82), helpId: "hEx", answer: "1" },
      { kind: "help.resolve_page", decisionId: uuid(83), helpId: "hEx", note: "" },
    ];
    for (const d of old) expect(await decide(d), d.kind).toEqual({ kind: "not_found" });
    expect(await helpRow("hEx")).toMatchObject({ status: "OPEN" });

    await appliedEntry(explain(84, "hEx", "IN_PERSON", ""));
    for (const d of old) expect(await decide({ ...d, decisionId: uuid(90 + old.indexOf(d)) }), d.kind).toEqual({ kind: "not_found" });
    expect(runGrade).not.toHaveBeenCalled();
    expect(await feedCount()).toBe(1);
  });

  it("a REVIEW_EXPLAIN row without review_item_id can still be closed by help.explain (never stuck)", async () => {
    await addExplainRequest("hNoItem", { reviewItemId: null, reviewSessionId: null });
    expect(await decide({ kind: "help.resolve_page", decisionId: uuid(85), helpId: "hNoItem", note: "" })).toEqual({ kind: "not_found" });
    const answer = await appliedEntry(explain(86, "hNoItem", "WRITTEN", "Đây"));
    expect(answer.change?.change).toMatchObject({ helpId: "hNoItem", note: "Đây" });
  });
});

describe("profile and PIN decisions", () => {
  it("profile.update: the last edit wins, nickname trimmed", async () => {
    await appliedEntry({ kind: "profile.update", decisionId: uuid(40), profileId: "p1", nickname: "Bông", grade: 3 });
    const last = await appliedEntry({ kind: "profile.update", decisionId: uuid(41), profileId: "p1", nickname: " Na ", grade: 4 }, DEVICE_ID);
    expect(last.change?.change).toEqual({ kind: "PROFILE_UPDATED", profileId: "p1", nickname: "Na", grade: 4 });
    const [row] = await db.select().from(s.profiles);
    expect(row).toMatchObject({ nickname: "Na", grade: 4 });
    expect(row?.updatedAt.toISOString()).toBe(NOW.toISOString());
    expect(await feedCount()).toBe(2);
  });

  it("pin.set: only a feed row, KV head and the PIN flag", async () => {
    const answer = await appliedEntry({ kind: "pin.set", decisionId: uuid(42), salt: "c2FsdA==", hash: "aGFzaA==", iterations: 120_000 });
    expect(answer.change?.change).toEqual({ kind: "PIN_SET", salt: "c2FsdA==", hash: "aGFzaA==", iterations: 120_000 });
    expect(env.HB_KV.data.get("head")).toBe(String(answer.change?.seq));
    expect(env.HB_KV.data.get(PIN_FLAG_KEY)).toBe(String(answer.change?.seq));
  });

  it("seq grows with every decision and head always has the newest", async () => {
    const a = await appliedEntry({ kind: "help.correct", decisionId: uuid(43), helpId: "hMath" });
    const b = await appliedEntry({ kind: "lesson.reject", decisionId: uuid(44), lessonId: "l1" });
    expect((b.change?.seq ?? 0) > (a.change?.seq ?? 0)).toBe(true);
    expect(env.HB_KV.data.get("head")).toBe(String(b.change?.seq));
  });
});

describe("POST /api/device/decisions", () => {
  const tablet = () => mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
  const post = (body: unknown) => tablet().request("/api/device/decisions", jsonInit("POST", body), env, fakeCtx().ctx);

  it("200 DecisionAnswer with the device as source", async () => {
    const res = await post({ kind: "help.correct", decisionId: uuid(50), helpId: "hMath" });
    expect(res.status).toBe(200);
    expect(DecisionAnswer.parse(await res.json()).applied).toBe(true);
    const [feed] = await db.select().from(s.changeFeed);
    expect(feed?.source).toBe(DEVICE_ID);
  });

  it("404 for an unknown target, 400 for a bad body, a blank answer, or pin.set", async () => {
    const notFound = await post({ kind: "lesson.reject", decisionId: uuid(51), lessonId: "nope" });
    expect(notFound.status).toBe(404);
    expect(ErrorBody.parse(await notFound.json()).code).toBe("NOT_FOUND");

    for (const body of [
      { kind: "help.correct", decisionId: "not-a-uuid", helpId: "hMath" },
      // Web only (CONTRACT §16.1): the parent answers an explain request on the web.
      { kind: "help.explain", decisionId: uuid(55), helpId: "hMath", mode: "IN_PERSON", note: "" },
      { kind: "help.regrade", decisionId: uuid(52), helpId: "hRead", answer: "   " },
      { kind: "pin.set", decisionId: uuid(53), salt: "c2FsdA==", hash: "aGFzaA==", iterations: 120_000 },
      { kind: "lesson.approve", decisionId: uuid(54), lessonId: "l1", title: "", subject: "KHAC", items: [{ question: " ", answer: "a", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" }] },
    ]) {
      const res = await post(body);
      expect(res.status).toBe(400);
      expect(ErrorBody.parse(await res.json()).code).toBe("INVALID_BODY");
    }
    expect(await feedCount()).toBe(0);
  });
});

describe("reward.use (tablet only, CONTRACT.md §15)", () => {
  const GRANT = uuid(60);
  const tablet = () => mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
  const post = (body: unknown) => tablet().request("/api/device/decisions", jsonInit("POST", body), env, fakeCtx().ctx);
  const use = (n: number, grantId = GRANT): Decision => ({ kind: "reward.use", decisionId: uuid(n), grantId });

  beforeEach(async () => {
    const at = new Date("2026-11-11T03:00:00Z");
    await db.insert(s.rewards).values({ id: uuid(59), profileId: "p1", emoji: "🍦", title: "Ăn kem", streakDays: 3, createdAt: at, updatedAt: at });
    await db.insert(s.rewardGrants).values({
      id: GRANT,
      rewardId: uuid(59),
      profileId: "p1",
      runStart: "2026-11-09",
      earnedOn: "2026-11-11",
      emoji: "🍦",
      title: "Ăn kem",
      streakDays: 3,
      earnedAt: at,
    });
    vi.mocked(messageFor).mockResolvedValue("reward text");
  });

  it("writes used_at, used_by, decision_id and REWARD_USED, then KV head and one Telegram message", async () => {
    const res = await post(use(61));
    expect(res.status).toBe(200);
    const answer = DecisionAnswer.parse(await res.json());
    expect(answer).toMatchObject({ applied: true, message: null });
    expect(answer.change?.change).toEqual({ kind: "REWARD_USED", grantId: GRANT, usedAt: NOW.getTime() });

    const [grant] = await db.select().from(s.rewardGrants);
    expect(grant).toMatchObject({ usedBy: DEVICE_ID, decisionId: uuid(61) });
    expect(grant?.usedAt?.toISOString()).toBe(NOW.toISOString());
    const [feed] = await db.select().from(s.changeFeed);
    expect(feed).toMatchObject({ kind: "REWARD_USED", targetId: GRANT, source: DEVICE_ID, decisionId: uuid(61) });
    expect(env.HB_KV.data.get("head")).toBe(String(answer.change?.seq));

    expect(vi.mocked(messageFor).mock.calls.map((c) => c[1])).toEqual([{ kind: "REWARD_USED", targetId: GRANT }]);
    expect(vi.mocked(queueNotification).mock.calls.map((c) => c[1])).toEqual([{ kind: "REWARD_USED", targetId: GRANT, text: "reward text" }]);
  });

  it("the same decisionId again: the same answer, nothing more written, the same message target", async () => {
    const first = await appliedEntry(use(62), DEVICE_ID);
    const again = await appliedEntry(use(62), DEVICE_ID);
    expect(again).toEqual(first);
    expect(await feedCount()).toBe(1);
    // queueNotification is called again, with the same (kind, target). Its unique row keeps it to one message.
    const targets = vi.mocked(queueNotification).mock.calls.map((c) => [c[1].kind, c[1].targetId]);
    expect(targets).toEqual([
      ["REWARD_USED", GRANT],
      ["REWARD_USED", GRANT],
    ]);
  });

  it("the first call stopped before the message: the retry with the same decisionId queues it", async () => {
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    vi.mocked(messageFor).mockRejectedValueOnce(new TypeError("worker stopped"));
    await appliedEntry(use(71), DEVICE_ID);
    expect(queueNotification).not.toHaveBeenCalled();
    await appliedEntry(use(71), DEVICE_ID);
    expect(vi.mocked(queueNotification).mock.calls.map((c) => c[1])).toEqual([
      { kind: "REWARD_USED", targetId: GRANT, text: "reward text" },
    ]);
    error.mockRestore();
  });

  it("another decision after the first use: 409 with the first use as the winner", async () => {
    const first = await appliedEntry(use(63), DEVICE_ID);
    const res = await post(use(64));
    expect(res.status).toBe(409);
    const body = AlreadyDecidedBody.parse(await res.json());
    expect(body.winner).toEqual(first.change);
    const [grant] = await db.select().from(s.rewardGrants);
    expect(grant?.decisionId).toBe(uuid(63));
    expect(await feedCount()).toBe(1);
    expect(queueNotification).toHaveBeenCalledTimes(1);
  });

  it("two uses at the same time: exactly one wins", async () => {
    const results = await Promise.all([decide(use(65), DEVICE_ID), decide(use(66), DEVICE_ID)]);
    expect(results.map((r) => r.kind).sort()).toEqual(["already_decided", "applied"]);
    expect(await feedCount()).toBe(1);
  });

  it("an unknown grant is 404; a grantId that is not a UUID is 400; nothing is written", async () => {
    const res = await post(use(67, uuid(999)));
    expect(res.status).toBe(404);
    expect(ErrorBody.parse(await res.json()).code).toBe("NOT_FOUND");
    const bad = await post({ kind: "reward.use", decisionId: uuid(68), grantId: "g1" });
    expect(bad.status).toBe(400);
    expect(await feedCount()).toBe(0);
    expect(env.HB_KV.data.size).toBe(0);
    expect(queueNotification).not.toHaveBeenCalled();
  });

  it("a Telegram error does not fail the saved use; only the error name and the grant id are logged", async () => {
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    vi.mocked(queueNotification).mockRejectedValueOnce(new TypeError("telegram down"));
    const answer = await appliedEntry(use(69), DEVICE_ID);
    expect(answer.applied).toBe(true);
    expect(error.mock.calls).toEqual([["notify_failed", "REWARD_USED", GRANT, "TypeError"]]);
    error.mockRestore();
  });

  it("no text (messageFor answers null): no message is queued", async () => {
    vi.mocked(messageFor).mockResolvedValueOnce(null);
    await appliedEntry(use(70), DEVICE_ID);
    expect(queueNotification).not.toHaveBeenCalled();
  });
});

describe("profile.look (tablet only, CONTRACT.md §20)", () => {
  const tablet = () => mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
  const web = () => mountForTest(webRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => NOW });
  const post = (body: unknown) => tablet().request("/api/device/decisions", jsonInit("POST", body), env, fakeCtx().ctx);
  const look = (n: number, animal = "TIGER", color = "BLUE", profileId = "p1") => ({
    kind: "profile.look",
    decisionId: uuid(n),
    profileId,
    animal,
    color,
  });
  const profileRow = async () => (await db.select().from(s.profiles).where(eq(s.profiles.id, "p1")))[0];

  it("writes animal, color, updated_at and a PROFILE_LOOK_SET feed row, then KV head", async () => {
    const res = await post(look(90));
    expect(res.status).toBe(200);
    const answer = DecisionAnswer.parse(await res.json());
    expect(answer.applied).toBe(true);
    expect(answer.change?.change).toEqual({ kind: "PROFILE_LOOK_SET", profileId: "p1", animal: "TIGER", color: "BLUE" });
    expect(await profileRow()).toMatchObject({ nickname: "Bin", grade: 2, animal: "TIGER", color: "BLUE", updatedAt: NOW });
    const [feed] = await db.select().from(s.changeFeed);
    expect(feed).toMatchObject({ kind: "PROFILE_LOOK_SET", targetId: "p1", source: DEVICE_ID, decisionId: uuid(90) });
    expect(env.HB_KV.data.get("head")).toBe(String(answer.change?.seq));
  });

  it("the last choice wins; the same decisionId again answers the same and writes nothing", async () => {
    const first = DecisionAnswer.parse(await (await post(look(91, "CAT", "PINK"))).json());
    const last = DecisionAnswer.parse(await (await post(look(92, "DRAGON", "GREEN"))).json());
    expect(last.change?.change).toEqual({ kind: "PROFILE_LOOK_SET", profileId: "p1", animal: "DRAGON", color: "GREEN" });
    expect(await profileRow()).toMatchObject({ animal: "DRAGON", color: "GREEN" });

    const again = await post(look(91, "CAT", "PINK"));
    expect(again.status).toBe(200);
    expect(DecisionAnswer.parse(await again.json())).toEqual(first);
    expect(await profileRow()).toMatchObject({ animal: "DRAGON", color: "GREEN" });
    expect(await feedCount()).toBe(2);
  });

  it("profile.look and profile.update never reset each other", async () => {
    await appliedEntry(look(93) as Decision, DEVICE_ID);
    await appliedEntry({ kind: "profile.update", decisionId: uuid(94), profileId: "p1", nickname: "Bông", grade: 3 });
    expect(await profileRow()).toMatchObject({ nickname: "Bông", grade: 3, animal: "TIGER", color: "BLUE" });
    await appliedEntry(look(95, "PIG", "YELLOW") as Decision, DEVICE_ID);
    expect(await profileRow()).toMatchObject({ nickname: "Bông", grade: 3, animal: "PIG", color: "YELLOW" });
  });

  it("an unknown profile is not_found (404), and nothing is written", async () => {
    expect(await decide(look(96, "OX", "BLUE", "nope") as Decision, DEVICE_ID)).toEqual({ kind: "not_found" });
    const res = await post(look(97, "OX", "BLUE", "nope"));
    expect(res.status).toBe(404);
    expect(ErrorBody.parse(await res.json()).code).toBe("NOT_FOUND");
    expect(await feedCount()).toBe(0);
    expect(env.HB_KV.data.size).toBe(0);
  });

  it("an unknown animal or color, or a missing one, is 400 (zod), and nothing is written", async () => {
    const bad = [
      look(98, "RABBIT", "BLUE"), // the Vietnamese zodiac has the cat, not the rabbit
      look(99, "tiger", "BLUE"),
      look(100, "TIGER", "RED"),
      { kind: "profile.look", decisionId: uuid(101), profileId: "p1", animal: "TIGER" },
      { kind: "profile.look", decisionId: uuid(102), profileId: "p1", animal: null, color: null },
    ];
    for (const body of bad) {
      expect(Decision.safeParse(body).success, JSON.stringify(body)).toBe(false);
      const res = await post(body);
      expect(res.status, JSON.stringify(body)).toBe(400);
      expect(ErrorBody.parse(await res.json()).code).toBe("INVALID_BODY");
    }
    expect(await profileRow()).toMatchObject({ animal: null, color: null });
    expect(await feedCount()).toBe(0);
  });

  it("the web cannot send it: PATCH /profiles/:id with a profile.look body is 400, extra look keys are ignored", async () => {
    const res = await web().request("/api/web/profiles/p1", jsonInit("PATCH", look(103)), env, fakeCtx().ctx);
    expect(res.status).toBe(400);
    expect(ErrorBody.parse(await res.json()).code).toBe("INVALID_BODY");
    expect(await feedCount()).toBe(0);

    // A nickname edit with look keys: only the nickname changes (the web is view only for the look).
    const edit = { decisionId: uuid(104), nickname: "Bông", grade: 3, animal: "TIGER", color: "BLUE" };
    const ok = await web().request("/api/web/profiles/p1", jsonInit("PATCH", edit), env, fakeCtx().ctx);
    expect(DecisionAnswer.parse(await ok.json()).change?.change).toEqual({ kind: "PROFILE_UPDATED", profileId: "p1", nickname: "Bông", grade: 3 });
    expect(await profileRow()).toMatchObject({ nickname: "Bông", animal: null, color: null });
  });
});
