// OWNER: server-core. Auth for /api/device/* (device token) and /api/web/* (session cookie + CSRF).
// Device routes read Postgres first. Only GET /api/device/sync/pull reads the KV copy first.
import { and, eq, gt, isNull, lt, or } from "drizzle-orm";
import type { Context, MiddlewareHandler, Next } from "hono";
import { getCookie } from "hono/cookie";
import { vnDay } from "../ai/budget";
import { withDbTimeout } from "../ai/tasks";
import type { Db } from "../db/client";
import { devices, webSessions } from "../db/schema";
import type { AppEnv, DeviceCtx, Env, WebSessionCtx } from "../env";
import { botEnabled } from "../bot/source";
import { fail } from "../http/errors";
import { sha256Hex } from "./crypto";
import { cachedDevice, forgetDevice, rememberDevice } from "./device-cache";

/** Name of the web session cookie. */
export const SESSION_COOKIE = "hb_session";

/** last_seen_at is written at most once per minute (fewer DB writes). */
const LAST_SEEN_EVERY_MS = 60_000;

/** The only route that checks the KV copy first (CONTRACT §2, §8). */
export const PULL_PATH = "/api/device/sync/pull";

/**
 * The auth for /api/device/* (index.ts mounts only this one).
 * - `GET /api/device/sync/pull` → requireDeviceKvFirst.
 * - Every other device route → requireDevice (Postgres first).
 * Why one middleware: Hono runs every matching `use`, so a second one for pull would run both.
 */
export const deviceAuth: MiddlewareHandler<AppEnv> = (c, next) =>
  c.req.method === "GET" && c.req.path === PULL_PATH ? requireDeviceKvFirst(c, next) : requireDevice(c, next);

/**
 * /api/device/*: `Authorization: Bearer <token>`, SHA-256 lookup in devices, sets c.var.device.
 *
 * - Postgres first. Each DB step waits at most DB_STEP_TIMEOUT_MS (3 s).
 * - DB says "no row" or "revoked" → 401. Never the KV copy for these.
 * - DB throws or is too slow → the KV copy `dev:<hash>` (device-cache.ts). Found → go on as that
 *   device. Not found or a KV error → 503 AI_BUSY.
 * - Never 401 because the DB failed. Why: the tablet maps 401 to MissingConfig, and after a
 *   reinstall MissingConfig makes it create sample profiles (duplicate children on the server).
 */
export const requireDevice: MiddlewareHandler<AppEnv> = async (c, next) => {
  const token = bearerToken(c.req.header("Authorization"));
  if (!token) return fail(c, "UNAUTHENTICATED", "Missing device token");
  return deviceFromDb(c, next, await sha256Hex(token), "not_read");
};

/**
 * Only for `GET /api/device/sync/pull`: the KV copy first, Postgres only on a miss.
 *
 * - KV hit → go on as that device. No Postgres query and no last_seen_at write. With an unchanged
 *   KV "head" the whole pull then needs no Postgres, so Neon can sleep while the app is open.
 * - KV miss, a bad value or a KV error → the same checks as requireDevice (Postgres first).
 * - No key or a bad value, and Postgres says valid → refreshKvCopy puts the copy back at once.
 *   So the next pulls hit KV again.
 * - A KV error → no refresh. Why: in a KV outage every read fails, and we must not write on every pull.
 * - Trade-off: revoke deletes the key, but KV is eventually consistent. So a revoked tablet can
 *   still pull for about 60 s. Push, AI, decisions and photos use requireDevice: refused at once.
 */
export const requireDeviceKvFirst: MiddlewareHandler<AppEnv> = async (c, next) => {
  const token = bearerToken(c.req.header("Authorization"));
  if (!token) return fail(c, "UNAUTHENTICATED", "Missing device token");
  const tokenHash = await sha256Hex(token);
  const kv = await readKvCopy(c, tokenHash);
  if (kv.device) {
    c.set("device", kv.device);
    await next();
    return;
  }
  console.warn("auth_kv_first", "miss");
  return deviceFromDb(c, next, tokenHash, kv.failed ? "failed" : "absent");
};

