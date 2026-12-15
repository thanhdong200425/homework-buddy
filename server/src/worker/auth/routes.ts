// OWNER: server-core. Mounted at /api/web/auth (no session needed).
// index.ts skips requireWebSession for these routes, so /me and /logout read the cookie here,
// and the POST routes do the CSRF check themselves.
import { eq, lt } from "drizzle-orm";
import { Hono, type Context } from "hono";
import { deleteCookie, setCookie } from "hono/cookie";
import { createRemoteJWKSet, jwtVerify, type JWTPayload, type JWTVerifyGetKey } from "jose";
import { GoogleLoginRequest, PasswordLoginRequest, type WebRole } from "../../shared/web-api";
import { botEnabled } from "../bot/source";
import { webSessions } from "../db/schema";
import type { AppEnv, Env } from "../env";
import { fail } from "../http/errors";
import { randomToken, sha256Hex } from "./crypto";
import { SESSION_COOKIE, csrfOk, findSession, isLocalOrigin } from "./middleware";
import { checkPassword } from "./password";

const GOOGLE_CERTS_URL = new URL("https://www.googleapis.com/oauth2/v3/certs");
const GOOGLE_ISSUERS = ["accounts.google.com", "https://accounts.google.com"];
const SESSION_DAYS = 30;
/** Grok Bot sessions are shorter than the owner's (CONTRACT.md §21). */
export const BOT_SESSION_DAYS = 7;

/** KV counter of wrong bot sign-ins. 5 wrong tries → locked until the key expires (15 min). */
export const BOT_LOGIN_FAILS_KEY = "bot_login_fails";
export const BOT_MAX_FAILS = 5;
const BOT_LOCK_SECONDS = 15 * 60;

// One remote key set per isolate: jose caches the Google keys inside it.
let googleKeys: JWTVerifyGetKey | null = null;
function defaultGoogleKeys(): JWTVerifyGetKey {
  googleKeys ??= createRemoteJWKSet(GOOGLE_CERTS_URL);
  return googleKeys;
}

/** Why a Google ID token was not accepted. Only for the answer code, never logged with the email. */
type LoginCheck = { ok: true; email: string } | { ok: false; reason: "bad_token" | "not_allowed" };

/**
 * The auth router. `keys` is only for tests (a local key set from `createLocalJWKSet`).
 * Production uses the Google JWKS.
 */
export function createAuthRoutes(keys?: JWTVerifyGetKey) {
  const routes = new Hono<AppEnv>();

  routes.get("/config", (c) => c.json({ googleClientId: c.env.GOOGLE_CLIENT_ID }));

  routes.post("/google", async (c) => {
    if (!csrfOk(c)) return fail(c, "FORBIDDEN", "CSRF check failed");
    const body = GoogleLoginRequest.safeParse(await c.req.json().catch(() => null));
    if (!body.success) return fail(c, "INVALID_BODY", "Expected { credential }");

    const check = await checkGoogleToken(c, body.data.credential, keys ?? defaultGoogleKeys());
    if (!check.ok) {
      console.warn("login_rejected", check.reason);
      return check.reason === "not_allowed"
        ? fail(c, "FORBIDDEN", "This Google account is not allowed")
        : fail(c, "UNAUTHENTICATED", "Google sign-in failed");
    }

    return startSession(c, check.email, "owner", SESSION_DAYS);
  });

  /**
   * Grok Bot sign-in (CONTRACT.md §21): BOT_EMAIL + the password of BOT_PASSWORD_HASH.
   * - 404 when the bot is off. 429 RATE_LIMITED after 5 wrong tries (15 min).
   * - The same 401 for a wrong email and a wrong password. The password is never logged.
   */
  routes.post("/password", async (c) => {
    if (!csrfOk(c)) return fail(c, "FORBIDDEN", "CSRF check failed");
    if (!botEnabled(c.env)) return fail(c, "NOT_FOUND", "No such route");
    const kv = c.env.HB_KV;
    if ((await failCount(kv)) >= BOT_MAX_FAILS) return fail(c, "RATE_LIMITED", "Too many tries, wait 15 minutes");
    const body = PasswordLoginRequest.safeParse(await c.req.json().catch(() => null));
    if (!body.success) return fail(c, "INVALID_BODY", "Expected { email, password }");

    const botEmail = botEmailOf(c.env);
    const emailOk = body.data.email.trim().toLowerCase() === botEmail;
    // Check the password also for a wrong email, so both take the same time.
    const passwordOk = await checkPassword(body.data.password, c.env.BOT_PASSWORD_HASH!);
    if (!emailOk || !passwordOk) {
      const count = await countFail(kv);
      console.warn("bot_login_fail", count);
      return fail(c, "UNAUTHENTICATED", "Wrong email or password");
    }
    await kv.delete(BOT_LOGIN_FAILS_KEY).catch(() => {});
    return startSession(c, botEmail, "bot", BOT_SESSION_DAYS);
  });

  routes.get("/me", async (c) => {
    const session = await findSession(c);
    if (!session) return fail(c, "UNAUTHENTICATED", "Not logged in");
    return c.json({ email: session.email, role: session.role });
  });

  routes.post("/logout", async (c) => {
    if (!csrfOk(c)) return fail(c, "FORBIDDEN", "CSRF check failed");
    const session = await findSession(c);
    if (session) await c.get("db").delete(webSessions).where(eq(webSessions.idHash, session.idHash));
    deleteCookie(c, SESSION_COOKIE, { path: "/", httpOnly: true, secure: !isLocalOrigin(c.env), sameSite: "Lax" });
    return c.body(null, 204);
  });

  return routes;
}

