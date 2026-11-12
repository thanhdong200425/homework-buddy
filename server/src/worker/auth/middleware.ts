// OWNER: server-core. Auth for /api/device/* (device token) and /api/web/* (session cookie + CSRF).
import { and, eq, gt } from "drizzle-orm";
import type { Context, MiddlewareHandler } from "hono";
import { getCookie } from "hono/cookie";
import type { Db } from "../db/client";
import { devices, webSessions } from "../db/schema";
import type { AppEnv, Env } from "../env";
import { fail } from "../http/errors";
import { sha256Hex } from "./crypto";

/** Name of the web session cookie. */
export const SESSION_COOKIE = "hb_session";

/** last_seen_at is written at most once per minute (fewer DB writes). */
const LAST_SEEN_EVERY_MS = 60_000;

/** /api/device/*: `Authorization: Bearer <token>`, SHA-256 lookup in devices, sets c.var.device. */
export const requireDevice: MiddlewareHandler<AppEnv> = async (c, next) => {
  const token = bearerToken(c.req.header("Authorization"));
  if (!token) return fail(c, "UNAUTHENTICATED", "Missing device token");

  const db = c.get("db");
  const [row] = await db
    .select({ id: devices.id, name: devices.name, revokedAt: devices.revokedAt, lastSeenAt: devices.lastSeenAt })
    .from(devices)
    .where(eq(devices.tokenHash, await sha256Hex(token)))
    .limit(1);
  if (!row) return fail(c, "UNAUTHENTICATED", "Unknown device token");
  if (row.revokedAt) return fail(c, "DEVICE_REVOKED", "Device was revoked");

  const now = c.get("now")();
  if (isStale(row.lastSeenAt, now)) {
    await db.update(devices).set({ lastSeenAt: now }).where(eq(devices.id, row.id));
  }
  c.set("device", { id: row.id, name: row.name });
  await next();
};

/** /api/web/* (not /api/web/auth/*): session cookie, CSRF check on writes, sets c.var.session. */
export const requireWebSession: MiddlewareHandler<AppEnv> = async (c, next) => {
  // CSRF first: it needs no database query.
  if (!isSafeMethod(c.req.method) && !csrfOk(c)) return fail(c, "FORBIDDEN", "CSRF check failed");
  const session = await findSession(c);
  if (!session) return fail(c, "UNAUTHENTICATED", "Not logged in");
  c.set("session", { email: session.email });
  await next();
};

/**
 * The CSRF rule for a write request: header `X-HB: 1` and an allowed `Origin`.
 * Used by requireWebSession and by POST /api/web/auth/* (they skip requireWebSession).
 */
export function csrfOk(c: Context<AppEnv>): boolean {
  if (c.req.header("X-HB") !== "1") return false;
  const origin = c.req.header("Origin");
  return origin !== undefined && allowedOrigins(c.env).includes(origin);
}

/** PUBLIC_ORIGIN, plus http://localhost:8787 when PUBLIC_ORIGIN is a localhost origin. */
export function allowedOrigins(env: Env): string[] {
  const own = originOf(env.PUBLIC_ORIGIN);
  if (!own) return [];
  return isLocalOrigin(env) ? [...new Set([own, "http://localhost:8787"])] : [own];
}

/** True when PUBLIC_ORIGIN is http://localhost (local dev). Then the cookie may drop `Secure`. */
export function isLocalOrigin(env: Env): boolean {
  try {
    const url = new URL(env.PUBLIC_ORIGIN);
    return url.protocol === "http:" && (url.hostname === "localhost" || url.hostname === "127.0.0.1");
  } catch {
    return false;
  }
}

/**
 * The session of the request cookie, or null (no cookie, unknown id, or expired).
 * Also writes last_seen_at, at most once per minute.
 */
export async function findSession(c: Context<AppEnv>): Promise<{ idHash: string; email: string } | null> {
  const id = getCookie(c, SESSION_COOKIE);
  if (!id) return null;
  const db: Db = c.get("db");
  const now = c.get("now")();
  const idHash = await sha256Hex(id);
  const [row] = await db
    .select({ email: webSessions.email, lastSeenAt: webSessions.lastSeenAt })
    .from(webSessions)
    .where(and(eq(webSessions.idHash, idHash), gt(webSessions.expiresAt, now)))
    .limit(1);
  if (!row) return null;
  if (isStale(row.lastSeenAt, now)) {
    await db.update(webSessions).set({ lastSeenAt: now }).where(eq(webSessions.idHash, idHash));
  }
  return { idHash, email: row.email };
}

function bearerToken(header: string | undefined): string | null {
  // Any short token is accepted here; an unknown one simply has no devices row.
  const match = /^Bearer (\S{1,256})$/.exec(header?.trim() ?? "");
  return match?.[1] ?? null;
}

function isSafeMethod(method: string): boolean {
  return method === "GET" || method === "HEAD";
}

function isStale(lastSeenAt: Date | null, now: Date): boolean {
  return lastSeenAt === null || now.getTime() - lastSeenAt.getTime() >= LAST_SEEN_EVERY_MS;
}

function originOf(value: string): string | null {
  try {
    return new URL(value).origin;
  } catch {
    return null;
  }
}
