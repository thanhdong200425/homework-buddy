import { eq } from "drizzle-orm";
import { BOT_LOGIN_FAILS_KEY } from "../../src/worker/auth/routes";
import type { Db } from "../../src/worker/db/client";
import { webSessions } from "../../src/worker/db/schema";
import { freshDb } from "../core/rows";
import { fakeEnv } from "../helpers/fakes";
import { BOT_EMAIL, BOT_PASSWORD, botEnv, botLogin, call, cookieOf, fullApp, type TestEnv } from "./support";

let db: Db;
let env: TestEnv;

beforeEach(async () => {
  db = await freshDb();
  env = await botEnv();
  vi.stubGlobal("fetch", vi.fn(async () => {
    throw new Error("network is not allowed in tests");
  }));
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const login = (body: unknown, e: TestEnv = env, headers?: Record<string, string>) =>
  call(fullApp(db), e, "/api/web/auth/password", { method: "POST", body, headers });

describe("POST /api/web/auth/password", () => {
  it("botLoginSetsBotSession", async () => {
    const res = await login({ email: " Grok-Bot@Example.com ", password: BOT_PASSWORD });
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ email: BOT_EMAIL, role: "bot" });
    const cookie = res.headers.get("Set-Cookie")!;
    for (const part of ["Max-Age=604800", "Path=/", "HttpOnly", "Secure", "SameSite=Lax"]) expect(cookie).toContain(part);

    const [row] = await db.select().from(webSessions);
    expect(row).toMatchObject({ email: BOT_EMAIL, role: "bot" });
    expect((row!.expiresAt.getTime() - row!.createdAt.getTime()) / 86_400_000).toBe(7);

    const me = await call(fullApp(db), env, "/api/web/auth/me", { cookie: cookieOf(res) });
    expect(await me.json()).toEqual({ email: BOT_EMAIL, role: "bot" });
  });

  it("wrongPasswordIs401AndCounts", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const res = await login({ email: BOT_EMAIL, password: "wrong-password" });
    expect(res.status).toBe(401);
    expect(await res.json()).toMatchObject({ code: "UNAUTHENTICATED" });
    expect(res.headers.get("Set-Cookie")).toBeNull();
    expect(env.HB_KV.data.get(BOT_LOGIN_FAILS_KEY)).toBe("1");
    expect(env.HB_KV.ttl.get(BOT_LOGIN_FAILS_KEY)).toBe(900);

    // A wrong email gets the same answer and counts too.
    const other = await login({ email: "someone@example.com", password: BOT_PASSWORD });
    expect(other.status).toBe(401);
    expect(await other.json()).toMatchObject({ code: "UNAUTHENTICATED", message: "Wrong email or password" });
    expect(env.HB_KV.data.get(BOT_LOGIN_FAILS_KEY)).toBe("2");
    expect(await db.select().from(webSessions)).toHaveLength(0);
    // Logs hold only the event name and the count, never the password.
    expect(JSON.stringify(warn.mock.calls)).not.toContain("wrong-password");
    expect(warn).toHaveBeenCalledWith("bot_login_fail", 2);
  });

  it("sixthTryIsLockedEvenWithRightPassword", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    for (let i = 0; i < 5; i++) expect((await login({ email: BOT_EMAIL, password: `wrong-${i}` })).status).toBe(401);
    const res = await login({ email: BOT_EMAIL, password: BOT_PASSWORD });
    expect(res.status).toBe(429);
    expect(await res.json()).toMatchObject({ code: "RATE_LIMITED" });
    expect(await db.select().from(webSessions)).toHaveLength(0);
  });

  it("a right login clears the counter", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    await login({ email: BOT_EMAIL, password: "wrong" });
    expect((await login({ email: BOT_EMAIL, password: BOT_PASSWORD })).status).toBe(200);
    expect(env.HB_KV.data.has(BOT_LOGIN_FAILS_KEY)).toBe(false);
  });

  it("passwordLoginIs404WhenBotIsOff", async () => {
    expect((await login({ email: BOT_EMAIL, password: BOT_PASSWORD }, fakeEnv())).status).toBe(404);
    expect((await login({ email: BOT_EMAIL, password: BOT_PASSWORD }, fakeEnv({ BOT_EMAIL }))).status).toBe(404);
  });

  it("passwordLoginNeedsCsrf", async () => {
    const noHeader = await login({ email: BOT_EMAIL, password: BOT_PASSWORD }, env, { "X-HB": "" });
    expect(noHeader.status).toBe(403);
    const otherOrigin = await login({ email: BOT_EMAIL, password: BOT_PASSWORD }, env, { Origin: "https://evil.example.com" });
    expect(otherOrigin.status).toBe(403);
    expect(await db.select().from(webSessions)).toHaveLength(0);
  });

  it("a bad body is 400 and does not count", async () => {
    const res = await login({ email: BOT_EMAIL });
    expect(res.status).toBe(400);
    expect(env.HB_KV.data.has(BOT_LOGIN_FAILS_KEY)).toBe(false);
  });

  it("a bot session stops working when the bot is off or BOT_EMAIL changes", async () => {
    const cookie = await botLogin(fullApp(db), env);
    expect((await call(fullApp(db), env, "/api/web/lessons", { cookie })).status).toBe(200);
    expect((await call(fullApp(db), fakeEnv(), "/api/web/lessons", { cookie })).status).toBe(401);
    const moved = await botEnv({ BOT_EMAIL: "new-bot@example.com" });
    expect((await call(fullApp(db), moved, "/api/web/auth/me", { cookie })).status).toBe(401);
    // The row is still there: turning the bot on again brings the session back.
    expect(await db.select().from(webSessions).where(eq(webSessions.role, "bot"))).toHaveLength(1);
    expect((await call(fullApp(db), env, "/api/web/auth/me", { cookie })).status).toBe(200);
  });
});
