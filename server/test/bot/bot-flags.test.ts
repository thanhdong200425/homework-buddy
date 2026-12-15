import { eq } from "drizzle-orm";
import { LessonDetail, LessonList, OpenFlag } from "../../src/shared/web-api";
import type { Db } from "../../src/worker/db/client";
import { botActions, notifications, reviewFlags } from "../../src/worker/db/schema";
import { setNotifyDbForTest } from "../../src/worker/notify/telegram";
import { freshDb } from "../core/rows";
import {
  botEnv,
  botLogin,
  call,
  fullApp,
  ORIGIN,
  ownerCookie,
  sameItems,
  seedLesson,
  seedVariant,
  stubFetch,
  type TestEnv,
} from "./support";

let db: Db;
let env: TestEnv;
let fetchStub: ReturnType<typeof stubFetch>;

const NOTE = "Câu hỏi số 2? nói bé 15 tuổi có con, rất phi lý";

beforeEach(async () => {
  db = await freshDb();
  env = await botEnv();
  setNotifyDbForTest(() => ({ db, close: async () => {} }));
  fetchStub = stubFetch();
  await seedLesson(db, "l1", { items: 3 });
});
afterEach(() => {
  setNotifyDbForTest(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;

const flagLesson = (cookie: string, id = "l1", body: unknown = { category: "ABSURD", note: NOTE }) =>
  call(fullApp(db), env, `/api/web/lessons/${id}/flag`, { method: "POST", cookie, body });

describe("flags", () => {
  it("flagLessonStoresFlagAndQueuesTelegram", async () => {
    const cookie = await botLogin(fullApp(db), env);
    const res = await flagLesson(cookie);
    expect(res.status).toBe(201);
    const flag = OpenFlag.parse(await res.json());
    expect(flag).toMatchObject({ category: "ABSURD", note: NOTE });

    const [row] = await db.select().from(reviewFlags);
    expect(row).toMatchObject({ id: flag.id, targetKind: "LESSON", targetId: "l1", lessonId: "l1", createdBy: "web-bot", resolvedAt: null });

    const [n] = await db.select().from(notifications);
    expect(n).toMatchObject({ kind: "REVIEW_FLAG", targetId: flag.id });
    expect(n!.text).toBe(`🚩 Bot cần anh/chị xem 1 bài (Toán, "Bài 12: Phép cộng"): Phi lý.\nMở: ${ORIGIN}/lessons/l1`);
    // Never the bot's note or an item text.
    expect(n!.text).not.toContain("15 tuổi");
    expect(n!.text).not.toContain("Câu hỏi số");
    expect(fetchStub.telegramTexts()).toEqual([n!.text]);

    const actions = await db.select().from(botActions);
    expect(actions).toEqual([expect.objectContaining({ kind: "FLAG", lessonId: "l1", targetId: "l1", decisionId: flag.id })]);

    const list = LessonList.parse(await (await call(fullApp(db), env, "/api/web/lessons", { cookie })).json());
    expect(list.lessons[0]?.openFlag).toEqual(flag);
    const detail = LessonDetail.parse(await (await call(fullApp(db), env, "/api/web/lessons/l1", { cookie })).json());
    expect(detail.lesson.openFlag).toEqual(flag);
  });

  it("secondOpenFlagIs409", async () => {
    const cookie = await botLogin(fullApp(db), env);
    expect((await flagLesson(cookie)).status).toBe(201);
    const second = await flagLesson(cookie, "l1", { category: "UNSURE", note: "again" });
    expect(second.status).toBe(409);
    expect(await second.json()).toMatchObject({ code: "ALREADY_FLAGGED" });
    expect(await db.select().from(reviewFlags)).toHaveLength(1);
    expect(await db.select().from(notifications)).toHaveLength(1);
  });

  it("flagOnReadyLessonIs409", async () => {
    await seedLesson(db, "lr", { status: "READY" });
    const cookie = await botLogin(fullApp(db), env);
    const res = await flagLesson(cookie, "lr");
    expect(res.status).toBe(409);
    expect(await res.json()).toMatchObject({ code: "NOT_PENDING" });
    expect((await flagLesson(cookie, "nope")).status).toBe(404);
    expect(await db.select().from(reviewFlags)).toHaveLength(0);
  });

  it("a bad flag body is 400", async () => {
    const cookie = await botLogin(fullApp(db), env);
    expect((await flagLesson(cookie, "l1", { category: "OTHER", note: "x" })).status).toBe(400);
    expect((await flagLesson(cookie, "l1", { category: "UNSURE", note: "   " })).status).toBe(400);
    expect((await flagLesson(cookie, "l1", { category: "UNSURE", note: "x".repeat(501) })).status).toBe(400);
  });

  it("ownerApproveResolvesFlag", async () => {
    const bot = await botLogin(fullApp(db), env);
    expect((await flagLesson(bot)).status).toBe(201);
    const owner = await ownerCookie(db);
    const res = await call(fullApp(db), env, "/api/web/lessons/l1/approve", {
      method: "POST",
      cookie: owner,
      body: { decisionId: uuid(1), title: "Bài 12", subject: "TOAN", items: sameItems(3) },
    });
    expect(res.status).toBe(200);
    const [flag] = await db.select().from(reviewFlags);
    expect(flag?.resolvedBy).toBe("web");
    expect(flag?.resolvedAt).not.toBeNull();
    const list = LessonList.parse(await (await call(fullApp(db), env, "/api/web/lessons?status=READY", { cookie: owner })).json());
    expect(list.lessons[0]?.openFlag).toBeNull();
    // A new flag is possible again only on a waiting lesson.
    expect((await flagLesson(bot)).status).toBe(409);
  });

  it("an owner flag sends no Telegram message", async () => {
    const owner = await ownerCookie(db);
    expect((await flagLesson(owner)).status).toBe(201);
    expect(await db.select().from(notifications)).toHaveLength(0);
    expect(await db.select().from(botActions)).toHaveLength(0);
    const [row] = await db.select().from(reviewFlags);
    expect(row?.createdBy).toBe("web");
  });

  it("variantDecideResolvesVariantFlag", async () => {
    await seedVariant(db, "lr");
    const bot = await botLogin(fullApp(db), env);
    const res = await call(fullApp(db), env, "/api/web/review-variants/v1/flag", {
      method: "POST",
      cookie: bot,
      body: { category: "UNETHICAL", note: "Câu biến thể bí mật? không ổn" },
    });
    expect(res.status).toBe(201);
    const flag = OpenFlag.parse(await res.json());
    const [n] = await db.select().from(notifications).where(eq(notifications.kind, "REVIEW_FLAG"));
    expect(n!.text).toBe(`🚩 Bot cần anh/chị xem 1 câu ôn (Toán, "Bài 12: Phép cộng"): Sai đạo đức.\nMở: ${ORIGIN}/lessons/lr`);
    expect(n!.text).not.toContain("bí mật");

    const detail = LessonDetail.parse(await (await call(fullApp(db), env, "/api/web/lessons/lr", { cookie: bot })).json());
    expect(detail.variants?.find((v) => v.id === "v1")?.openFlag).toEqual(flag);
    // The lesson list shows the variant flag on its lesson.
    const list = LessonList.parse(await (await call(fullApp(db), env, "/api/web/lessons?status=READY", { cookie: bot })).json());
    expect(list.lessons.find((l) => l.id === "lr")?.openFlag).toEqual(flag);

    const owner = await ownerCookie(db);
    const decide = await call(fullApp(db), env, "/api/web/review-variants/v1", {
      method: "POST",
      cookie: owner,
      body: { decisionId: uuid(3), action: "REJECT" },
    });
    expect(decide.status).toBe(200);
    const [row] = await db.select().from(reviewFlags);
    expect(row).toMatchObject({ targetKind: "VARIANT", targetId: "v1", lessonId: "lr", resolvedBy: "web" });
    expect(row?.resolvedAt).not.toBeNull();
    // A decided variant cannot get a new flag.
    const again = await call(fullApp(db), env, "/api/web/review-variants/v1/flag", {
      method: "POST",
      cookie: bot,
      body: { category: "UNSURE", note: "x" },
    });
    expect(again.status).toBe(409);
    expect(await again.json()).toMatchObject({ code: "NOT_PENDING" });
  });

  it("a bot variant decide saves a VARIANT_APPROVE action", async () => {
    await seedVariant(db, "lr");
    const bot = await botLogin(fullApp(db), env);
    const res = await call(fullApp(db), env, "/api/web/review-variants/v1", {
      method: "POST",
      cookie: bot,
      body: { decisionId: uuid(4), action: "APPROVE" },
    });
    expect(res.status).toBe(200);
    const actions = await db.select().from(botActions);
    expect(actions).toEqual([expect.objectContaining({ kind: "VARIANT_APPROVE", lessonId: "lr", targetId: "v1", decisionId: uuid(4) })]);
    // A second decide on the same variant changes nothing and adds no action.
    const again = await call(fullApp(db), env, "/api/web/review-variants/v1", {
      method: "POST",
      cookie: bot,
      body: { decisionId: uuid(5), action: "REJECT" },
    });
    expect(await again.json()).toMatchObject({ applied: false });
    expect(await db.select().from(botActions)).toHaveLength(1);
  });
});
