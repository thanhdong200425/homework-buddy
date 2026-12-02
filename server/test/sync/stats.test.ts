// Stats on a small data set. Now = Thursday 2026-11-12 10:00 Vietnam time (03:00 UTC).
// - C1 starts Sunday 2026-11-08 23:30 VN and C2 starts Monday 2026-11-09 00:30 VN. In UTC both are on
//   2026-11-08, so a UTC grouping would put them in the same day and week.
import { Stats } from "../../src/shared/web-api";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { aiUsage, kidStats, overviewRows, sessionSummaries, vnDay } from "../../src/worker/stats/queries";
import { currentStreak } from "../../src/worker/stats/streak";
import { webRoutes } from "../../src/worker/web/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { NOW, resetDb } from "./support";

vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/stats/streak", async () => {
  const fake = await import("./fakes/streak");
  return { currentStreak: vi.fn(fake.currentStreak) };
});
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn() }));
vi.mock("../../src/worker/notify/telegram", () => ({ messageFor: vi.fn(), queueNotification: vi.fn() }));
vi.mock("../../src/worker/auth/devices", () => ({ listDevices: vi.fn(async () => []), revokeDevice: vi.fn() }));

const SRC = { srcInstall: "i", srcSeq: 1 };
/** A Vietnam wall-clock time → Date. */
const vn = (local: string) => new Date(`${local}+07:00`);

let db: Db;

beforeAll(async () => {
  db = await resetDb();
  await seed();
});

beforeEach(() => {
  vi.mocked(currentStreak).mockClear();
});

const q = (id: string, sessionId: string, over: Partial<typeof s.questions.$inferInsert>): typeof s.questions.$inferInsert => ({
  id,
  sessionId,
  questionIndex: 0,
  label: id,
  type: "ARITHMETIC",
  taskText: `task ${id}`,
  passageText: "",
  readAnswer: "",
  math: { left: "1", op: "+", right: "1", result: "2", blank: "RESULT" },
  unsure: [],
  readFixedByKid: false,
  status: "CORRECT",
  outcome: "FIRST_TRY",
  helpLevel: 0,
  hints: [],
  messageForKid: "",
  wrongAttempts: 0,
  ...SRC,
  ...over,
});

