// OWNER: server-sync. Mounted at /api/device: POST /sync/push, GET /sync/pull, POST /decisions.
import { Hono } from "hono";
import { Decision, PushRequest, type PushAnswer } from "../../shared/api";
import { pingBot } from "../bot/ping";
import { botEnabled } from "../bot/source";
import { answerDecision, errorName } from "../decisions";
import { depsOf } from "../deps";
import type { AppEnv, Deps } from "../env";
import { fail } from "../http/errors";
import { messageFor, queueNotification } from "../notify/telegram";
import { grantRewards } from "../rewards/grants";
import { pullChanges } from "./pull";
import { applyPush, type PushResult } from "./push";

/** CONTRACT.md §6: at most 128 KB, checked before JSON.parse (10 ms CPU). */
export const MAX_PUSH_BYTES = 128 * 1024;
/** Decisions are small (at most 30 lesson items). */
const MAX_DECISION_BYTES = 64 * 1024;

export const syncRoutes = new Hono<AppEnv>();

syncRoutes.post("/sync/push", async (c) => {
  const body = await readJson(c.req.raw, MAX_PUSH_BYTES);
  if (!body.ok) return fail(c, "INVALID_BODY", body.message);
  const parsed = PushRequest.safeParse(body.value);
  if (!parsed.success) return fail(c, "INVALID_BODY", "Bad push body");

  const result = await applyPush(c.var.db, c.var.device.id, parsed.data, c.var.now());
  // After the commit: the message text reads the saved rows.
  await sendNotifications(depsOf(c), result.notify);
  try {
    await grantRewards(depsOf(c), result.sessionProfiles);
  } catch (err) {
    // The push is saved already. The next push with a finished session tries again (CONTRACT §15).
    console.error("reward_grant_failed", errorName(err));
  }
  return c.json({ acked: result.acked } satisfies PushAnswer);
});

syncRoutes.get("/sync/pull", async (c) => {
  const raw = c.req.query("after");
  const after = raw !== undefined && /^\d{1,15}$/.test(raw) ? Number(raw) : null;
  if (after === null) return fail(c, "INVALID_BODY", "after must be a seq (integer >= 0)");
  const queueMode = c.req.query("reviewQueue");
  const variantsMode = c.req.query("variants");
  return c.json(await pullChanges(c.env, () => c.var.db, c.var.device.id, after,
    queueMode === "1" || queueMode === "restore" ? queueMode : undefined,
    variantsMode === "1" || variantsMode === "restore" ? variantsMode : undefined));
});

syncRoutes.post("/decisions", async (c) => {
  const body = await readJson(c.req.raw, MAX_DECISION_BYTES);
  if (!body.ok) return fail(c, "INVALID_BODY", body.message);
  const parsed = Decision.safeParse(body.value);
  if (!parsed.success) return fail(c, "INVALID_BODY", "Bad decision");
  // api.ts: pin.set is web only (the tablet sets its first PIN locally).
  if (parsed.data.kind === "pin.set") return fail(c, "INVALID_BODY", "pin.set is web only");
  // api.ts and CONTRACT.md §16.1: the parent answers "Nhờ anh/chị giải thích" on the web only.
  if (parsed.data.kind === "help.explain") return fail(c, "INVALID_BODY", "help.explain is web only");
  if (parsed.data.kind === "review.manage") return fail(c, "INVALID_BODY", "review.manage is web only");
  // CONTRACT.md §18: the parent approves variants on the web only.
  if (parsed.data.kind === "variant.decide") return fail(c, "INVALID_BODY", "variant.decide is web only");
  return answerDecision(c, parsed.data, c.var.device.id);
});

/**
 * New help requests and pending lessons → one Telegram message each (unique per kind + target).
 * Grok Bot on (CONTRACT.md §21): no LESSON_REVIEW message. One webhook ping wakes the bot instead.
 * LESSON_UNREAD stays: the bot does not get lessons the AI could not read.
 */
async function sendNotifications(deps: Deps, list: PushResult["notify"]) {
  const bot = botEnabled(deps.env);
  if (bot && list.some((n) => n.kind === "LESSON_REVIEW")) deps.waitUntil(pingBot(deps.env, "LESSON", deps.now()));
  for (const n of list) {
    if (bot && n.kind === "LESSON_REVIEW") continue;
    try {
      const text = await messageFor(deps, n);
      if (text !== null) await queueNotification(deps, { ...n, text });
    } catch (err) {
      // The push is saved already. Only the name: messages can hold child text.
      console.error("notify_failed", n.kind, n.targetId, errorName(err));
    }
  }
}

type JsonBody = { ok: true; value: unknown } | { ok: false; message: string };

/**
 * Reads at most [max] bytes, then JSON.parse.
 * - Content-Length larger than [max] → rejected before reading.
 * - The stream is counted too, so a body without Content-Length cannot be larger.
 */
export async function readJson(req: Request, max: number): Promise<JsonBody> {
  const header = req.headers.get("content-length");
  if (header !== null) {
    const length = Number(header);
    if (!Number.isInteger(length) || length < 0) return { ok: false, message: "Bad Content-Length" };
    if (length > max) return { ok: false, message: "Body too large" };
  }
  if (!req.body) return { ok: false, message: "Empty body" };
  const reader = req.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > max) {
      await reader.cancel();
      return { ok: false, message: "Body too large" };
    }
    chunks.push(value);
  }
  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  try {
    return { ok: true, value: JSON.parse(new TextDecoder().decode(bytes)) };
  } catch {
    return { ok: false, message: "Body is not JSON" };
  }
}
