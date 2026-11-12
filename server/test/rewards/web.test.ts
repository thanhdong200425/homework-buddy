// Web routes for rewards (CONTRACT.md §15): GET /kids/:id/rewards, POST /rewards, PATCH and DELETE /rewards/:id.
import { Hono } from "hono";
import { asc, eq } from "drizzle-orm";
import { ErrorBody } from "../../src/shared/api";
import { KidRewards, RewardDto } from "../../src/shared/web-api";
import { sha256Hex } from "../../src/worker/auth/crypto";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import type { AppEnv } from "../../src/worker/env";
import { buildApp } from "../../src/worker/index";
import { rewardWebRoutes } from "../../src/worker/rewards/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { INSTALL, jsonInit, NOW, resetDb } from "../sync/support";

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;

let db: Db;
let env: ReturnType<typeof fakeEnv>;
let now: Date;

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  now = NOW;
  await db.insert(s.profiles).values([
    { id: "p1", nickname: "Bin", grade: 2, srcInstall: INSTALL, srcSeq: 1 },
    { id: "p2", nickname: "Na", grade: 4, srcInstall: INSTALL, srcSeq: 1 },
  ]);
});

function app() {
  return mountForTest(rewardWebRoutes, "/api/web", { db, session: { email: "owner@example.com" }, now: () => now });
}

const call = (method: string, path: string, body?: unknown) =>
  app().request(path, body === undefined ? { method } : jsonInit(method, body), env, fakeCtx().ctx);

const create = (n: number, over: Record<string, unknown> = {}) =>
  call("POST", "/api/web/rewards", { id: uuid(n), profileId: "p1", emoji: "🍦", title: "Ăn kem", streakDays: 3, ...over });

const rows = () => db.select().from(s.rewards).orderBy(asc(s.rewards.createdAt), asc(s.rewards.id));

describe("POST /api/web/rewards", () => {
  it("saves the reward (emoji and title trimmed) and answers the RewardDto", async () => {
    const res = await create(1, { emoji: " 🍦 ", title: "  Ăn kem  " });
    expect(res.status).toBe(200);
    expect(RewardDto.parse(await res.json())).toEqual({
      id: uuid(1),
      profileId: "p1",
      emoji: "🍦",
      title: "Ăn kem",
      streakDays: 3,
      createdAt: NOW.toISOString(),
      updatedAt: NOW.toISOString(),
    });
    const [row] = await rows();
    expect(row).toMatchObject({ emoji: "🍦", title: "Ăn kem", streakDays: 3, archivedAt: null });
  });

  it("the same id twice (a retry): one row, and the second answer is the saved row", async () => {
    const first = RewardDto.parse(await (await create(2)).json());
    now = new Date(NOW.getTime() + 60_000);
    const again = await create(2, { title: "Khác" });
    expect(again.status).toBe(200);
    expect(RewardDto.parse(await again.json())).toEqual(first);
    expect(await rows()).toHaveLength(1);
  });

  it("two rewards with the same streakDays for one child are fine", async () => {
    await create(3);
    await create(4, { emoji: "🧸", title: "Gấu bông" });
    expect((await rows()).map((r) => r.title)).toEqual(["Ăn kem", "Gấu bông"]);
  });

  it("400 INVALID_BODY: a blank title or emoji, streakDays 0 or 101, a too long emoji or title, a bad id", async () => {
    const bad: Record<string, unknown>[] = [
      { title: "   " },
      { emoji: "  " },
      { streakDays: 0 },
      { streakDays: 101 },
      { streakDays: 2.5 },
      { emoji: "🍦".repeat(17) }, // zod counts code points: 17 > 16
      { title: "x".repeat(61) },
      { id: "not-a-uuid" },
      { profileId: "" },
    ];
    for (const over of bad) {
      const res = await create(5, over);
      expect(res.status, JSON.stringify(over)).toBe(400);
      expect(ErrorBody.parse(await res.json()).code).toBe("INVALID_BODY");
    }
    const notJson = await app().request("/api/web/rewards", { method: "POST", headers: { "content-length": "4" }, body: "nope" }, env);
    expect(notJson.status).toBe(400);
    expect(await rows()).toEqual([]);
  });

  it("404 for an unknown profile", async () => {
    const res = await create(6, { profileId: "nope" });
    expect(res.status).toBe(404);
    expect(ErrorBody.parse(await res.json()).code).toBe("NOT_FOUND");
    expect(await rows()).toEqual([]);
  });
});

