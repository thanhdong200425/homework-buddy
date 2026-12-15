// OWNER: server-core. Wakes the Grok Bot routine with its webhook (CONTRACT.md §21).
// The body has no ids, no names and no question text: only a reason and a dashboard link.
// KV only, never Postgres, so the 15-min cron keeps Neon asleep.
import type { Env } from "../env";
import { botEnabled } from "./source";

/** KV: time (epoch ms) of the last ping that was sent. */
export const BOT_PING_AT = "bot_ping_at";
/** KV: a ping was skipped (10-min limit) or failed. The cron sends it later. Value = the reason. */
export const BOT_PING_MISSED = "bot_ping_missed";
/** At most one ping per 10 minutes. */
export const PING_EVERY_MS = 10 * 60 * 1000;
const PING_AT_TTL_SECONDS = 60 * 60;
const MISSED_TTL_SECONDS = 2 * 24 * 60 * 60;
const PING_TIMEOUT_MS = 10_000;

export type PingReason = "LESSON" | "VARIANT";

/** True when the Worker can ping: the bot is on and the webhook URL is set. */
export function pingConfigured(env: Env): boolean {
  return botEnabled(env) && Boolean(env.GROK_ROUTINE_WEBHOOK_URL?.trim());
}

/**
 * POST to the Grok routine webhook. At most once per 10 min (KV "bot_ping_at").
 * - Skipped by the limit, or failed (network error, non-2xx) → KV "bot_ping_missed", so the cron
 *   tries again. Errors are only logged (status or error name).
 * - Call it with waitUntil: it never throws.
 */
export async function pingBot(env: Env, reason: PingReason, now: Date = new Date()): Promise<void> {
  if (!pingConfigured(env)) return;
  const kv = env.HB_KV;
  try {
    const last = Number((await kv.get(BOT_PING_AT)) ?? "0");
    if (Number.isFinite(last) && last > 0 && now.getTime() - last < PING_EVERY_MS) {
      await kv.put(BOT_PING_MISSED, reason, { expirationTtl: MISSED_TTL_SECONDS });
      return;
    }
    // Write the time first, so two requests at the same moment send one ping (KV is not exact).
    await kv.put(BOT_PING_AT, String(now.getTime()), { expirationTtl: PING_AT_TTL_SECONDS });
  } catch (err) {
    console.warn("bot_ping_kv_failed", (err as Error).name);
    return;
  }
  const error = await postPing(env, reason);
  if (error === null) return;
  console.warn("bot_ping_failed", error);
  await kv.put(BOT_PING_MISSED, reason, { expirationTtl: MISSED_TTL_SECONDS }).catch(() => {});
}

/**
 * Cron (every 15 min): sends a missed ping when 10 min have passed since the last one.
 * Reads KV only. The missed key is deleted before the ping; a failed ping sets it again.
 */
export async function retryMissedPing(env: Env, now: Date = new Date()): Promise<void> {
  if (!pingConfigured(env)) return;
  let missed: string | null;
  let last: string | null;
  try {
    [missed, last] = await Promise.all([env.HB_KV.get(BOT_PING_MISSED), env.HB_KV.get(BOT_PING_AT)]);
    if (missed === null) return;
    const lastMs = Number(last ?? "0");
    if (Number.isFinite(lastMs) && lastMs > 0 && now.getTime() - lastMs < PING_EVERY_MS) return;
    await env.HB_KV.delete(BOT_PING_MISSED);
  } catch (err) {
    console.warn("bot_ping_kv_failed", (err as Error).name);
    return;
  }
  await pingBot(env, missed === "VARIANT" ? "VARIANT" : "LESSON", now);
}

/** The body the routine gets: no ids, no names, no text from a lesson. */
export function pingBody(env: Env, reason: PingReason): { reason: PingReason; link: string } {
  const origin = env.PUBLIC_ORIGIN.replace(/\/+$/, "");
  const status = reason === "LESSON" ? "PENDING_REVIEW" : "READY";
  return { reason, link: `${origin}/lessons?status=${status}` };
}

/** null = sent (2xx). Else a short error: the HTTP status or the error name. The URL is never logged. */
async function postPing(env: Env, reason: PingReason): Promise<string | null> {
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  const token = env.GROK_ROUTINE_WEBHOOK_TOKEN?.trim();
  if (token) headers.Authorization = `Bearer ${token}`;
  try {
    const res = await fetch(env.GROK_ROUTINE_WEBHOOK_URL!.trim(), {
      method: "POST",
      headers,
      body: JSON.stringify(pingBody(env, reason)),
      signal: AbortSignal.timeout(PING_TIMEOUT_MS),
    });
    await res.body?.cancel().catch(() => {});
    return res.ok ? null : String(res.status);
  } catch (err) {
    return (err as Error).name || "network";
  }
}