type DeviceRow = { id: string; name: string; revokedAt: Date | null; lastSeenAt: Date | null };

/**
 * What the caller got from KV before the Postgres check:
 * - "not_read": requireDevice did not read KV. A DB failure → the KV copy (deviceFromKv).
 * - "absent": the pull route found no key or a bad value. A valid device → refreshKvCopy.
 * - "failed": the pull route got a KV error. No refresh (see requireDeviceKvFirst).
 */
type KvBefore = "not_read" | "absent" | "failed";

/**
 * The Postgres check of requireDevice. When the caller read KV already ([kvBefore] is not
 * "not_read"), a DB failure answers 503 at once: a second KV read would give the same answer.
 */
async function deviceFromDb(c: Context<AppEnv>, next: Next, tokenHash: string, kvBefore: KvBefore) {
  const db = c.get("db");
  let row: DeviceRow | undefined;
  try {
    [row] = await withDbTimeout(() =>
      db
        .select({ id: devices.id, name: devices.name, revokedAt: devices.revokedAt, lastSeenAt: devices.lastSeenAt })
        .from(devices)
        .where(eq(devices.tokenHash, tokenHash))
        .limit(1),
    );
  } catch (err) {
    console.warn("auth_db_step_failed", "lookup", errorCode(err));
    if (kvBefore !== "not_read") return serverBusy(c);
    return deviceFromKv(c, next, tokenHash);
  }
  if (!row) return fail(c, "UNAUTHENTICATED", "Unknown device token");
  if (row.revokedAt) return fail(c, "DEVICE_REVOKED", "Device was revoked");

  const device = { id: row.id, name: row.name };
  if (kvBefore === "absent") await refreshKvCopy(c, row, tokenHash, device);
  else await markSeen(c, row, tokenHash, device);
  c.set("device", device);
  await next();
}

/** The DB failed: accept the device only when KV still has its copy. Else 503 (never 401). */
async function deviceFromKv(c: Context<AppEnv>, next: Next, tokenHash: string) {
  const { device } = await readKvCopy(c, tokenHash);
  if (!device) return serverBusy(c);
  console.warn("auth_kv_fallback", "hit", device.id);
  c.set("device", device);
  await next();
}

/**
 * The KV copy. `device` is null for no key, a bad value or a KV error.
 * `failed` is true only for a KV error (logged with its code only).
 */
async function readKvCopy(c: Context<AppEnv>, tokenHash: string): Promise<{ device: DeviceCtx | null; failed: boolean }> {
  try {
    return { device: await cachedDevice(c.env.HB_KV, tokenHash), failed: false };
  } catch (err) {
    console.warn("auth_kv_failed", "read", errorCode(err));
    return { device: null, failed: true };
  }
}

/** DB failed and no KV copy: 503, never 401 (see requireDevice). */
function serverBusy(c: Context<AppEnv>) {
  console.warn("auth_kv_fallback", "miss");
  return fail(c, "AI_BUSY", "Server is busy, try again later");
}

/**
 * Pull route only: KV had no copy (or a bad value) and Postgres says the device is valid.
 * Put the copy back now, so the next pulls hit KV and Neon can sleep (CONTRACT §2).
 * Why: without this, a key lost in the middle of a day stays lost until the next Vietnam day,
 * and every pull until then reads Postgres.
 *
 * Order: KV put first, then `UPDATE ... WHERE id = ? AND revoked_at IS NULL RETURNING id`.
 * - A row: the device was not revoked at the UPDATE. A later revoke deletes the key after our put.
 * - No row: a revoke came after our SELECT. Its delete may have run before our put, so we delete again.
 * - Why put first: with "UPDATE, then put", a revoke between the two would get its deleted key back.
 *
 * Best effort, like markSeen. Errors are logged and the request goes on.
 * - The put fails → no copy to check. The normal markSeen rules run.
 * - The UPDATE fails → keep the copy. Our SELECT said "valid" a moment ago.
 * KV writes: one put per pull that found no key. The next pull hits KV, so this is rare.
 */
