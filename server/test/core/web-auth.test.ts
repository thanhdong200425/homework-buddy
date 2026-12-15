import { Hono } from "hono";
import { SignJWT, createLocalJWKSet, exportJWK, generateKeyPair, type CryptoKey, type JWTVerifyGetKey } from "jose";
import { sha256Hex } from "../../src/worker/auth/crypto";
import { requireWebSession } from "../../src/worker/auth/middleware";
import { createAuthRoutes } from "../../src/worker/auth/routes";
import type { Db } from "../../src/worker/db/client";
import { webSessions } from "../../src/worker/db/schema";
import type { AppEnv, Env } from "../../src/worker/env";
import { fakeEnv, mountForTest } from "../helpers/fakes";
import { freshDb } from "./rows";

const CLIENT_ID = "test-client-id.apps.googleusercontent.com";
const ORIGIN = "https://hb.example.workers.dev";
const WRITE = { "X-HB": "1", Origin: ORIGIN, "Content-Type": "application/json" };

let privateKey: CryptoKey;
let keys: JWTVerifyGetKey;

beforeAll(async () => {
  const pair = await generateKeyPair("RS256");
  privateKey = pair.privateKey;
  const jwk = { ...(await exportJWK(pair.publicKey)), kid: "test-key", alg: "RS256", use: "sig" };
  keys = createLocalJWKSet({ keys: [jwk] });
});

// No real network: any fetch (for example the Google JWKS) fails the test.
beforeEach(() => {
  vi.stubGlobal("fetch", vi.fn(async () => {
    throw new Error("network is not allowed in tests");
  }));
});
afterEach(() => vi.unstubAllGlobals());

async function googleToken(claims: Record<string, unknown> = {}, o: { aud?: string; iss?: string } = {}) {
  return new SignJWT({ email: "Owner@Example.com", email_verified: true, ...claims })
    .setProtectedHeader({ alg: "RS256", kid: "test-key" })
    .setIssuer(o.iss ?? "https://accounts.google.com")
    .setAudience(o.aud ?? CLIENT_ID)
    .setSubject("1234567890")
    .setIssuedAt()
    .setExpirationTime("1h")
    .sign(privateKey);
}

function authApp(db: Db, now: () => Date = () => new Date()) {
  return mountForTest(createAuthRoutes(keys), "/api/web/auth", { db, now });
}

async function login(db: Db, env: Env = fakeEnv(), credential?: string) {
  const res = await authApp(db).request(
    "/api/web/auth/google",
    { method: "POST", headers: { ...WRITE, Origin: originOf(env) }, body: JSON.stringify({ credential: credential ?? (await googleToken()) }) },
    env,
  );
  return res;
}

const originOf = (env: Env) => new URL(env.PUBLIC_ORIGIN).origin;

function cookieOf(res: Response): string {
  const match = /hb_session=([^;]+)/.exec(res.headers.get("Set-Cookie") ?? "");
  if (!match) throw new Error("no session cookie");
  return match[1]!;
}

