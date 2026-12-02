import { eq, sql } from "drizzle-orm";
import { PushAnswer } from "../../src/shared/api";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { messageFor, queueNotification } from "../../src/worker/notify/telegram";
import { MAX_PUSH_BYTES, syncRoutes } from "../../src/worker/sync/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { D, DEVICE, DEVICE_ID, INSTALL, INSTALL_2, jsonInit, NOW, pushBody, q, resetDb, room, U } from "./support";

vi.mock("../../src/worker/notify/telegram", () => ({
  messageFor: vi.fn(async (_deps: unknown, n: { kind: string; targetId: string }) => `msg ${n.kind} ${n.targetId}`),
  queueNotification: vi.fn(async () => {}),
}));
vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn() }));

let db: Db;
let env: ReturnType<typeof fakeEnv>;

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  vi.clearAllMocks();
});

function app() {
  return mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
}

async function push(rows: Parameters<typeof pushBody>[0], installId = INSTALL, init?: RequestInit) {
  const { ctx } = fakeCtx();
  return app().request("/api/device/sync/push", init ?? jsonInit("POST", pushBody(rows, installId)), env, ctx);
}

async function acked(rows: Parameters<typeof pushBody>[0], installId = INSTALL) {
  const res = await push(rows, installId);
  expect(res.status).toBe(200);
  return PushAnswer.parse(await res.json()).acked;
}

const keys = (rows: Parameters<typeof pushBody>[0]) => rows.map((r) => `${r.table}:${r.id}:${r.seq}`);

/** A full first batch: one row of every kid table. */
function firstBatch() {
  return [
    U("profiles", room.profile("p1"), 1),
    U("check_sessions", room.checkSession("s1", "p1"), 2),
    U("review_sessions", room.reviewSession("rs1", "p1"), 3),
    U("lessons", room.lesson("l1", "p1"), 4),
    U("app_events", room.appEvent("e1", { profileId: "p1" }), 5),
    U("photos", room.photo("ph1", "s1"), 6),
    U("questions", room.question("q1", "s1"), 7),
    U("lesson_pages", room.page("lp1", "l1", 41), 8),
    U("attempts", room.attempt("a1", "q1"), 9),
    U("review_attempts", room.reviewAttempt("ra1", "rs1", "ri1"), 10),
    U("help_requests", room.help("h1", "p1", "s1", "q1"), 11),
  ];
}

async function snapshot() {
  const tables = ["profiles", "check_sessions", "review_sessions", "lessons", "app_events", "photos", "questions", "lesson_pages", "attempts", "review_attempts", "help_requests"];
  const out: Record<string, unknown> = {};
  for (const t of tables) out[t] = await q(db, sql`SELECT * FROM ${sql.identifier(t)} ORDER BY id`);
  return out;
}