async function refreshKvCopy(c: Context<AppEnv>, row: DeviceRow, tokenHash: string, device: DeviceCtx): Promise<void> {
  const kv = c.env.HB_KV;
  try {
    await rememberDevice(kv, tokenHash, device);
  } catch (err) {
    console.warn("auth_kv_failed", "write", row.id, errorCode(err));
    return markSeen(c, row, tokenHash, device);
  }

  let stillValid: boolean;
  try {
    const db = c.get("db");
    const now = c.get("now")();
    const updated = await withDbTimeout(() =>
      db
        .update(devices)
        .set({ lastSeenAt: now })
        .where(and(eq(devices.id, row.id), isNull(devices.revokedAt)))
        .returning({ id: devices.id }),
    );
    stillValid = updated.length > 0;
  } catch (err) {
    console.warn("auth_db_step_failed", "kv_refresh", row.id, errorCode(err));
    return;
  }
  if (stillValid) {
    console.warn("auth_kv_first", "refreshed", row.id);
    return;
  }

  console.warn("auth_kv_first", "revoked_during_refresh", row.id);
  try {
    await forgetDevice(kv, tokenHash);
  } catch (err) {
    console.warn("auth_kv_failed", "delete", row.id, errorCode(err));
  }
}

/**
 * Best effort: writes last_seen_at (at most once per minute) and, on the first request of a Vietnam
 * day, the KV copy of the device. A DB or KV error is logged and the request goes on.
 *
 * KV write rule (the free plan allows 1000 writes per day): only the request whose UPDATE moves
 * last_seen_at from an earlier Vietnam day (or null) to today writes KV. The UPDATE has that
 * condition in its WHERE, so two requests at the same time cannot both win. Result: at most one KV
 * write per device per day. A failed UPDATE writes nothing (the old key lives 7 days).
 * The pull route has one more write: refreshKvCopy, when the pull found no key.
 *
 * The KV-writing UPDATE also needs `revoked_at IS NULL`. Why: a revoke between our SELECT and this
 * UPDATE deletes the key. Without the check we would write it again, and the pull route (KV first)
 * would then accept the revoked tablet for 7 days instead of about 60 s.
 * Known small window: a revoke that runs fully between this UPDATE and the put (a few ms, once per
 * day) still gets its key back. refreshKvCopy uses the safe order (put first, then the UPDATE).
 */
async function markSeen(c: Context<AppEnv>, row: DeviceRow, tokenHash: string, device: DeviceCtx): Promise<void> {
  const now = c.get("now")();
  if (!isStale(row.lastSeenAt, now)) return;
  const dayStart = vnDayStart(now);
  const firstToday = row.lastSeenAt === null || row.lastSeenAt.getTime() < dayStart.getTime();
  const where = firstToday
    ? and(
        eq(devices.id, row.id),
        isNull(devices.revokedAt),
        or(isNull(devices.lastSeenAt), lt(devices.lastSeenAt, dayStart)),
      )
    : eq(devices.id, row.id);

  let won = false;
  try {
    const db = c.get("db");
    const updated = await withDbTimeout(() =>
      db.update(devices).set({ lastSeenAt: now }).where(where).returning({ id: devices.id }),
    );
    won = firstToday && updated.length > 0;
  } catch (err) {
    console.warn("auth_db_step_failed", "last_seen", row.id, errorCode(err));
    return;
  }
  if (!won) return;
  try {
    await rememberDevice(c.env.HB_KV, tokenHash, device);
  } catch (err) {
    // For example the daily KV write limit. The key from an earlier day still works.
    console.warn("auth_kv_failed", "write", row.id, errorCode(err));
  }
}

/** 00:00 in Asia/Ho_Chi_Minh (UTC+7, no DST) of the Vietnam day of [now]. */
function vnDayStart(now: Date): Date {
  return new Date(`${vnDay(now)}T00:00:00+07:00`);
}

/** SQLSTATE ("53300") or a driver code ("CONNECT_TIMEOUT"). Free text is never logged. */
const SAFE_CODE = /^[A-Z0-9_]{1,32}$/;