describe("POST /api/web/auth/google", () => {
  let db: Db;
  beforeEach(async () => {
    db = await freshDb();
  });

  it("logs in the allowed email and sets the session cookie", async () => {
    const res = await login(db);
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ email: "owner@example.com", role: "owner" });
    const cookie = res.headers.get("Set-Cookie")!;
    expect(cookie).toMatch(/^hb_session=[A-Za-z0-9_-]{43};/);
    for (const part of ["Max-Age=2592000", "Path=/", "HttpOnly", "Secure", "SameSite=Lax"]) {
      expect(cookie).toContain(part);
    }
  });

  it("stores only the SHA-256 of the session id", async () => {
    const res = await login(db);
    const id = cookieOf(res);
    const rows = await db.select().from(webSessions);
    expect(rows).toHaveLength(1);
    expect(rows[0]!.idHash).toBe(await sha256Hex(id));
    expect(JSON.stringify(rows)).not.toContain(id);
    const days = (rows[0]!.expiresAt.getTime() - rows[0]!.createdAt.getTime()) / 86_400_000;
    expect(days).toBe(30);
  });

  it("drops Secure for a localhost PUBLIC_ORIGIN", async () => {
    const env = fakeEnv({ PUBLIC_ORIGIN: "http://localhost:8787" });
    const res = await login(db, env);
    expect(res.status).toBe(200);
    expect(res.headers.get("Set-Cookie")).not.toContain("Secure");
  });

  it("accepts the issuer without https://", async () => {
    const res = await login(db, fakeEnv(), await googleToken({}, { iss: "accounts.google.com" }));
    expect(res.status).toBe(200);
  });

  it.each([
    ["wrong aud", () => googleToken({}, { aud: "other-client" }), 401, "UNAUTHENTICATED"],
    ["wrong iss", () => googleToken({}, { iss: "https://evil.example.com" }), 401, "UNAUTHENTICATED"],
    ["other email", () => googleToken({ email: "someone@example.com" }), 403, "FORBIDDEN"],
    ["email_verified false", () => googleToken({ email_verified: false }), 403, "FORBIDDEN"],
    ["email_verified missing", () => googleToken({ email_verified: undefined }), 403, "FORBIDDEN"],
    ["not a JWT", async () => "not-a-real-google-token", 401, "UNAUTHENTICATED"],
  ])("rejects %s without a session", async (_name, token, status, code) => {
    const res = await login(db, fakeEnv(), await token());
    expect(res.status).toBe(status);
    expect(await res.json()).toMatchObject({ code });
    expect(res.headers.get("Set-Cookie")).toBeNull();
    expect(await db.select().from(webSessions)).toHaveLength(0);
  });

  it("rejects a token signed by another key", async () => {
    const other = await generateKeyPair("RS256");
    const token = await new SignJWT({ email: "owner@example.com", email_verified: true })
      .setProtectedHeader({ alg: "RS256", kid: "test-key" })
      .setIssuer("https://accounts.google.com")
      .setAudience(CLIENT_ID)
      .setIssuedAt()
      .setExpirationTime("1h")
      .sign(other.privateKey);
    const res = await login(db, fakeEnv(), token);
    expect(res.status).toBe(401);
  });

  it("needs the CSRF header and Origin, and a valid body", async () => {
    const app = authApp(db);
    const body = JSON.stringify({ credential: await googleToken() });
    const noHeader = await app.request("/api/web/auth/google", { method: "POST", headers: { Origin: ORIGIN }, body }, fakeEnv());
    expect(noHeader.status).toBe(403);
    const badBody = await app.request("/api/web/auth/google", { method: "POST", headers: WRITE, body: "{}" }, fakeEnv());
    expect(badBody.status).toBe(400);
    expect(await badBody.json()).toMatchObject({ code: "INVALID_BODY" });
  });
});

