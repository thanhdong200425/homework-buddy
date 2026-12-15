import { eq } from "drizzle-orm";
import { LessonDetail, LessonList } from "../../src/shared/web-api";
import { itemChanges, maxBotEdits } from "../../src/worker/bot/edits";
import type { Db } from "../../src/worker/db/client";
import { botActions, changeFeed, lessons, reviewItems } from "../../src/worker/db/schema";
import { setNotifyDbForTest } from "../../src/worker/notify/telegram";
import { freshDb } from "../core/rows";
import { botEnv, botLogin, call, draftItem, fullApp, ownerCookie, sameItems, seedLesson, stubFetch, type TestEnv } from "./support";

let db: Db;
let env: TestEnv;

beforeEach(async () => {
  db = await freshDb();
  env = await botEnv();
  setNotifyDbForTest(() => ({ db, close: async () => {} }));
  stubFetch();
  await seedLesson(db, "l9", { items: 9 });
});
afterEach(() => {
  setNotifyDbForTest(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;

/** 9 draft items with [changed] of them edited (answer text), the rest the same. */
function withEdits(changed: number) {
  return sameItems(9).map((it, i) => (i < changed ? { ...it, answer: `${it.answer} (sửa)` } : it));
}

const approve = (cookie: string, items: unknown[], decisionId = uuid(1)) =>
  call(fullApp(db), env, "/api/web/lessons/l9/approve", {
    method: "POST",
    cookie,
    body: { decisionId, title: "Bài 12: Phép cộng", subject: "TOAN", items },
  });

describe("itemChanges", () => {
  it("itemChangesFindsAddedRemovedChanged", () => {
    const draft = [draftItem(1), draftItem(2), draftItem(3), draftItem(4)];
    const approved = [
      draftItem(1), // same
      { ...draftItem(2), question: "  Câu hỏi số 2?  " }, // only spaces: same after trim
      { ...draftItem(3), answer: "Đáp án mới" }, // changed
      { question: "Câu mới?", answer: "Mới", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" as const }, // added (no id)
      { ...draftItem(1) }, // the same id twice → added
      // d4 is missing → removed
    ];
    const changes = itemChanges(draft, approved);
    expect(changes).toEqual([
      { before: draftItem(3), after: { ...draftItem(3), answer: "Đáp án mới" } },
      { before: null, after: approved[3] },
      { before: null, after: approved[4] },
      { before: draftItem(4), after: null },
    ]);
  });

  it("maxBotEdits rounds down", () => {
    expect([maxBotEdits(9), maxBotEdits(8), maxBotEdits(3), maxBotEdits(2), maxBotEdits(0)]).toEqual([3, 2, 1, 0, 0]);
  });
});

describe("bot approve with edits", () => {
  it("botApproveWithFewEditsSavesBotAction", async () => {
    const cookie = await botLogin(fullApp(db), env);
    // 1 changed + 1 removed (d9) + 1 added = 3 changes, the limit for 9 items.
    const items = [...withEdits(1).slice(0, 8), { question: "Câu thêm?", answer: "Thêm", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" }];
    const res = await approve(cookie, items);
    expect(res.status).toBe(200);

    const [lesson] = await db.select({ status: lessons.status, decidedBy: lessons.decidedBy }).from(lessons).where(eq(lessons.id, "l9"));
    expect(lesson).toEqual({ status: "READY", decidedBy: "web-bot" });
    const [feed] = await db.select({ source: changeFeed.source }).from(changeFeed);
    expect(feed?.source).toBe("web-bot");
    const actions = await db.select().from(botActions);
    expect(actions).toHaveLength(1);
    expect(actions[0]).toMatchObject({ kind: "LESSON_APPROVE", lessonId: "l9", targetId: "l9", decisionId: uuid(1), editedCount: 3 });
    expect(actions[0]!.changes).toHaveLength(3);

    const list = LessonList.parse(await (await call(fullApp(db), env, "/api/web/lessons?status=READY", { cookie })).json());
    expect(list.lessons[0]).toMatchObject({ id: "l9", decidedBy: "Grok Bot", botEditCount: 3, openFlag: null });
    const owner = await ownerCookie(db);
    const detail = LessonDetail.parse(await (await call(fullApp(db), env, "/api/web/lessons/l9", { cookie: owner })).json());
    expect(detail.lesson.decidedBy).toBe("Grok Bot");
    expect(detail.botChanges).toHaveLength(3);
    expect(detail.botChanges?.[0]).toMatchObject({ before: { id: "d1", answer: "Đáp án 1" }, after: { id: "d1", answer: "Đáp án 1 (sửa)" } });
  });

  it("botApproveWithTooManyEditsIs422AndChangesNothing", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    const cookie = await botLogin(fullApp(db), env);
    const res = await approve(cookie, withEdits(4));
    expect(res.status).toBe(422);
    expect(await res.json()).toMatchObject({ code: "TOO_MANY_EDITS", changed: 4, allowed: 3 });
    const [lesson] = await db.select({ status: lessons.status, decidedBy: lessons.decidedBy }).from(lessons).where(eq(lessons.id, "l9"));
    expect(lesson).toEqual({ status: "PENDING_REVIEW", decidedBy: null });
    expect(await db.select().from(botActions)).toHaveLength(0);
    expect(await db.select().from(changeFeed)).toHaveLength(0);
    expect(await db.select().from(reviewItems)).toHaveLength(0);
  });

  it("a 2-item lesson allows no edit for the bot", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    await seedLesson(db, "l2", { items: 2 });
    const cookie = await botLogin(fullApp(db), env);
    const res = await call(fullApp(db), env, "/api/web/lessons/l2/approve", {
      method: "POST",
      cookie,
      body: { decisionId: uuid(5), title: "T", subject: "TOAN", items: [draftItem(1)] },
    });
    expect(res.status).toBe(422);
  });

  it("ownerApproveHasNoEditLimit", async () => {
    const cookie = await ownerCookie(db);
    const res = await approve(cookie, withEdits(9));
    expect(res.status).toBe(200);
    const [lesson] = await db.select({ decidedBy: lessons.decidedBy }).from(lessons).where(eq(lessons.id, "l9"));
    expect(lesson?.decidedBy).toBe("web");
    expect(await db.select().from(botActions)).toHaveLength(0);
    const list = LessonList.parse(await (await call(fullApp(db), env, "/api/web/lessons?status=READY", { cookie })).json());
    expect(list.lessons[0]).toMatchObject({ decidedBy: "web", botEditCount: 0 });
  });

  it("replayedBotApproveAddsOneActionRow", async () => {
    const cookie = await botLogin(fullApp(db), env);
    const first = await approve(cookie, withEdits(2));
    const second = await approve(cookie, withEdits(2));
    expect(first.status).toBe(200);
    expect(second.status).toBe(200);
    expect(await second.json()).toEqual(await first.json());
    const actions = await db.select().from(botActions);
    expect(actions).toHaveLength(1);
    expect(actions[0]?.editedCount).toBe(2);
  });

  it("a bot approve that loses to another decision is 409 and saves no action", async () => {
    const owner = await ownerCookie(db);
    expect((await approve(owner, sameItems(9), uuid(7))).status).toBe(200);
    const cookie = await botLogin(fullApp(db), env);
    const res = await approve(cookie, withEdits(5), uuid(8));
    expect(res.status).toBe(409);
    expect(await res.json()).toMatchObject({ code: "ALREADY_DECIDED" });
    expect(await db.select().from(botActions)).toHaveLength(0);
  });

  it("a bot reject saves a LESSON_REJECT action", async () => {
    const cookie = await botLogin(fullApp(db), env);
    const res = await call(fullApp(db), env, "/api/web/lessons/l9/reject", { method: "POST", cookie, body: { decisionId: uuid(9) } });
    expect(res.status).toBe(200);
    const actions = await db.select().from(botActions);
    expect(actions).toEqual([expect.objectContaining({ kind: "LESSON_REJECT", lessonId: "l9", decisionId: uuid(9), editedCount: 0, changes: null })]);
    const [lesson] = await db.select({ decidedBy: lessons.decidedBy }).from(lessons).where(eq(lessons.id, "l9"));
    expect(lesson?.decidedBy).toBe("web-bot");
  });
});