async function seed() {
  await db.insert(s.profiles).values([
    { id: "p1", nickname: "Bin", grade: 2, ...SRC },
    { id: "p2", nickname: "Na", grade: 4, ...SRC },
  ]);
  const check = (id: string, start: string, end: string | null, profileId = "p1") => ({
    id,
    profileId,
    startedAt: vn(start),
    completedAt: end === null ? null : vn(end),
    ...SRC,
  });
  await db.insert(s.checkSessions).values([
    check("c0", "2026-10-20T10:00:00", "2026-10-20T10:10:00"), // old: outside 2 weeks, but a done day
    check("c1", "2026-11-08T23:30:00", "2026-11-08T23:50:00"), // Sunday, 20 min
    check("c2", "2026-11-09T00:30:00", "2026-11-09T01:00:00"), // Monday, 30 min
    check("c3", "2026-11-10T19:00:00", "2026-11-10T20:30:00"), // 90 min → 60
    check("c4", "2026-11-11T08:00:00", null), // not finished: not in stats
    check("x1", "2026-11-10T09:00:00", "2026-11-10T09:30:00", "p2"), // another child
  ]);
  await db.insert(s.questions).values([
    q("q0", "c0", {}),
    q("q1", "c1", { questionIndex: 0 }),
    q("q2", "c1", { questionIndex: 1, type: "READING", outcome: "AFTER_HINT", readFixedByKid: true }),
    // Parent regraded: the question still says NEEDS_HELP, the help decision says BY_PARENT.
    q("q3", "c1", { questionIndex: 2, status: "NEEDS_HELP", outcome: null, wrongAttempts: 3 }),
    q("q4", "c2", { type: "OTHER", status: "NEEDS_HELP", outcome: null, wrongAttempts: 1 }),
    q("q5", "c2", { questionIndex: 1, status: "READ", outcome: null }),
    q("q6", "c3", { outcome: "AFTER_GUIDANCE" }),
    q("q7", "c4", { status: "NEEDS_HELP", outcome: null, wrongAttempts: 9 }),
    q("qx", "x1", { status: "NEEDS_HELP", outcome: null, wrongAttempts: 5 }),
  ]);
  await db.insert(s.attempts).values({ id: "a3", questionId: "q3", answer: "3", source: "KEYPAD", correct: false, at: vn("2026-11-08T23:40:00"), ...SRC });
  const help = (id: string, questionId: string | null, sessionId: string, over: Partial<typeof s.helpRequests.$inferInsert>) => ({
    id,
    profileId: "p1",
    sessionId,
    questionId,
    reason: "TOO_MANY_TRIES",
    status: "OPEN",
    createdAt: vn("2026-11-09T00:45:00"),
    seenByKid: false,
    ...SRC,
    ...over,
  });
  await db.insert(s.helpRequests).values([
    help("h3old", "q3", "c1", {
      reason: "CANNOT_GRADE",
      status: "RESOLVED",
      verdict: "INCORRECT",
      questionPatch: { status: "INCORRECT", outcome: null, hints: [], messageForKid: "x" },
      resolvedAt: vn("2026-11-09T07:00:00"),
      createdAt: vn("2026-11-08T23:45:00"),
    }),
    help("h3", "q3", "c1", {
      reason: "CANNOT_GRADE",
      status: "RESOLVED",
      verdict: "CORRECT",
      questionPatch: { status: "CORRECT", outcome: "BY_PARENT", hints: [], messageForKid: "y" },
      resolvedAt: vn("2026-11-09T08:00:00"), // the latest decision wins
    }),
    help("h4", "q4", "c2", {}),
    help("hp", null, "c2", { reason: "UNREADABLE" }),
  ]);

  await db.insert(s.lessons).values({
    id: "L1",
    profileId: "p1",
    subject: "TU_NHIEN_XA_HOI",
    title: "Cây xanh",
    sourceText: "",
    status: "READY",
    extracted: true,
    createdAt: vn("2026-11-01T10:00:00"),
    ...SRC,
  });
  const item = (id: string, position: number) => ({
    id,
    lessonId: "L1",
    profileId: "p1",
    position,
    question: `Câu ${id}`,
    answer: "a",
    hint: "",
    criteria: "",
    sourceQuote: "",
    origin: "BOOK",
    box: 1,
    createdOrder: position,
  });
  await db.insert(s.reviewItems).values([item("I1", 0), item("I2", 1), item("I3", 2)]);
  await db.insert(s.reviewSessions).values({
    id: "r1",
    profileId: "p1",
    startedAt: vn("2026-11-11T20:00:00"),
    completedAt: vn("2026-11-11T20:10:00"),
    ...SRC,
  });
  const ra = (id: string, itemId: string, minute: number, verdict: string | null, source = "TYPED") => ({
    id,
    sessionId: "r1",
    itemId,
    answer: "x",
    source,
    verdict,
    note: "",
    at: vn(`2026-11-11T20:0${minute}:00`),
    ...SRC,
  });
  await db.insert(s.reviewAttempts).values([
    ra("ra1", "I1", 1, "CORRECT"), // first try
    ra("ra2", "I2", 2, "INCORRECT"),
    ra("ra3", "I2", 3, "CORRECT"), // after help
    ra("ra4", "I3", 4, null, "DONT_KNOW"),
    ra("ra5", "I3", 5, "INCORRECT"), // never correct
  ]);

  await db.insert(s.lessons).values({
    id: "L2",
    profileId: "p1",
    subject: "KHAC",
    title: "",
    sourceText: "",
    status: "PENDING_REVIEW",
    extracted: false,
    createdAt: NOW,
    ...SRC,
  });
}

