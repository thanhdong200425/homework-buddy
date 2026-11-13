// "Adopt v1 data" (CONTRACT.md §6): data that a v1 tablet made before the server existed.
// - review_items of READY lessons decided on the v1 tablet → inserted with all columns.
// - review_items of PENDING_REVIEW lessons without an AI draft → a lesson_drafts row.
// - help_requests that arrive already RESOLVED → the decision columns from the tablet row.
import { eq } from "drizzle-orm";
import type { z } from "zod";
import { DecisionAnswer, PushAnswer, type PushRow } from "../../src/shared/api";
import { HelpDetail, LessonDetail, LessonList, ReviewSessionDetail } from "../../src/shared/web-api";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { applyDecision } from "../../src/worker/decisions";
import { queueNotification } from "../../src/worker/notify/telegram";
import { kidStats } from "../../src/worker/stats/queries";
import { loadBootstrap } from "../../src/worker/sync/bootstrap";
import { V1_DRAFT_TASK } from "../../src/worker/sync/push";
import { syncRoutes } from "../../src/worker/sync/routes";
import { webRoutes } from "../../src/worker/web/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { DEVICE, DEVICE_ID, jsonInit, NOW, pushBody, resetDb, room, testDeps, U } from "./support";

vi.mock("../../src/worker/notify/telegram", () => ({
  messageFor: vi.fn(async (_deps: unknown, n: { kind: string; targetId: string }) => `msg ${n.kind} ${n.targetId}`),
  queueNotification: vi.fn(async () => {}),
}));
vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/stats/streak", () => import("./fakes/streak"));
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn() }));
vi.mock("../../src/worker/auth/devices", () => ({ listDevices: vi.fn(async () => []), revokeDevice: vi.fn() }));

let db: Db;
let env: ReturnType<typeof fakeEnv>;

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  vi.clearAllMocks();
});

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const at = (iso: string) => Date.parse(iso);
/** Room epoch day → the Postgres date text. */
const dateOf = (epochDay: number) => new Date(epochDay * 86_400_000).toISOString().slice(0, 10);

async function acked(rows: PushRow[]) {
  const tablet = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
  const res = await tablet.request("/api/device/sync/push", jsonInit("POST", pushBody(rows)), env, fakeCtx().ctx);
  expect(res.status).toBe(200);
  return PushAnswer.parse(await res.json()).acked;
}

const keys = (rows: PushRow[]) => rows.map((r) => `${r.table}:${r.id}:${r.seq}`);

function web() {
  return mountForTest(webRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => NOW });
}

async function getAs<T extends z.ZodType>(path: string, schema: T): Promise<z.infer<T>> {
  const res = await web().request(`/api/web${path}`, { method: "GET" }, env, fakeCtx().ctx);
  expect(res.status, path).toBe(200);
  return schema.parse(await res.json());
}

const itemsOf = (lessonId: string) =>
  db.select().from(s.reviewItems).where(eq(s.reviewItems.lessonId, lessonId)).orderBy(s.reviewItems.position);
const draftOf = async (lessonId: string) => (await db.select().from(s.lessonDrafts).where(eq(s.lessonDrafts.lessonId, lessonId)))[0];

/** A v1 lesson that the parent approved on the tablet before v2 (no decision on the server). */
const v1Ready = (id: string, over: Record<string, unknown> = {}) =>
  room.lesson(id, "p1", { status: "READY", reviewedAt: at("2026-11-10T12:00:00Z"), ...over });

