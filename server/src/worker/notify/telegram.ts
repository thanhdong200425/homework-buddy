// OWNER: server-core. Stub from the contract step; replace the bodies.
import { Hono } from "hono";
import type { AppEnv, Deps, Env } from "../env";

export type NotificationKind = "HELP" | "LESSON_REVIEW" | "LESSON_UNREAD";

/** P1 only. Mounted at /api/device: POST /notify (NotifyRequest). Removed in P2. */
export const notifyRoutes = new Hono<AppEnv>();

/**
 * Adds a notifications row (unique per kind + target, so a second call does nothing) and sends
 * pending messages in the background (deps.waitUntil). A failed send sets the KV flag tg_pending.
 */
export async function queueNotification(
  _deps: Deps,
  _n: { kind: NotificationKind; targetId: string; text: string },
): Promise<void> {
  throw new Error("queueNotification: not implemented");
}

/** Builds the message text for a synced help request or lesson (copy of TelegramNotifier.kt texts). */
export async function messageFor(
  _deps: Deps,
  _n: { kind: NotificationKind; targetId: string },
): Promise<string | null> {
  throw new Error("messageFor: not implemented");
}

/** Cron every 15 min: reads KV tg_pending first; only then touches Postgres. */
export async function handleCron(_env: Env, _ctx: ExecutionContext): Promise<void> {
  throw new Error("handleCron: not implemented");
}
