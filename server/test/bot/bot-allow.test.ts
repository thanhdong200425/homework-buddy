import { eq } from "drizzle-orm";
import { LessonDetail, LessonList } from "../../src/shared/web-api";
import { botMayCall } from "../../src/worker/auth/middleware";
import type { Db } from "../../src/worker/db/client";
import { lessons } from "../../src/worker/db/schema";
import { photoKey } from "../../src/worker/photos";
import { setNotifyDbForTest } from "../../src/worker/notify/telegram";
import { freshDb } from "../core/rows";
import { botEnv, botLogin, call, fullApp, ownerCookie, sameItems, seedLesson, stubFetch, type TestEnv } from "./support";

let db: Db;
let env: TestEnv;

beforeEach(async () => {
  db = await freshDb();
  env = await botEnv();
  setNotifyDbForTest(() => ({ db, close: async () => {} }));
  stubFetch();
  await seedLesson(db, "l1", { items: 3 });
  await env.PHOTOS.put(photoKey("l1-page1"), new Uint8Array([1, 2, 3]));
  await env.PHOTOS.put(photoKey("homework-photo"), new Uint8Array([4, 5, 6]));
});
afterEach(() => {
  setNotifyDbForTest(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;

describe("bot route allow list", () => {
  it("botCanListAndApproveLessons", async () => {
    const app = fullApp(db);
    const cookie = await botLogin(app, env);
    const list = LessonList.parse(await (await call(app, env, "/api/web/lessons?status=PENDING_REVIEW", { cookie })).json());
    expect(list.lessons.map((l) => l.id)).toEqual(["l1"]);
    const detail = LessonDetail.parse(await (await call(app, env, "/api/web/lessons/l1", { cookie })).json());
    expect(detail.draft?.items).toHaveLength(3);

    const photo = await call(app, env, detail.pages[0]!.url, { cookie });
    expect(photo.status).toBe(200);

    const approve = await call(app, env, "/api/web/lessons/l1/approve", {
      method: "POST",
      cookie,
      body: { decisionId: uuid(1), title: "Bài 12: Phép cộng", subject: "TOAN", items: sameItems(3) },
    });
    expect(approve.status).toBe(200);
    const [row] = await db.select({ status: lessons.status, decidedBy: lessons.decidedBy }).from(lessons).where(eq(lessons.id, "l1"));
    expect(row).toEqual({ status: "READY", decidedBy: "web-bot" });
  });

  it("botGets403OnSettingsPinDevicesHelpRewardsSimilarGenerateReview", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    const app = fullApp(db);
    const cookie = await botLogin(app, env);
    const denied: [string, string][] = [
      ["GET", "/api/web/overview"],
      ["GET", "/api/web/kids/p1/sessions"],
      ["GET", "/api/web/kids/p1/stats"],
      ["GET", "/api/web/kids/p1/review-queue"],
      ["GET", "/api/web/kids/p1/rewards"],
      ["POST", "/api/web/rewards"],
      ["GET", "/api/web/check-sessions/s1"],
      ["GET", "/api/web/review-sessions/r1"],
      ["GET", "/api/web/ai-usage"],
      ["GET", "/api/web/app-events"],
      ["GET", "/api/web/help"],
      ["GET", "/api/web/help/h1"],
      ["POST", "/api/web/help/h1/correct"],
      ["GET", "/api/web/profiles"],
      ["PATCH", "/api/web/profiles/p1"],
      ["PUT", "/api/web/pin"],
      ["GET", "/api/web/devices"],
      ["POST", "/api/web/devices/x/revoke"],
      ["POST", "/api/web/lessons/l1/similar"],
      ["POST", "/api/web/lessons/l1/generate-review"],
      ["POST", "/api/web/lessons/l1/review-items/i1"],
      ["GET", "/api/web/unknown-new-route"],
    ];
    for (const [method, path] of denied) {
      const res = await call(app, env, path, { method, cookie, body: method === "GET" ? undefined : {} });
      expect([method, path, res.status]).toEqual([method, path, 403]);
      expect(await res.json()).toMatchObject({ code: "FORBIDDEN" });
    }
  });

  it("the bot sees lesson page photos only, not homework photos", async () => {
    const app = fullApp(db);
    const cookie = await botLogin(app, env);
    expect((await call(app, env, "/api/web/photos/l1-page1", { cookie })).status).toBe(200);
    expect((await call(app, env, "/api/web/photos/homework-photo", { cookie })).status).toBe(403);
    const owner = await ownerCookie(db);
    expect((await call(app, env, "/api/web/photos/homework-photo", { cookie: owner })).status).toBe(200);
  });

  it("ownerIsNotLimited", async () => {
    const app = fullApp(db);
    const cookie = await ownerCookie(db);
    for (const path of ["/api/web/overview", "/api/web/profiles", "/api/web/devices", "/api/web/help", "/api/web/ai-usage"]) {
      expect([path, (await call(app, env, path, { cookie })).status]).toEqual([path, 200]);
    }
    const pin = await call(app, env, "/api/web/pin", { method: "PUT", cookie, body: {} });
    expect(pin.status).toBe(400); // passed the allow list, then the body check
  });

  it("botMayCall matches only the allowed method and path", () => {
    expect(botMayCall("GET", "/api/web/lessons")).toBe(true);
    expect(botMayCall("POST", "/api/web/lessons")).toBe(false);
    expect(botMayCall("GET", "/api/web/lessons/l1/extra")).toBe(false);
    expect(botMayCall("POST", "/api/web/review-variants/v1")).toBe(true);
    expect(botMayCall("POST", "/api/web/review-variants/v1/flag")).toBe(true);
    expect(botMayCall("POST", "/api/web/review-variants/v1/other")).toBe(false);
    expect(botMayCall("DELETE", "/api/web/lessons/l1")).toBe(false);
  });
});