describe("PATCH /api/web/rewards/:id", () => {
  it("changes emoji, title and streakDays (trimmed) and sets updated_at", async () => {
    await create(10);
    now = new Date(NOW.getTime() + 60_000);
    const res = await call("PATCH", `/api/web/rewards/${uuid(10)}`, { emoji: "🍕", title: " Ăn pizza ", streakDays: 5 });
    expect(res.status).toBe(200);
    expect(RewardDto.parse(await res.json())).toEqual({
      id: uuid(10),
      profileId: "p1",
      emoji: "🍕",
      title: "Ăn pizza",
      streakDays: 5,
      createdAt: NOW.toISOString(),
      updatedAt: now.toISOString(),
    });
  });

  it("400 for a bad body; 404 for an unknown id, an id that is not a UUID, or an archived reward", async () => {
    await create(11);
    const body = { emoji: "🍕", title: "Ăn pizza", streakDays: 5 };
    expect((await call("PATCH", `/api/web/rewards/${uuid(11)}`, { ...body, title: " " })).status).toBe(400);
    expect((await call("PATCH", `/api/web/rewards/${uuid(11)}`, { ...body, streakDays: 101 })).status).toBe(400);
    expect((await call("PATCH", `/api/web/rewards/${uuid(99)}`, body)).status).toBe(404);
    expect((await call("PATCH", "/api/web/rewards/abc", body)).status).toBe(404);
    await call("DELETE", `/api/web/rewards/${uuid(11)}`);
    expect((await call("PATCH", `/api/web/rewards/${uuid(11)}`, body)).status).toBe(404);
    expect((await rows())[0]).toMatchObject({ title: "Ăn kem", streakDays: 3 });
  });
});

describe("DELETE /api/web/rewards/:id", () => {
  it("sets archived_at (204); deleting again is still 204 and keeps the first time; unknown id is 404", async () => {
    await create(20);
    expect((await call("DELETE", `/api/web/rewards/${uuid(20)}`)).status).toBe(204);
    now = new Date(NOW.getTime() + 60_000);
    expect((await call("DELETE", `/api/web/rewards/${uuid(20)}`)).status).toBe(204);
    const [row] = await rows();
    expect(row?.archivedAt?.toISOString()).toBe(NOW.toISOString());
    expect((await call("DELETE", `/api/web/rewards/${uuid(98)}`)).status).toBe(404);
    expect((await call("DELETE", "/api/web/rewards/abc")).status).toBe(404);
  });
});

