// OWNER: server-sync. Stub from the contract step; replace the body.
import type { ChangeEntry, Decision, DecisionAnswer } from "../shared/api";
import type { Deps } from "./env";

export type DecisionResult =
  | { kind: "applied"; answer: DecisionAnswer }
  | { kind: "already_decided"; winner: ChangeEntry }
  | { kind: "not_found" };

/** Applies one decision for the web ("web") or a tablet (device id). First decision wins. */
export async function applyDecision(_deps: Deps, _decision: Decision, _source: string): Promise<DecisionResult> {
  throw new Error("applyDecision: not implemented");
}