export const authRoutes = createAuthRoutes();

/**
 * Inserts a web_sessions row (only the SHA-256 of the id) and sets the cookie. Answers Me.
 * Also deletes expired sessions, so the table stays small.
 */
async function startSession(c: Context<AppEnv>, email: string, role: WebRole, days: number) {
  const seconds = days * 24 * 60 * 60;
  const now = c.get("now")();
  const id = randomToken();
  const db = c.get("db");
  await db.delete(webSessions).where(lt(webSessions.expiresAt, now));
  await db.insert(webSessions).values({
    idHash: await sha256Hex(id),
    email,
    role,
    createdAt: now,
    lastSeenAt: now,
    expiresAt: new Date(now.getTime() + seconds * 1000),
  });
  setCookie(c, SESSION_COOKIE, id, {
    httpOnly: true,
    secure: !isLocalOrigin(c.env),
    sameSite: "Lax",
    path: "/",
    maxAge: seconds,
  });
  return c.json({ email, role });
}

function botEmailOf(env: Env): string {
  return (env.BOT_EMAIL ?? "").trim().toLowerCase();
}

/** Wrong bot sign-ins in the last 15 minutes. A KV error counts as 0 (the hash check still runs). */
async function failCount(kv: KVNamespace): Promise<number> {
  const raw = await kv.get(BOT_LOGIN_FAILS_KEY).catch(() => null);
  const n = raw === null ? 0 : Number(raw);
  return Number.isInteger(n) && n > 0 ? n : 0;
}

/**
 * +1 wrong try. The TTL starts again on each wrong try, so the lock ends 15 min after the last one.
 * KV is eventually consistent: two tries at the same time may count once. Fine for one bot account.
 */
async function countFail(kv: KVNamespace): Promise<number> {
  const count = (await failCount(kv)) + 1;
  await kv.put(BOT_LOGIN_FAILS_KEY, String(count), { expirationTtl: BOT_LOCK_SECONDS }).catch(() => {});
  return count;
}

/** CONTRACT §2: signature (Google keys), aud, iss, exp, email_verified, and the one allowed email. */
async function checkGoogleToken(c: Context<AppEnv>, credential: string, keys: JWTVerifyGetKey): Promise<LoginCheck> {
  let payload: JWTPayload;
  try {
    ({ payload } = await jwtVerify(credential, keys, {
      audience: c.env.GOOGLE_CLIENT_ID,
      issuer: GOOGLE_ISSUERS,
      algorithms: ["RS256"],
      currentDate: c.get("now")(),
    }));
  } catch (err) {
    // Only the error code of jose (for example ERR_JWT_EXPIRED), never the token.
    console.warn("google_token_invalid", (err as { code?: string }).code ?? (err as Error).name);
    return { ok: false, reason: "bad_token" };
  }
  const email = typeof payload.email === "string" ? payload.email.trim().toLowerCase() : "";
  const allowed = c.env.ALLOWED_EMAIL.trim().toLowerCase();
  if (payload.email_verified !== true || email === "" || allowed === "" || email !== allowed) {
    return { ok: false, reason: "not_allowed" };
  }
  return { ok: true, email };
}