describe("POST /sync/push", () => {
  it("stores every table with the right Postgres values and acks every row", async () => {
    const rows = firstBatch();
    expect(await acked(rows)).toEqual(keys(rows));

    const [question] = await db.select().from(s.questions).where(eq(s.questions.id, "q1"));
    expect(question).toMatchObject({
      sessionId: "s1",
      math: { left: "27", op: "+", right: "18", result: "44", blank: "RESULT" },
      unsure: [],
      confirmedMath: null,
      readFixedByKid: false,
      hints: ["Cộng hàng đơn vị trước"],
      srcInstall: INSTALL,
      srcSeq: 7,
    });
    const [session] = await db.select().from(s.checkSessions);
    expect(session?.startedAt.toISOString()).toBe("2026-11-12T02:00:00.000Z");
    expect(session?.completedAt).toBeNull();
    const [photo] = await q(db, sql`SELECT * FROM photos`);
    expect(Object.keys(photo ?? {})).not.toContain("path");
    const [attempt] = await db.select().from(s.attempts);
    expect(attempt?.correct).toBe(false);
    const [help] = await db.select().from(s.helpRequests);
    expect(help).toMatchObject({ status: "OPEN", seenByKid: false, verdict: null, note: null, decisionId: null });
    const [device] = await db.select().from(s.devices).where(eq(s.devices.id, DEVICE_ID));
    expect(device?.lastSyncAt?.toISOString()).toBe(NOW.toISOString());
  });

  it("accepts review_attempts.source = CHOICE (a tap on an English choice card, CONTRACT §19)", async () => {
    const rows = [
      U("profiles", room.profile("p1"), 1),
      U("review_sessions", room.reviewSession("rs1", "p1"), 2),
      U("review_attempts", room.reviewAttempt("ra1", "rs1", "ri1", { answer: "Monday", source: "CHOICE" }), 3),
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    const [attempt] = await db.select().from(s.reviewAttempts);
    expect(attempt).toMatchObject({ id: "ra1", answer: "Monday", source: "CHOICE", verdict: "CORRECT" });
  });

  it("is idempotent: the same batch twice gives the same acks and the same rows", async () => {
    const rows = firstBatch();
    const first = await acked(rows);
    const before = await snapshot();
    const second = await acked(rows);
    expect(second).toEqual(first);
    expect(await snapshot()).toEqual(before);
  });

  it("ignores an older seq from the same install but writes a newer one", async () => {
    await acked([U("check_sessions", room.checkSession("s1", "p1"), 1)].concat([U("profiles", room.profile("p1"), 1)]));
    await acked([U("questions", room.question("q1", "s1", { label: "A" }), 5)]);
    const older = [U("questions", room.question("q1", "s1", { label: "B" }), 3)];
    expect(await acked(older)).toEqual(keys(older)); // acked, but ignored
    let [row] = await db.select().from(s.questions);
    expect(row).toMatchObject({ label: "A", srcSeq: 5 });

    await acked([U("questions", room.question("q1", "s1", { label: "C" }), 7)]);
    [row] = await db.select().from(s.questions);
    expect(row).toMatchObject({ label: "C", srcSeq: 7 });
  });

  it("accepts a lower seq from a new installId (the app was installed again)", async () => {
    await acked([U("questions", room.question("q1", "s1", { label: "old install" }), 50)]);
    await acked([U("questions", room.question("q1", "s1", { label: "new install" }), 1)], INSTALL_2);
    const [row] = await db.select().from(s.questions);
    expect(row).toMatchObject({ label: "new install", srcInstall: INSTALL_2, srcSeq: 1 });
  });

  it("question re-read: deletes the old ids and keeps the new ones; an old delete keeps a newer row", async () => {
    await acked([
      U("questions", room.question("q1", "s1"), 1),
      U("questions", room.question("q2", "s1", { questionIndex: 1 }), 2),
      U("attempts", room.attempt("a1", "q1"), 3),
    ]);
    const reread = [D("questions", "q1", 10), D("attempts", "a1", 11), U("questions", room.question("q3", "s1"), 12)];
    expect(await acked(reread)).toEqual(keys(reread));
    expect((await db.select().from(s.questions)).map((r) => r.id).sort()).toEqual(["q2", "q3"]);
    expect(await db.select().from(s.attempts)).toEqual([]);

    await acked([U("questions", room.question("q2", "s1"), 20)]);
    await acked([D("questions", "q2", 15)]); // older than the stored row
    expect((await db.select().from(s.questions)).map((r) => r.id).sort()).toEqual(["q2", "q3"]);
  });

  it("help_requests: row sync never writes the decision columns or the status", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("help_requests", room.help("h1", "p1", "s1", "q1"), 2)]);
    const decided = {
      status: "RESOLVED",
      verdict: "CORRECT",
      questionPatch: { status: "CORRECT", outcome: "BY_PARENT", hints: [], messageForKid: "x" },
      note: "",
      decisionId: "44444444-4444-4444-8444-444444444444",
      decidedBy: "web",
      resolvedAt: NOW,
    };
    await db.update(s.helpRequests).set(decided).where(eq(s.helpRequests.id, "h1"));

    await acked([
      U(
        "help_requests",
        room.help("h1", "p1", "s1", "q1", { status: "OPEN", parentNote: "tablet note", resolvedAt: 5, notifyResult: "SENT", seenByKid: 1 }),
        3,
      ),
    ]);
    const [row] = await db.select().from(s.helpRequests);
    expect(row).toMatchObject({ ...decided, seenByKid: true, srcSeq: 3 });

    // An OPEN server row stays OPEN even when the tablet says RESOLVED (only a decision closes it).
    await acked([U("help_requests", room.help("h2", "p1", "s1", null), 4)]);
    await acked([U("help_requests", room.help("h2", "p1", "s1", null, { status: "RESOLVED" }), 5)]);
    const [h2] = await db.select().from(s.helpRequests).where(eq(s.helpRequests.id, "h2"));
    expect(h2?.status).toBe("OPEN");
  });

  it("help_requests: REVIEW_EXPLAIN columns are stored; an older app's row without them still works (CONTRACT §16)", async () => {
    const explain = room.help("hx", "p1", null, null, { reason: "REVIEW_EXPLAIN", reviewItemId: "ri-1", reviewSessionId: "rs-1" });
    // An app before Room v6: no reviewItemId / reviewSessionId keys at all.
    const older = room.help("ho", "p1", "s1", "q1");
    expect("reviewItemId" in older).toBe(false);
    const rows = [U("profiles", room.profile("p1"), 1), U("help_requests", explain, 2), U("help_requests", older, 3)];
    expect(await acked(rows)).toEqual(keys(rows));

    const byId = new Map((await db.select().from(s.helpRequests)).map((r) => [r.id, r]));
    expect(byId.get("hx")).toMatchObject({
      reason: "REVIEW_EXPLAIN",
      status: "OPEN",
      sessionId: null,
      questionId: null,
      reviewItemId: "ri-1",
      reviewSessionId: "rs-1",
    });
    expect(byId.get("ho")).toMatchObject({ reason: "TOO_MANY_TRIES", reviewItemId: null, reviewSessionId: null });
    // A new OPEN REVIEW_EXPLAIN request gets its Telegram message like any new request.
    expect(vi.mocked(queueNotification).mock.calls.map((c) => c[1].targetId)).toEqual(["hx", "ho"]);

    // A newer row: kid columns change. A row without the keys keeps the stored values.
    await acked([U("help_requests", { ...explain, seenByKid: 1 }, 4)]);
    const withoutKeys = room.help("hx", "p1", null, null, { reason: "REVIEW_EXPLAIN", seenByKid: 0 });
    expect("reviewItemId" in withoutKeys).toBe(false);
    await acked([U("help_requests", withoutKeys, 5)]);
    const [hx] = await db.select().from(s.helpRequests).where(eq(s.helpRequests.id, "hx"));
    expect(hx).toMatchObject({ seenByKid: false, reviewItemId: "ri-1", reviewSessionId: "rs-1", srcSeq: 5 });
  });

  it("help_requests: a bad reviewItemId (not text, too long) is not acked", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    await acked([U("profiles", room.profile("p1"), 1)]);
    const rows = [
      U("help_requests", room.help("h1", "p1", null, null, { reason: "REVIEW_EXPLAIN", reviewItemId: 5 }), 2),
      U("help_requests", room.help("h2", "p1", null, null, { reason: "REVIEW_EXPLAIN", reviewSessionId: "x".repeat(65) }), 3),
    ];
    expect(await acked(rows)).toEqual([]);
    expect(warn.mock.calls).toEqual([
      ["sync_bad_row", "help_requests", "h1"],
      ["sync_bad_row", "help_requests", "h2"],
    ]);
    warn.mockRestore();
  });

  it("lessons: status and reviewed_at only on insert; title/subject only while PENDING_REVIEW; DRAFT ignored", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("lessons", room.lesson("l1", "p1"), 2)]);
    await acked([U("lessons", room.lesson("l1", "p1", { status: "READY", reviewedAt: 99, title: "Đọc lại" }), 3)]);
    let [row] = await db.select().from(s.lessons);
    expect(row).toMatchObject({ status: "PENDING_REVIEW", reviewedAt: null, title: "Đọc lại" });

    // The parent approved it: the decision owns status, title and subject now.
    await db.update(s.lessons).set({ status: "READY", title: "Tên của anh/chị", subject: "KHOA_HOC" }).where(eq(s.lessons.id, "l1"));
    await acked([U("lessons", room.lesson("l1", "p1", { title: "Tablet cũ", subject: "KHAC", sourceText: "mới" }), 4)]);
    [row] = await db.select().from(s.lessons);
    expect(row).toMatchObject({ status: "READY", title: "Tên của anh/chị", subject: "KHOA_HOC", sourceText: "mới" });

    // Backfill of a lesson approved in v1, and a DRAFT row (acked, never stored).
    const more = [
      U("lessons", room.lesson("l2", "p1", { status: "READY", reviewedAt: Date.parse("2026-11-11T00:00:00Z") }), 5),
      U("lessons", room.lesson("l3", "p1", { status: "DRAFT", submittedAt: null }), 6),
    ];
    expect(await acked(more)).toEqual(keys(more));
    const [l2] = await db.select().from(s.lessons).where(eq(s.lessons.id, "l2"));
    expect(l2?.status).toBe("READY");
    expect(l2?.reviewedAt?.toISOString()).toBe("2026-11-11T00:00:00.000Z");
    expect(await db.select().from(s.lessons).where(eq(s.lessons.id, "l3"))).toEqual([]);
  });

  it("profiles: insert only, and a delete is acked but ignored", async () => {
    await acked([U("profiles", room.profile("p1", { nickname: "Bin", grade: 2 }), 1)]);
    const later = [U("profiles", room.profile("p1", { nickname: "Khác", grade: 4 }), 2), D("profiles", "p1", 3)];
    expect(await acked(later)).toEqual(keys(later));
    const [row] = await db.select().from(s.profiles);
    expect(row).toMatchObject({ nickname: "Bin", grade: 2 });
  });

  it("profiles from Room v9 (animal + color keys, CONTRACT.md §20): new row inserted with no look; a pushed look never changes a row", async () => {
    const first = [U("profiles", room.profile("p1", { nickname: "Bin", grade: 2, animal: null, color: null }), 1)];
    expect(await acked(first)).toEqual(keys(first));
    const [row] = await db.select().from(s.profiles);
    expect(row).toMatchObject({ id: "p1", nickname: "Bin", grade: 2, animal: null, color: null });

    // Only the profile.look decision sets the look: a row push with a look is acked and ignored.
    const later = [U("profiles", room.profile("p1", { nickname: "Bin", grade: 2, animal: "TIGER", color: "BLUE" }), 2)];
    expect(await acked(later)).toEqual(keys(later));
    const newRow = [U("profiles", room.profile("p2", { nickname: "Na", grade: 4, animal: "CAT", color: "PINK" }), 3)];
    expect(await acked(newRow)).toEqual(keys(newRow));
    const rows = await db.select().from(s.profiles).orderBy(s.profiles.id);
    expect(rows.map((r) => [r.id, r.animal, r.color])).toEqual([
      ["p1", null, null],
      ["p2", null, null],
    ]);
  });

  it("lesson_pages: page_order is the tablet rowid, insert only, deletes ignored", async () => {
    await acked([U("lesson_pages", room.page("lp2", "l1", 12), 1), U("lesson_pages", room.page("lp1", "l1", 11), 2)]);
    await acked([U("lesson_pages", room.page("lp1", "l1", 99), 3), D("lesson_pages", "lp2", 4)]);
    const rows = await db.select().from(s.lessonPages).orderBy(s.lessonPages.pageOrder);
    expect(rows.map((r) => [r.id, r.pageOrder])).toEqual([
      ["lp1", 11],
      ["lp2", 12],
    ]);
  });

  it("review_items (old schedule-only shape): only box, due_date and last_result_correct of an existing id", async () => {
    await acked([U("profiles", room.profile("p1"), 1)]);
    await db.insert(s.reviewItems).values({
      id: "ri1",
      lessonId: "l1",
      profileId: "p1",
      position: 0,
      question: "Cây cần gì?",
      answer: "Nước",
      hint: "",
      criteria: "",
      sourceQuote: "",
      origin: "BOOK",
      box: 1,
      dueDate: null,
      lastResultCorrect: null,
      createdOrder: 1,
    });
    const day = Date.parse("2026-11-14T00:00:00Z") / 86_400_000;
    const rows = [
      U("review_items", room.schedule("ri1", { box: 3, dueDate: day, lastResultCorrect: 0, question: "đổi" }), 5),
      U("review_items", room.schedule("ri9"), 6), // unknown id: acked, not created
    ];
    expect(await acked(rows)).toEqual(keys(rows));
    let [item] = await db.select().from(s.reviewItems);
    expect(item).toMatchObject({ question: "Cây cần gì?", box: 3, dueDate: "2026-11-14", lastResultCorrect: false, srcSeq: 5 });
    expect(await db.select().from(s.reviewItems).where(eq(s.reviewItems.id, "ri9"))).toEqual([]);

    await acked([U("review_items", room.schedule("ri1", { box: 1, dueDate: null, lastResultCorrect: null }), 4)]); // older
    [item] = await db.select().from(s.reviewItems);
    expect(item).toMatchObject({ box: 3, dueDate: "2026-11-14" });
    await acked([D("review_items", "ri1", 9)]); // ignored
    expect(await db.select().from(s.reviewItems)).toHaveLength(1);
  });

  it("a bad row is not acked and is logged by table + id only; the other rows are stored", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const good = U("questions", room.question("q1", "s1"), 1);
    const rows = [
      good,
      U("questions", room.question("q2", "s1", { mathJson: "not json", label: "child text" }), 2),
      U("questions", room.question("q3", "s1", { status: "WEIRD" }), 3),
      U("attempts", room.attempt("a1", "q1", { correct: 2 }), 4),
      U("check_sessions", room.checkSession("s9", "p1", { startedAt: "yesterday" }), 5),
      { ...U("questions", room.question("q4", "s1"), 6), id: "other-id" },
      { table: "photos" as const, id: "ph1", op: "U" as const, seq: 7, row: null },
      U("questions", room.question("q5", "s1", { taskText: "a\u0000b" }), 8),
    ];
    expect(await acked(rows)).toEqual(keys([good]));
    expect((await db.select().from(s.questions)).map((r) => r.id)).toEqual(["q1"]);
    const logged = warn.mock.calls.map((c) => c.join(" "));
    expect(logged).toContain("sync_bad_row questions q2");
    expect(logged.join("\n")).not.toContain("child text");
    warn.mockRestore();
  });

  it("rows of a profile the server does not have are not acked (the FK would fail the batch)", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const rows = [
      U("profiles", room.profile("p1"), 1),
      U("check_sessions", room.checkSession("s1", "p1"), 2),
      U("check_sessions", room.checkSession("s2", "p-unknown"), 3),
      U("help_requests", room.help("h1", "p-unknown", "s2", null), 4),
    ];
    expect(await acked(rows)).toEqual(keys(rows.slice(0, 2)));
    expect((await db.select().from(s.checkSessions)).map((r) => r.id)).toEqual(["s1"]);
    warn.mockRestore();
  });

  it("rejects a body over 128 KB before parsing, also without Content-Length", async () => {
    const big = JSON.stringify(pushBody([U("app_events", room.appEvent("e1", { detail: "x".repeat(MAX_PUSH_BYTES) }), 1)]));
    const withHeader = await push([], INSTALL, {
      method: "POST",
      headers: { "content-type": "application/json", "content-length": String(Buffer.byteLength(big)) },
      body: big,
    });
    expect(withHeader.status).toBe(400);
    expect(await withHeader.json()).toMatchObject({ code: "INVALID_BODY" });

    const stream = new ReadableStream({
      start(c) {
        c.enqueue(new TextEncoder().encode(big));
        c.close();
      },
    });
    const noHeader = await push([], INSTALL, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: stream,
      duplex: "half",
    } as RequestInit);
    expect(noHeader.status).toBe(400);
    expect(await db.select().from(s.appEvents)).toEqual([]);

    const notJson = await push([], INSTALL, { method: "POST", headers: { "content-length": "5" }, body: "{oops" });
    expect(notJson.status).toBe(400);
    const tooMany = await push(Array.from({ length: 101 }, (_, i) => U("app_events", room.appEvent(`e${i}`), i)));
    expect(tooMany.status).toBe(400);
  });

  it("queues one notification per new OPEN help request and new PENDING_REVIEW lesson", async () => {
    const rows = [
      U("profiles", room.profile("p1"), 1),
      U("help_requests", room.help("h1", "p1", "s1", "q1"), 2),
      U("help_requests", room.help("h2", "p1", "s1", null, { status: "RESOLVED" }), 3), // v1 backfill
      U("lessons", room.lesson("l1", "p1", { extracted: 1 }), 4),
      U("lessons", room.lesson("l2", "p1", { extracted: 0, title: "", sourceText: "" }), 5),
      U("lessons", room.lesson("l3", "p1", { status: "READY" }), 6),
    ];
    await acked(rows);
    expect(vi.mocked(queueNotification).mock.calls.map((c) => c[1])).toEqual([
      { kind: "LESSON_REVIEW", targetId: "l1", text: "msg LESSON_REVIEW l1" },
      { kind: "LESSON_UNREAD", targetId: "l2", text: "msg LESSON_UNREAD l2" },
      { kind: "HELP", targetId: "h1", text: "msg HELP h1" },
    ]);

    // The same rows again, and newer versions of them: no new message.
    await acked(rows);
    await acked([U("help_requests", room.help("h1", "p1", "s1", "q1", { seenByKid: 1 }), 9)]);
    expect(queueNotification).toHaveBeenCalledTimes(3);
    expect(messageFor).toHaveBeenCalledTimes(3);
  });

  it("a notification error does not fail the saved push", async () => {
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    vi.mocked(queueNotification).mockRejectedValueOnce(new TypeError("telegram down"));
    const rows = [U("profiles", room.profile("p1"), 1), U("help_requests", room.help("h1", "p1", null, null), 2)];
    expect(await acked(rows)).toEqual(keys(rows));
    expect(error.mock.calls[0]).toEqual(["notify_failed", "HELP", "h1", "TypeError"]);
    error.mockRestore();
  });

  it("deletes of tables that never delete on the server are acked and ignored", async () => {
    await acked([U("profiles", room.profile("p1"), 1), U("help_requests", room.help("h1", "p1", null, null), 2), U("lessons", room.lesson("l1", "p1"), 3)]);
    const rows = [D("help_requests", "h1", 10), D("lessons", "l1", 11)];
    expect(await acked(rows)).toEqual(keys(rows));
    expect(await db.select().from(s.helpRequests)).toHaveLength(1);
    expect(await db.select().from(s.lessons)).toHaveLength(1);
  });
});
