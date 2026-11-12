// OWNER: server-core. Mounted at /api/web/auth (no session needed).
// index.ts skips requireWebSession for these routes, so /me and /logout read the cookie here,
// and the POST routes do the CSRF check themselves.
import { eq, lt } from "drizzle-orm";
import { Hono, type Context } from "hono";
import { deleteCookie, setCookie } from "hono/cookie";
import { createRemoteJWKSet, jwtVerify, type JWTPayload, type JWTVerifyGetKey } from "jose";
import { GoogleLoginRequest } from "../../shared/web-api";
import { webSessions } from "../db/schema";
import type { AppEnv } from "../env";
import { fail } from "../http/errors";
import { randomToken, sha256Hex } from "./crypto";
import { SESSION_COOKIE, csrfOk, findSession, isLocalOrigin } from "./middleware";

const GOOGLE_CERTS_URL = new URL("https://www.googleapis.com/oauth2/v3/certs");
const GOOGLE_ISSUERS = ["accounts.google.com", "https://accounts.google.com"];
const SESSION_DAYS = 30;
const SESSION_SECONDS = SESSION_DAYS * 24 * 60 * 60; // 2 592 000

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

    const now = c.get("now")();
    const id = randomToken();
    const db = c.get("db");
    // Old sessions are useless; remove them so the table stays small.
    await db.delete(webSessions).where(lt(webSessions.expiresAt, now));
    await db.insert(webSessions).values({
      idHash: await sha256Hex(id),
      email: check.email,
      createdAt: now,
      lastSeenAt: now,
      expiresAt: new Date(now.getTime() + SESSION_SECONDS * 1000),
    });
    setCookie(c, SESSION_COOKIE, id, {
      httpOnly: true,
      secure: !isLocalOrigin(c.env),
      sameSite: "Lax",
      path: "/",
      maxAge: SESSION_SECONDS,
    });
    return c.json({ email: check.email });
  });

  routes.get("/me", async (c) => {
    const session = await findSession(c);
    if (!session) return fail(c, "UNAUTHENTICATED", "Not logged in");
    return c.json({ email: session.email });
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