describe("GET /api/web/kids/:profileId/rewards", () => {
  it("active rewards oldest first, every grant (used or not, also of archived rewards) newest first", async () => {
    await create(30, { title: "Ăn kem" });
    now = new Date(NOW.getTime() + 1000);
    await create(31, { emoji: "🎮", title: "Chơi game", streakDays: 5 });
    now = new Date(NOW.getTime() + 2000);
    await create(32, { emoji: "📺", title: "Xem phim" });
    await create(33, { profileId: "p2", emoji: "📚", title: "Truyện" }); // another child
    await call("DELETE", `/api/web/rewards/${uuid(32)}`);

    const grant = (id: number, rewardId: number, earnedAt: string, usedAt: string | null) => ({
      id: uuid(id),
      rewardId: uuid(rewardId),
      profileId: "p1",
      runStart: "2026-11-09",
      earnedOn: "2026-11-11",
      emoji: "🍦",
      title: "Ăn kem (cũ)",
      streakDays: 3,
      earnedAt: new Date(earnedAt),
      usedAt: usedAt === null ? null : new Date(usedAt),
    });
    await db.insert(s.rewardGrants).values([
      grant(40, 30, "2026-11-11T03:00:00Z", "2026-11-11T10:00:00Z"),
      { ...grant(41, 32, "2026-11-12T03:00:00Z", null), runStart: "2026-11-12" },
    ]);

    const res = await call("GET", "/api/web/kids/p1/rewards");
    expect(res.status).toBe(200);
    const answer = KidRewards.parse(await res.json());
    expect(answer.rewards.map((r) => [r.id, r.title])).toEqual([
      [uuid(30), "Ăn kem"],
      [uuid(31), "Chơi game"],
    ]);
    expect(answer.grants).toEqual([
      {
        id: uuid(41),
        rewardId: uuid(32),
        emoji: "🍦",
        title: "Ăn kem (cũ)",
        streakDays: 3,
        runStart: "2026-11-12",
        earnedOn: "2026-11-11",
        earnedAt: "2026-11-12T03:00:00.000Z",
        usedAt: null,
      },
      {
        id: uuid(40),
        rewardId: uuid(30),
        emoji: "🍦",
        title: "Ăn kem (cũ)",
        streakDays: 3,
        runStart: "2026-11-09",
        earnedOn: "2026-11-11",
        earnedAt: "2026-11-11T03:00:00.000Z",
        usedAt: "2026-11-11T10:00:00.000Z",
      },
    ]);
    const p2 = KidRewards.parse(await (await call("GET", "/api/web/kids/p2/rewards")).json());
    expect(p2).toMatchObject({ rewards: [{ id: uuid(33) }], grants: [] });
  });

  it("404 for an unknown profile", async () => {
    const res = await call("GET", "/api/web/kids/nope/rewards");
    expect(res.status).toBe(404);
  });
});

describe("mounted in index.ts behind the web session and the CSRF check", () => {
  const SID = "test-session-id";
  const ORIGIN = "https://hb.example.workers.dev";

  function fullApp() {
    const outer = new Hono<AppEnv>();
    outer.use("*", async (c, next) => {
      c.set("db", db);
      c.set("closeDb", async () => {});
      c.set("now", () => NOW);
      await next();
    });
    outer.route("/", buildApp());
    return outer;
  }

  beforeEach(async () => {
    await db.insert(s.webSessions).values({ idHash: await sha256Hex(SID), email: "owner@example.com", expiresAt: new Date(NOW.getTime() + 86_400_000) });
  });

  it("GET with a session works; a write without X-HB is 403; with X-HB and Origin it works", async () => {
    const cookie = { Cookie: `hb_session=${SID}` };
    const get = await fullApp().request("/api/web/kids/p1/rewards", { headers: cookie }, env, fakeCtx().ctx);
    expect(get.status).toBe(200);
    expect(KidRewards.parse(await get.json())).toEqual({ rewards: [], grants: [] });

    const body = { id: uuid(50), profileId: "p1", emoji: "🎁", title: "Quà", streakDays: 1 };
    const noCsrf = await fullApp().request("/api/web/rewards", jsonInit("POST", body, cookie), env, fakeCtx().ctx);
    expect(noCsrf.status).toBe(403);
    const ok = await fullApp().request("/api/web/rewards", jsonInit("POST", body, { ...cookie, "X-HB": "1", Origin: ORIGIN }), env, fakeCtx().ctx);
    expect(ok.status).toBe(200);
    const del = await fullApp().request(`/api/web/rewards/${uuid(50)}`, { method: "DELETE", headers: cookie }, env, fakeCtx().ctx);
    expect(del.status).toBe(403);
    const [row] = await db.select().from(s.rewards).where(eq(s.rewards.id, uuid(50)));
    expect(row?.archivedAt).toBeNull();
  });
});