describe("kidStats", () => {
  it("weekly numbers by Vietnam week and subject, help decision first, review per (session, item)", async () => {
    const stats = Stats.parse(await kidStats(db, "p1", 2, NOW));
    expect(stats.weekly).toEqual([
      { week: "2026-11-02", subject: "TIENG_VIET", firstTry: 0, afterHelp: 1, byParent: 0, wrong: 0 },
      { week: "2026-11-02", subject: "TOAN", firstTry: 1, afterHelp: 0, byParent: 1, wrong: 0 },
      { week: "2026-11-09", subject: "KHAC", firstTry: 0, afterHelp: 0, byParent: 0, wrong: 1 },
      { week: "2026-11-09", subject: "TOAN", firstTry: 0, afterHelp: 1, byParent: 0, wrong: 0 },
      { week: "2026-11-09", subject: "TU_NHIEN_XA_HOI", firstTry: 1, afterHelp: 1, byParent: 0, wrong: 1 },
    ]);
  });

  it("weak types, weak lessons, top wrong, reliability", async () => {
    const stats = await kidStats(db, "p1", 2, NOW);
    expect(stats.weakTypes).toEqual([
      { type: "OTHER", total: 1, wrong: 1 },
      { type: "ARITHMETIC", total: 3, wrong: 0 }, // q5 (READ) has no result yet
      { type: "READING", total: 1, wrong: 0 },
    ]);
    expect(stats.weakLessons).toEqual([{ lessonId: "L1", title: "Cây xanh", subject: "TU_NHIEN_XA_HOI", total: 3, wrong: 1 }]);
    expect(stats.topWrong).toEqual([
      { kind: "CHECK", text: "task q3", wrongAttempts: 3, lastAt: vn("2026-11-08T23:40:00").toISOString() },
      { kind: "REVIEW", text: "Câu I3", wrongAttempts: 2, lastAt: vn("2026-11-11T20:05:00").toISOString() },
      { kind: "REVIEW", text: "Câu I2", wrongAttempts: 1, lastAt: vn("2026-11-11T20:02:00").toISOString() },
      { kind: "CHECK", text: "task q4", wrongAttempts: 1, lastAt: vn("2026-11-09T00:30:00").toISOString() },
    ]);
    expect(stats.reliability).toEqual({ questions: 6, readFixedByKid: 1, cannotGrade: 2, unreadable: 1 });
  });

  it("study minutes per Vietnam day, each session at most 60", async () => {
    const stats = await kidStats(db, "p1", 2, NOW);
    expect(stats.studyMinutesDaily).toEqual([
      { day: "2026-11-08", minutes: 20 },
      { day: "2026-11-09", minutes: 30 },
      { day: "2026-11-10", minutes: 60 },
      { day: "2026-11-11", minutes: 10 },
    ]);
  });

  it("streak: currentStreak with the Vietnam dates of every finished session", async () => {
    const stats = await kidStats(db, "p1", 2, NOW);
    expect(currentStreak).toHaveBeenCalledWith(new Set(["2026-10-20", "2026-11-08", "2026-11-09", "2026-11-10", "2026-11-11"]), "2026-11-12");
    expect(stats.streakDays).toBe(4); // today not done yet: 11 → 10 → 9 → 8 (Sunday counts when done)
  });

  it("a longer window includes the old session", async () => {
    const stats = await kidStats(db, "p1", 8, NOW);
    expect(stats.weekly[0]).toEqual({ week: "2026-10-19", subject: "TOAN", firstTry: 1, afterHelp: 0, byParent: 0, wrong: 0 });
  });
});