describe("v1 READY lesson: its review items are adopted", () => {
  it("items in a later push get every column; web, stats and bootstrap see them; later pushes change only the schedule", async () => {
    await acked([
      U("profiles", room.profile("p1"), 1),
      U("lessons", v1Ready("lr", { title: "Cây xanh" }), 2),
      U("review_sessions", room.reviewSession("rs1", "p1", { completedAt: at("2026-11-12T02:10:00Z") }), 3),
    ]);
    // Positions out of order, and an attempt on one of them in the same batch.
    const rows = [
      U("review_items", room.item("ri1", "lr", "p1", { position: 1, origin: "GENERATED", dueDate: null, lastResultCorrect: null, box: 1 }), 10),
      U("review_items", room.item("ri0", "lr", "p1", { position: 0, createdOrder: 5 }), 11),
      U("review_attempts", room.reviewAttempt("ra1", "rs1", "ri0", { verdict: "INCORRECT" }), 12),
    ];
    expect(await acked(rows)).toEqual(keys(rows));

    const items = await itemsOf("lr");
    expect(items).toMatchObject([
      {
        id: "ri0",
        profileId: "p1",
        position: 0,
        question: "Câu ri0?",
        answer: "Đáp án ri0",
        hint: "Đọc lại đoạn 2",
        criteria: "Có chữ nước",
        sourceQuote: "Cây cần nước",
        origin: "BOOK",
        box: 2,
        dueDate: dateOf(20_405),
        lastResultCorrect: true,
        createdOrder: 5,
        srcInstall: expect.any(String),
        srcSeq: 11,
      },
      { id: "ri1", position: 1, origin: "GENERATED", box: 1, dueDate: null, lastResultCorrect: null, srcSeq: 10 },
    ]);

    // Web: "Câu hỏi ôn (2)" and the review session with question, lesson title and expected answer.
    const detail = await getAs("/lessons/lr", LessonDetail);
    expect(detail.items.map((i) => [i.id, i.question])).toEqual([
      ["ri0", "Câu ri0?"],
      ["ri1", "Câu ri1?"],
    ]);
    expect(detail.lesson.itemCount).toBe(2);
    const session = await getAs("/review-sessions/rs1", ReviewSessionDetail);
    expect(session.attempts[0]).toMatchObject({ itemId: "ri0", lessonTitle: "Cây xanh", question: "Câu ri0?", expectedAnswer: "Đáp án ri0" });

    // Review stats join review_items, so the lesson counts now.
    const stats = await kidStats(db, "p1", 8, NOW);
    expect(stats.weakLessons).toEqual([{ lessonId: "lr", title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", total: 1, wrong: 1 }]);

    // A reinstall gets the items back.
    const boot = await loadBootstrap(db);
    expect(boot.lessons.map((l) => l.id)).toEqual(["lr"]);
    expect(boot.items.map((i) => [i.id, i.question, i.dueDate])).toEqual([
      ["ri0", "Câu ri0?", 20_405],
      ["ri1", "Câu ri1?", null],
    ]);

    // Later: the whole row again with a new schedule (and other text): only the schedule changes.
    await acked([U("review_items", room.item("ri0", "lr", "p1", { question: "đổi", box: 3, dueDate: 20_410, lastResultCorrect: 0 }), 20)]);
    // The old schedule-only shape still works for a known id.
    await acked([U("review_items", room.schedule("ri1", { box: 2, dueDate: 20_406, lastResultCorrect: 1 }), 21)]);
    // An older seq changes nothing.
    await acked([U("review_items", room.item("ri0", "lr", "p1", { box: 1 }), 15)]);
    expect(await itemsOf("lr")).toMatchObject([
      { id: "ri0", question: "Câu ri0?", box: 3, dueDate: dateOf(20_410), lastResultCorrect: false, srcSeq: 20 },
      { id: "ri1", question: "Câu ri1?", box: 2, dueDate: dateOf(20_406), lastResultCorrect: true, srcSeq: 21 },
    ]);

    // Old data: no Telegram message.
    expect(queueNotification).not.toHaveBeenCalled();
  });

  it("a newer app's whole row with similarOf: the column is stored; an app before v6 (no key) gets null", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("lessons", v1Ready("lr"), 2)]);
    const rows = [
      U("review_items", room.item("ri0", "lr", "p1", { position: 0 }), 10),
      U("review_items", room.item("ri1", "lr", "p1", { position: 1, origin: "SIMILAR", similarOf: "ri0" }), 11),
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    expect((await itemsOf("lr")).map((i) => [i.id, i.origin, i.similarOf])).toEqual([
      ["ri0", "BOOK", null],
      ["ri1", "SIMILAR", "ri0"],
    ]);
    expect((await loadBootstrap(db)).items.map((i) => i.similarOf)).toEqual([null, "ri0"]);
  });

  it("items in the same batch as their lesson work in any row order", async () => {
    const rows = [
      U("review_items", room.item("ri0", "lr", "p1"), 3),
      U("lessons", v1Ready("lr"), 2),
      U("profiles", room.profile("p1"), 1),
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    expect((await itemsOf("lr")).map((i) => i.id)).toEqual(["ri0"]);
  });
});

describe("items that are not adopted", () => {
  it("a lesson decided by a v2 decision: an unknown item is ignored and a server item keeps its texts", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("lessons", room.lesson("l2", "p1"), 2)]);
    const approved = await applyDecision(
      testDeps(db, env),
      {
        kind: "lesson.approve",
        decisionId: uuid(1),
        lessonId: "l2",
        title: "Bài 2",
        subject: "TIENG_VIET",
        items: [{ id: "srv1", question: "Q server?", answer: "A", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" }],
      },
      "web",
    );
    expect(approved.kind).toBe("applied");

    const rows = [
      U("review_items", room.item("old1", "l2", "p1"), 5),
      U("review_items", room.item("srv1", "l2", "p1", { question: "tablet text", box: 3, dueDate: 20_410 }), 6),
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    expect(await itemsOf("l2")).toMatchObject([{ id: "srv1", question: "Q server?", origin: "PARENT", box: 3, dueDate: dateOf(20_410) }]);
  });

  it("REJECTED, unknown lesson, schedule-only shape: acked, nothing stored; unknown lesson logged by id", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    await acked([
      U("profiles", room.profile("p1"), 1),
      U("lessons", room.lesson("lx", "p1", { status: "REJECTED", reviewedAt: at("2026-11-10T12:00:00Z") }), 2),
      U("lessons", v1Ready("lr"), 3),
    ]);
    const rows = [
      U("review_items", room.item("x1", "lx", "p1"), 5),
      U("review_items", room.item("u1", "l-unknown", "p1", { question: "child text" }), 6),
      U("review_items", room.schedule("s1"), 7), // old app, unknown id: nothing to adopt
      U("review_items", room.item("half", "lr", "p1", { question: undefined }), 8), // a column is missing
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    expect(await db.select().from(s.reviewItems)).toEqual([]);
    expect(await db.select().from(s.lessonDrafts)).toEqual([]);
    const logged = warn.mock.calls.map((c) => c.join(" "));
    expect(logged).toContain("sync_item_unknown_lesson u1");
    expect(logged.join("\n")).not.toContain("child text");
    warn.mockRestore();
  });
});

describe("v1 PENDING_REVIEW lesson: its items become the draft", () => {
  it("builds lesson_drafts over several pushes in position order; the web shows it; the web approval keeps the ids", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("lessons", room.lesson("lp", "p1", { extracted: 1 }), 2)]);
    // The lesson itself is new and PENDING_REVIEW: one message, like before this change.
    expect(queueNotification).toHaveBeenCalledTimes(1);

    const draftItem = (id: string, position: number) => room.item(id, "lp", "p1", { position, box: 1, dueDate: null, lastResultCorrect: null, createdOrder: 0 });
    await acked([U("review_items", draftItem("p2", 2), 10), U("review_items", draftItem("p0", 0), 11)]);
    await acked([U("review_items", { ...draftItem("p1", 1), origin: "GENERATED" }, 12)]);
    // The same item again (a retry): still one entry.
    await acked([U("review_items", draftItem("p0", 0), 11)]);

    const draft = await draftOf("lp");
    expect(draft).toMatchObject({ taskId: V1_DRAFT_TASK, imageQuality: "CLEAR", subject: "TU_NHIEN_XA_HOI", title: "Cây xanh" });
    expect((draft?.items as { id: string }[]).map((i) => i.id)).toEqual(["p0", "p1", "p2"]);
    // Not final items yet: the approval makes them.
    expect(await itemsOf("lp")).toEqual([]);

    const list = await getAs("/lessons", LessonList);
    expect(list.lessons).toMatchObject([{ id: "lp", extracted: true, itemCount: 3 }]);
    const detail = await getAs("/lessons/lp", LessonDetail);
    expect(detail.draft).toEqual({
      imageQuality: "CLEAR",
      items: ["p0", "p1", "p2"].map((id) => ({
        id,
        question: `Câu ${id}?`,
        answer: `Đáp án ${id}`,
        hint: "Đọc lại đoạn 2",
        criteria: "Có chữ nước",
        sourceQuote: "Cây cần nước",
        origin: id === "p1" ? "GENERATED" : "BOOK",
      })),
    });

    // The parent approves on the web with the draft items: the tablet ids stay.
    const body = { decisionId: uuid(2), title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", items: detail.draft?.items };
    const res = await web().request("/api/web/lessons/lp/approve", jsonInit("POST", body), env, fakeCtx().ctx);
    expect(res.status).toBe(200);
    const answer = DecisionAnswer.parse(await res.json());
    expect(answer.change?.change).toMatchObject({ kind: "LESSON_DECIDED", status: "READY", items: [{ id: "p0" }, { id: "p1" }, { id: "p2" }] });
    expect((await itemsOf("lp")).map((i) => [i.id, i.box, i.dueDate])).toEqual([
      ["p0", 1, null],
      ["p1", 1, null],
      ["p2", 1, null],
    ]);

    // A late push of a draft row: the id is known now, so only the schedule (same values) is written.
    await acked([U("review_items", draftItem("p2", 2), 30)]);
    expect((await itemsOf("lp")).map((i) => i.question)).toEqual(["Câu p0?", "Câu p1?", "Câu p2?"]);
    expect(queueNotification).toHaveBeenCalledTimes(1);
  });

  it("origins other than BOOK (PARENT, SIMILAR) become GENERATED in the draft, so it stays a valid DraftItem list", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("lessons", room.lesson("lp", "p1"), 2)]);
    await acked([
      U("review_items", room.item("b", "lp", "p1", { position: 0, origin: "BOOK" }), 10),
      U("review_items", room.item("p", "lp", "p1", { position: 1, origin: "PARENT" }), 11),
      U("review_items", room.item("x", "lp", "p1", { position: 2, origin: "SIMILAR", similarOf: "b" }), 12),
    ]);
    const detail = await getAs("/lessons/lp", LessonDetail);
    expect(detail.draft?.items.map((i) => [i.id, i.origin])).toEqual([
      ["b", "BOOK"],
      ["p", "GENERATED"],
      ["x", "GENERATED"],
    ]);
  });

  it("an AI draft is never replaced by tablet items", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("lessons", room.lesson("lp", "p1"), 2)]);
    const aiItems = [{ id: "ai1", question: "AI?", answer: "A", hint: "", criteria: "", sourceQuote: "", origin: "BOOK" }];
    await db.insert(s.lessonDrafts).values({ lessonId: "lp", imageQuality: "BLURRY", subject: "KHAC", title: "AI", sourceText: "", items: aiItems, taskId: uuid(9) });

    await acked([U("review_items", room.item("p0", "lp", "p1"), 10)]);
    expect(await draftOf("lp")).toMatchObject({ taskId: uuid(9), imageQuality: "BLURRY", items: aiItems });
    expect(await db.select().from(s.reviewItems)).toEqual([]);
  });
});

