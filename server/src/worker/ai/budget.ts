// OWNER: server-core. Stub from the contract step; replace the body.
import type { Deps } from "../env";

/**
 * Takes one AI call from today's budget (Vietnam date) and checks the month's cost.
 * "exceeded" when the daily calls or the monthly USD limit is reached.
 * When Postgres fails, it answers "ok" and logs a warning (CONTRACT.md: the kids can still work).
 */
export async function reserveAiCall(_deps: Deps): Promise<"ok" | "exceeded"> {
  throw new Error("reserveAiCall: not implemented");
}