describe("session list and overview", () => {
  it("newest first, both kinds, with final results; paging with before", async () => {
    const page1 = await sessionSummaries(db, "p1", null, 2);
    expect(page1.map((x) => [x.kind, x.id])).toEqual([
      ["REVIEW", "r1"],
      ["CHECK", "c4"],
    ]);
    expect(page1[0]).toMatchObject({ total: 3, firstTry: 1, afterHelp: 1, notRight: 1 });
    expect(page1[1]).toMatchObject({ total: 1, firstTry: 0, afterHelp: 0, notRight: 1, completedAt: null });

    const page2 = await sessionSummaries(db, "p1", new Date(page1[1]?.startedAt ?? ""), 3);
    expect(page2.map((x) => x.id)).toEqual(["c3", "c2", "c1"]);
    expect(page2[2]).toMatchObject({ total: 3, firstTry: 1, afterHelp: 1, notRight: 1 }); // q3 = BY_PARENT
    expect(page2[1]).toMatchObject({ total: 2, firstTry: 0, afterHelp: 0, notRight: 1 }); // q5 unfinished

    const res = await mountForTest(webRoutes, "/api/web", { db, session: { email: "e" }, now: () => NOW }).request(
      "/api/web/kids/p1/sessions?limit=2",
      { method: "GET" },
      fakeEnv(),
      fakeCtx().ctx,
    );
    const body = (await res.json()) as { nextBefore: string | null };
    expect(body.nextBefore).toBe(vn("2026-11-11T08:00:00").toISOString());
  });

  it("overview numbers per child", async () => {
    const rows = await overviewRows(db);
    expect(rows).toEqual([
      { id: "p1", nickname: "Bin", grade: 2, animal: null, color: null, last_session_at: vn("2026-11-11T20:00:00").toISOString(), pending_lessons: 1, open_help: 2 },
      { id: "p2", nickname: "Na", grade: 4, animal: null, color: null, last_session_at: vn("2026-11-10T09:00:00").toISOString(), pending_lessons: 0, open_help: 0 },
    ]);
  });

  it("REVIEW_EXPLAIN requests (CONTRACT §16): an open one counts as open help, never as 'cannot grade' or 'unreadable'", async () => {
    const before = await kidStats(db, "p1", 8, NOW);
    const explain = (id: string, status: string) => ({
      id,
      profileId: "p1",
      sessionId: null,
      questionId: null,
      reviewItemId: "I1",
      reviewSessionId: "r1",
      reason: "REVIEW_EXPLAIN",
      status,
      createdAt: vn("2026-11-11T20:10:00"),
      seenByKid: false,
      note: status === "RESOLVED" ? "Giải thích" : null,
      ...SRC,
    });
    await db.insert(s.helpRequests).values([explain("hx1", "OPEN"), explain("hx2", "RESOLVED")]);

    const after = await kidStats(db, "p1", 8, NOW);
    expect(after.reliability).toEqual(before.reliability);
    expect(after.weekly).toEqual(before.weekly);
    expect((await overviewRows(db)).find((r) => r.id === "p1")?.open_help).toBe(3);
  });
});

describe("AI usage", () => {
  it("days and month in Vietnam time", async () => {
    const usageDb = await resetDb();
    const call = (taskId: string, at: string, cost: number, ok: boolean | null, errorCode: string | null = null) => ({
      taskId,
      kind: "READ",
      promptVersion: "read_v1",
      model: "claude-haiku-5-5",
      costMicroUsd: cost,
      ok,
      errorCode,
      createdAt: vn(at),
    });
    await usageDb.insert(s.aiCalls).values([
      call("t1", "2026-10-31T23:30:00", 1000, true), // last month in VN (but 2026-10-31 16:30 UTC)
      call("t2", "2026-11-01T00:30:00", 2000, true), // this month in VN, still October in UTC
      call("t3", "2026-11-11T23:59:00", 300, false, "AI_BUSY"),
      call("t4", "2026-11-12T00:01:00", 400, false, "AI_BUSY"),
      call("t5", "2026-11-12T09:00:00", 500, null), // still running: not an error
      call("t6", "2026-11-12T09:30:00", 0, false, "AI_REFUSED"),
    ]);
    const usage = await aiUsage(usageDb, fakeEnv({ AI_DAILY_CALL_LIMIT: "250", AI_MONTHLY_USD_LIMIT: "2.5" }), 2, NOW);
    expect(usage.daily).toEqual([
      { day: "2026-11-11", calls: 1, errors: 1, costMicroUsd: 300 },
      { day: "2026-11-12", calls: 3, errors: 2, costMicroUsd: 900 },
    ]);
    expect(usage.monthCostMicroUsd).toBe(2000 + 300 + 400 + 500);
    expect(usage.limits).toEqual({ dailyCalls: 250, monthlyUsd: 2.5 });
    expect(usage.errorsByCode).toEqual([
      { code: "AI_BUSY", count: 2 },
      { code: "AI_REFUSED", count: 1 },
    ]);
  });

  it("vnDay uses Vietnam time", () => {
    expect(vnDay(new Date("2026-11-11T17:00:00Z"))).toBe("2026-11-12");
    expect(vnDay(new Date("2026-11-11T16:59:59Z"))).toBe("2026-11-11");
  });
});