describe("GET /config, GET /me, POST /logout", () => {
  let db: Db;
  beforeEach(async () => {
    db = await freshDb();
  });

  it("GET /config answers the Google client id", async () => {
    const res = await authApp(db).request("/api/web/auth/config", {}, fakeEnv());
    expect(await res.json()).toEqual({ googleClientId: CLIENT_ID });
  });

  it("GET /me answers the email with a session and 401 without", async () => {
    const id = cookieOf(await login(db));
    const app = authApp(db);
    const me = await app.request("/api/web/auth/me", { headers: { Cookie: `hb_session=${id}` } }, fakeEnv());
    expect(me.status).toBe(200);
    expect(await me.json()).toEqual({ email: "owner@example.com", role: "owner" });
    const anon = await app.request("/api/web/auth/me", {}, fakeEnv());
    expect(anon.status).toBe(401);
    const unknown = await app.request("/api/web/auth/me", { headers: { Cookie: "hb_session=nope" } }, fakeEnv());
    expect(unknown.status).toBe(401);
  });

  it("POST /logout deletes the session and clears the cookie", async () => {
    const id = cookieOf(await login(db));
    const res = await authApp(db).request(
      "/api/web/auth/logout",
      { method: "POST", headers: { ...WRITE, Cookie: `hb_session=${id}` } },
      fakeEnv(),
    );
    expect(res.status).toBe(204);
    expect(res.headers.get("Set-Cookie")).toMatch(/hb_session=;.*Max-Age=0/);
    expect(await db.select().from(webSessions)).toHaveLength(0);
  });

  it("POST /logout without the CSRF header is 403 and keeps the session", async () => {
    const id = cookieOf(await login(db));
    const res = await authApp(db).request(
      "/api/web/auth/logout",
      { method: "POST", headers: { Origin: ORIGIN, Cookie: `hb_session=${id}` } },
      fakeEnv(),
    );
    expect(res.status).toBe(403);
    expect(await db.select().from(webSessions)).toHaveLength(1);
  });
});

describe("requireWebSession", () => {
  let db: Db;
  let now: Date;
  let id: string;

  function sessionApp() {
    const routes = new Hono<AppEnv>();
    routes.use("*", requireWebSession);
    routes.get("/ping", (c) => c.json(c.get("session")));
    routes.post("/ping", (c) => c.json(c.get("session")));
    return mountForTest(routes, "/api/web", { db, now: () => now });
  }

  beforeEach(async () => {
    db = await freshDb();
    now = new Date();
    id = cookieOf(await login(db));
  });

  it("GET with a valid cookie sets c.var.session", async () => {
    const res = await sessionApp().request("/api/web/ping", { headers: { Cookie: `hb_session=${id}` } }, fakeEnv());
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ email: "owner@example.com", role: "owner" });
  });

  it("no cookie or an unknown cookie is 401", async () => {
    const app = sessionApp();
    expect((await app.request("/api/web/ping", {}, fakeEnv())).status).toBe(401);
    const res = await app.request("/api/web/ping", { headers: { Cookie: "hb_session=unknown" } }, fakeEnv());
    expect(res.status).toBe(401);
    expect(await res.json()).toMatchObject({ code: "UNAUTHENTICATED" });
  });

  it("an expired session is 401", async () => {
    now = new Date(now.getTime() + 31 * 86_400_000);
    const res = await sessionApp().request("/api/web/ping", { headers: { Cookie: `hb_session=${id}` } }, fakeEnv());
    expect(res.status).toBe(401);
  });

  it("POST needs X-HB: 1 and the right Origin", async () => {
    const app = sessionApp();
    const post = (headers: Record<string, string>) =>
      app.request("/api/web/ping", { method: "POST", headers: { Cookie: `hb_session=${id}`, ...headers } }, fakeEnv());

    const ok = await post({ "X-HB": "1", Origin: ORIGIN });
    expect(ok.status).toBe(200);

    const bad: Record<string, string>[] = [
      { Origin: ORIGIN },
      { "X-HB": "0", Origin: ORIGIN },
      { "X-HB": "1" },
      { "X-HB": "1", Origin: "https://evil.example.com" },
      { "X-HB": "1", Origin: "http://localhost:8787" },
    ];
    for (const headers of bad) {
      const res = await post(headers);
      expect(res.status).toBe(403);
      expect(await res.json()).toMatchObject({ code: "FORBIDDEN" });
    }
  });

  it("with a localhost PUBLIC_ORIGIN, Origin http://localhost:8787 is allowed", async () => {
    const env = fakeEnv({ PUBLIC_ORIGIN: "http://localhost:5173" });
    const res = await sessionApp().request(
      "/api/web/ping",
      { method: "POST", headers: { Cookie: `hb_session=${id}`, "X-HB": "1", Origin: "http://localhost:8787" } },
      env,
    );
    expect(res.status).toBe(200);
  });
});