describe("v1 RESOLVED help request", () => {
  async function seedHelp() {
    const t1 = at("2026-11-10T13:00:00Z");
    const t2 = at("2026-11-10T13:05:00Z");
    const rows = [
      U("profiles", room.profile("p1"), 1),
      U("check_sessions", room.checkSession("s1", "p1"), 2),
      U("questions", room.question("qc", "s1", { status: "CORRECT", outcome: "BY_PARENT" }), 3),
      U("questions", room.question("qw", "s1", { questionIndex: 1, status: "INCORRECT" }), 4),
      U("help_requests", room.help("hc", "p1", "s1", "qc", { status: "RESOLVED", resolvedAt: t1, parentNote: "" }), 5),
      U("help_requests", room.help("hw", "p1", "s1", "qw", { status: "RESOLVED", resolvedAt: t2, parentNote: "Xem lại hàng chục" }), 6),
      U("help_requests", room.help("hp", "p1", "s1", null, { status: "RESOLVED", reason: "UNREADABLE", resolvedAt: t2, parentNote: "Chụp lại nhé" }), 7),
      U("help_requests", room.help("hm", "p1", "s1", "q-gone", { status: "RESOLVED", resolvedAt: t2 }), 8),
      U("help_requests", room.help("ho", "p1", "s1", "qc"), 9),
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    return { t1, t2 };
  }

  const helpRow = async (id: string) => (await db.select().from(s.helpRequests).where(eq(s.helpRequests.id, id)))[0];

  it("gets verdict, note, resolved_at and decided_by from the tablet row; an OPEN insert stays as before", async () => {
    const { t1, t2 } = await seedHelp();
    const base = { status: "RESOLVED", decidedBy: DEVICE_ID, decisionId: null, questionPatch: null };
    expect(await helpRow("hc")).toMatchObject({ ...base, verdict: "CORRECT", note: "", resolvedAt: new Date(t1) });
    expect(await helpRow("hw")).toMatchObject({ ...base, verdict: "INCORRECT", note: "Xem lại hàng chục", resolvedAt: new Date(t2) });
    expect(await helpRow("hp")).toMatchObject({ ...base, verdict: null, note: "Chụp lại nhé" });
    expect(await helpRow("hm")).toMatchObject({ ...base, verdict: null }); // question not on the server
    expect(await helpRow("ho")).toMatchObject({ status: "OPEN", verdict: null, note: null, decidedBy: null, resolvedAt: null, decisionId: null });

    // Web: "Sai · trên Tab S10 FE · <time>" with the note.
    const detail = await getAs("/help/hw", HelpDetail);
    expect(detail.request).toMatchObject({
      status: "RESOLVED",
      verdict: "INCORRECT",
      note: "Xem lại hàng chục",
      decidedBy: DEVICE.name,
      resolvedAt: new Date(t2).toISOString(),
    });

    // Only the OPEN request gets a message.
    expect(vi.mocked(queueNotification).mock.calls.map((c) => c[1])).toEqual([{ kind: "HELP", targetId: "ho", text: "msg HELP ho" }]);
  });

  it("later updates never change the decision columns", async () => {
    const { t1 } = await seedHelp();
    await acked([
      U("help_requests", room.help("hc", "p1", "s1", "qc", { status: "RESOLVED", resolvedAt: 999, parentNote: "khác", seenByKid: 1 }), 20),
      U("help_requests", room.help("ho", "p1", "s1", "qc", { status: "RESOLVED", resolvedAt: 999, parentNote: "khác" }), 21),
    ]);
    expect(await helpRow("hc")).toMatchObject({ verdict: "CORRECT", note: "", resolvedAt: new Date(t1), decidedBy: DEVICE_ID, seenByKid: true, srcSeq: 20 });
    expect(await helpRow("ho")).toMatchObject({ status: "OPEN", verdict: null, note: null, decidedBy: null, resolvedAt: null, srcSeq: 21 });
    expect(queueNotification).toHaveBeenCalledTimes(1);
  });
});