/**
 * Error name plus a safe code, like ai/tasks.ts. Never the message: drizzle puts the SQL and its
 * values into it.
 */
function errorCode(err: unknown): string {
  const codeOf = (e: unknown): string | null => {
    const code = (e as { code?: unknown } | null | undefined)?.code;
    return typeof code === "string" && SAFE_CODE.test(code) ? code : null;
  };
  if (!(err instanceof Error)) return typeof err;
  // drizzle wraps the driver error in DrizzleQueryError: the code is on `cause`.
  const code = codeOf(err) ?? codeOf(err.cause);
  return code ? `${err.name}:${code}` : err.name;
}

/** /api/web/* (not /api/web/auth/*): session cookie, CSRF check on writes, sets c.var.session. */
export const requireWebSession: MiddlewareHandler<AppEnv> = async (c, next) => {
  // CSRF first: it needs no database query.
  if (!isSafeMethod(c.req.method) && !csrfOk(c)) return fail(c, "FORBIDDEN", "CSRF check failed");
  const session = await findSession(c);
  if (!session) return fail(c, "UNAUTHENTICATED", "Not logged in");
  c.set("session", { email: session.email, role: session.role });
  await next();
};

/**
 * Grok Bot may call only these routes (CONTRACT.md §21). Everything else → 403.
 * Why an allow list: a new owner route stays closed to the bot until someone adds it here.
 * /api/web/auth/* (me, logout) skips requireWebSession, so it is not in this list.
 */
const BOT_ROUTES: ReadonlyArray<readonly [method: string, path: RegExp]> = [
  ["GET", /^\/api\/web\/lessons$/],
  ["GET", /^\/api\/web\/lessons\/[^/]+$/],
  ["GET", /^\/api\/web\/photos\/[^/]+$/],
  ["POST", /^\/api\/web\/lessons\/[^/]+\/(approve|reject|flag)$/],
  ["POST", /^\/api\/web\/review-variants\/[^/]+(\/flag)?$/],
];

/** True when a bot session may call [method] [path]. */
export function botMayCall(method: string, path: string): boolean {
  return BOT_ROUTES.some(([m, p]) => m === method && p.test(path));
}

/** Runs after requireWebSession. Owner sessions pass; bot sessions only on BOT_ROUTES. */
export const botAllowed: MiddlewareHandler<AppEnv> = async (c, next) => {
  if (c.var.session.role !== "bot") return next();
  if (botMayCall(c.req.method, c.req.path)) return next();
  console.warn("bot_route_denied", c.req.method);
  return fail(c, "FORBIDDEN", "Not for the bot");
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
 * A bot session also counts as none when the bot is off or BOT_EMAIL changed (CONTRACT.md §21).
 * Also writes last_seen_at, at most once per minute.
 */
export async function findSession(
  c: Context<AppEnv>,
): Promise<{ idHash: string; email: string; role: WebSessionCtx["role"] } | null> {
  const id = getCookie(c, SESSION_COOKIE);
  if (!id) return null;
  const db: Db = c.get("db");
  const now = c.get("now")();
  const idHash = await sha256Hex(id);
  const [row] = await db
    .select({ email: webSessions.email, lastSeenAt: webSessions.lastSeenAt, role: webSessions.role })
    .from(webSessions)
    .where(and(eq(webSessions.idHash, idHash), gt(webSessions.expiresAt, now)))
    .limit(1);
  if (!row) return null;
  // Any other value than "owner" gets the bot's narrow rights.
  const role = row.role === "owner" ? "owner" : "bot";
  if (role === "bot" && !botSessionValid(c.env, row.email)) return null;
  if (isStale(row.lastSeenAt, now)) {
    await db.update(webSessions).set({ lastSeenAt: now }).where(eq(webSessions.idHash, idHash));
  }
  return { idHash, email: row.email, role };
}

/** A bot session works only while the bot is on and BOT_EMAIL is still its email. */
function botSessionValid(env: Env, email: string): boolean {
  return botEnabled(env) && email === env.BOT_EMAIL!.trim().toLowerCase();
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
