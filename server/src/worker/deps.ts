import type { Context } from "hono";
import type { AppEnv, Deps } from "./env";

/** Builds Deps from a Hono context. */
export function depsOf(c: Context<AppEnv>): Deps {
  return {
    db: c.get("db"),
    env: c.env,
    now: c.get("now"),
    waitUntil: (p) => c.executionCtx.waitUntil(p),
    anthropic: c.get("anthropic"),
  };
}
