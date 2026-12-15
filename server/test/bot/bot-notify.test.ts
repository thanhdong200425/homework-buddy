import { eq } from "drizzle-orm";
import { BOT_PING_AT, BOT_PING_MISSED, PING_EVERY_MS, pingBot, pingBody, retryMissedPing } from "../../src/worker/bot/ping";
import { queueStaleLessons, runStaleCron, STALE_DAY_KEY, waitedSince } from "../../src/worker/bot/stale";
import type { Db } from "../../src/worker/db/client";
import { lessons, notifications } from "../../src/worker/db/schema";
import { setNotifyDbForTest } from "../../src/worker/notify/telegram";
import { syncRoutes } from "../../src/worker/sync/routes";
import { depsFor, freshDb, throwingDb } from "../core/rows";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { jsonInit, pushBody, room, U } from "../sync/support";
import { botEnv, botLogin, call, DEVICE, fullApp, NOW, ORIGIN, seedLesson, stubFetch, type TestEnv, WEBHOOK_URL } from "./support";

let db: Db;
let fetchStub: ReturnType<typeof stubFetch>;
let webhookStatus: number;

beforeEach(async () => {
  db = await freshDb();
  setNotifyDbForTest(() => ({ db, close: async () => {} }));
  webhookStatus = 200;
  fetchStub = stubFetch(() => webhookStatus);
});
afterEach(() => {
  setNotifyDbForTest(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const withHook = (over = {}) => botEnv({ GROK_ROUTINE_WEBHOOK_URL: WEBHOOK_URL, GROK_ROUTINE_WEBHOOK_TOKEN: "test-hook-token", ...over });

/** Pushes profile p1 and one lesson through the real push route. */
async function pushLesson(env: TestEnv, id: string, extracted: 0 | 1) {
  await seedLesson(db, "seed"); // device + profile rows
  const app = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
  const { ctx, drain } = fakeCtx();
  const body = pushBody([U("profiles", room.profile("p1"), 1), U("lessons", room.lesson(id, "p1", { extracted, subject: "TOAN" }), 2)]);
  const res = await app.request("/api/device/sync/push", jsonInit("POST", body), env, ctx);
  expect(res.status).toBe(200);
  await drain();
}

const kindsOf = async () => (await db.select({ kind: notifications.kind, targetId: notifications.targetId }).from(notifications)).map((n) => `${n.kind}:${n.targetId}`);

describe("Telegram when the bot is on", () => {
  it("noLessonReviewMessageWhenBotOn", async () => {
    const env = await withHook();
    await pushLesson(env, "lp", 1);
    expect(await kindsOf()).toEqual([]);
    expect(fetchStub.telegramTexts()).toEqual([]);
    const hooks = fetchStub.webhookCalls();
    expect(hooks).toHaveLength(1);
    expect(JSON.parse(hooks[0]!.init.body as string)).toEqual({ reason: "LESSON", link: `${ORIGIN}/lessons?status=PENDING_REVIEW` });
  });

  it("lessonReviewMessageWhenBotOff", async () => {
    const env = fakeEnv({ GROK_ROUTINE_WEBHOOK_URL: WEBHOOK_URL });
    await pushLesson(env, "lp", 1);
    expect(await kindsOf()).toEqual(["LESSON_REVIEW:lp"]);
    expect(fetchStub.webhookCalls()).toHaveLength(0);
  });

  it("unreadMessageAlwaysSent", async () => {
    const env = await withHook();
    await pushLesson(env, "lu", 0);
    expect(await kindsOf()).toEqual(["LESSON_UNREAD:lu"]);
    expect(fetchStub.telegramTexts()).toHaveLength(1);
    expect(fetchStub.webhookCalls()).toHaveLength(0);
  });
});

describe("stale check", () => {
  // postgres.js (production) refuses a JS Date in a raw sql fragment; PGlite accepts it. So check
  // the SQL itself: every parameter must already be a string (2026-12-15 production bug).
  it("staleQueryHasNoDateParams", async () => {
    const db = await freshDb();
    const query = db.select({ id: lessons.id }).from(lessons).where(waitedSince(new Date(NOW)));
    const { sql, params } = query.toSQL();
    expect(sql).toContain('"submitted_at"');
    expect(params.length).toBeGreaterThan(0);
    for (const p of params) expect(p).not.toBeInstanceOf(Date);
  });

  /** 2026-11-12 20:05 Vietnam time. */
  const AT_20 = new Date("2026-11-12T13:05:00Z");
  const old = new Date(AT_20.getTime() - 25 * 3_600_000);

  async function seedStale() {
    await seedLesson(db, "old", { submittedAt: old });
    await seedLesson(db, "flagged", { submittedAt: old });
    await seedLesson(db, "fresh", { submittedAt: new Date(AT_20.getTime() - 2 * 3_600_000) });
    await seedLesson(db, "unread", { submittedAt: old, extracted: false });
    await seedLesson(db, "done", { submittedAt: old, status: "READY" });
  }

  it("staleCheckQueuesOncePerLesson", async () => {
    const env = await botEnv();
    await seedStale();
    const app = fullApp(db, () => AT_20);
    const cookie = await botLogin(app, env);
    expect((await call(app, env, "/api/web/lessons/flagged/flag", { method: "POST", cookie, body: { category: "UNSURE", note: "?" } })).status).toBe(201);

    const { deps, drain } = depsFor(db, env, () => AT_20);
    expect(await queueStaleLessons(deps)).toBe(1);
    expect(await queueStaleLessons(deps)).toBe(0);
    await drain();
    const rows = await db.select().from(notifications).where(eq(notifications.kind, "REVIEW_STALE"));
    expect(rows.map((r) => r.targetId)).toEqual(["old"]);
    expect(rows[0]!.text).toBe(`⏰ Có bài chờ duyệt hơn 1 ngày (Toán, "Bài 12: Phép cộng"). Bot chưa chạy?\nMở: ${ORIGIN}/lessons/old`);
    expect(rows[0]!.sentAt).not.toBeNull();
    // Approved later: no new message for it, and nothing else waits.
    await db.update(lessons).set({ status: "READY" }).where(eq(lessons.id, "old"));
    expect(await queueStaleLessons(deps)).toBe(0);
  });

  it("staleCheckRunsOncePerDay", async () => {
    const env = await botEnv();
    await seedStale();
    const opened: string[] = [];
    const opener = () => {
      opened.push("open");
      return { db, close: async () => {} };
    };
    const { ctx, drain } = fakeCtx();
    await runStaleCron(env, ctx, opener, new Date("2026-11-12T12:05:00Z")); // 19:05 VN: not the hour
    expect(opened).toHaveLength(0);
    await runStaleCron(env, ctx, opener, AT_20);
    await drain();
    expect(opened).toHaveLength(1);
    expect(env.HB_KV.data.get(STALE_DAY_KEY)).toBe("2026-11-12");
    expect(await db.select().from(notifications).where(eq(notifications.kind, "REVIEW_STALE"))).toHaveLength(2); // old + flagged
    await runStaleCron(env, ctx, opener, new Date("2026-11-12T13:50:00Z")); // 20:50 VN, same day
    expect(opened).toHaveLength(1);
    // Bot off: never opens Postgres.
    await runStaleCron(fakeEnv(), ctx, () => ({ db: throwingDb(), close: async () => {} }), new Date("2026-11-13T13:05:00Z"));
  });
});

describe("webhook ping", () => {
  const T0 = new Date("2026-11-12T03:00:00Z");
  const after = (ms: number) => new Date(T0.getTime() + ms);

  it("pingBotThrottlesTo10Min", async () => {
    const env = await withHook();
    await pingBot(env, "LESSON", T0);
    await pingBot(env, "LESSON", after(5 * 60_000));
    expect(fetchStub.webhookCalls()).toHaveLength(1);
    expect(env.HB_KV.data.get(BOT_PING_MISSED)).toBe("LESSON");
    await pingBot(env, "VARIANT", after(PING_EVERY_MS + 1));
    expect(fetchStub.webhookCalls()).toHaveLength(2);
    expect(env.HB_KV.data.get(BOT_PING_AT)).toBe(String(after(PING_EVERY_MS + 1).getTime()));
  });

  it("pingBotBodyHasNoIds", async () => {
    const env = await withHook();
    await seedLesson(db, "secret-lesson-id", { title: "Tên bài bí mật" });
    await pingBot(env, "LESSON", T0);
    const [hook] = fetchStub.webhookCalls();
    expect(hook!.init.method).toBe("POST");
    expect(JSON.parse(hook!.init.body as string)).toEqual({ reason: "LESSON", link: `${ORIGIN}/lessons?status=PENDING_REVIEW` });
    expect(hook!.init.body).not.toContain("secret-lesson-id");
    expect((hook!.init.headers as Record<string, string>).Authorization).toBe("Bearer test-hook-token");
    expect(pingBody(env, "VARIANT")).toEqual({ reason: "VARIANT", link: `${ORIGIN}/lessons?status=READY` });

    const noToken = await withHook({ GROK_ROUTINE_WEBHOOK_TOKEN: "" });
    await pingBot(noToken, "LESSON", T0);
    expect((fetchStub.webhookCalls()[1]!.init.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it("no ping without a webhook URL or with the bot off", async () => {
    await pingBot(await botEnv(), "LESSON", T0);
    await pingBot(fakeEnv({ GROK_ROUTINE_WEBHOOK_URL: WEBHOOK_URL }), "LESSON", T0);
    expect(fetchStub.webhookCalls()).toHaveLength(0);
  });

  it("skippedPingIsSentByNextCron", async () => {
    const env = await withHook();
    await pingBot(env, "LESSON", T0);
    await pingBot(env, "VARIANT", after(60_000)); // skipped
    await retryMissedPing(env, after(5 * 60_000)); // too early
    expect(fetchStub.webhookCalls()).toHaveLength(1);
    await retryMissedPing(env, after(15 * 60_000));
    const hooks = fetchStub.webhookCalls();
    expect(hooks).toHaveLength(2);
    expect(JSON.parse(hooks[1]!.init.body as string)).toMatchObject({ reason: "VARIANT" });
    expect(env.HB_KV.data.has(BOT_PING_MISSED)).toBe(false);
  });

  it("failedPingIsRetriedByCron", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    const env = await withHook();
    webhookStatus = 500;
    await pingBot(env, "LESSON", T0);
    expect(env.HB_KV.data.get(BOT_PING_MISSED)).toBe("LESSON");
    webhookStatus = 200;
    await retryMissedPing(env, after(15 * 60_000));
    expect(fetchStub.webhookCalls()).toHaveLength(2);
    expect(env.HB_KV.data.has(BOT_PING_MISSED)).toBe(false);
  });

  it("cronWithoutMissedFlagSendsNothing", async () => {
    const env = await withHook();
    await retryMissedPing(env, T0);
    await retryMissedPing(fakeEnv(), T0);
    expect(fetchStub.webhookCalls()).toHaveLength(0);
    expect(env.HB_KV.data.size).toBe(0);
  });
});
