// OWNER: server-core. Grok Bot basics (CONTRACT.md §21): is the bot on, and the decision source.
import type { Context } from "hono";
import type { AppEnv, Env } from "../env";

/** decided_by / change_feed.source for decisions made by Grok Bot on the web. */
export const BOT_SOURCE = "web-bot";
/** The name the web shows for BOT_SOURCE. */
export const BOT_NAME = "Grok Bot";

/** The bot is on only when both secrets are set. Off = everything works as before the bot. */
export function botEnabled(env: Env): boolean {
  return Boolean(env.BOT_EMAIL?.trim() && env.BOT_PASSWORD_HASH?.trim());
}

/** The decision source of a web request: "web-bot" for a bot session, else "web". */
export function webSource(c: Context<AppEnv>): "web" | typeof BOT_SOURCE {
  return c.var.session?.role === "bot" ? BOT_SOURCE : "web";
}

/** True for decisions made on the web (owner or bot). They have no device id. */
export function isWebSource(source: string): boolean {
  return source === "web" || source === BOT_SOURCE;
}
