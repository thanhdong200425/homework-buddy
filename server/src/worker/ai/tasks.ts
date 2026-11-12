// OWNER: server-ai. Stub from the contract step; replace the body.
import type { GradeResult } from "../../shared/api";
import type { Deps } from "../env";

export type TaskOutcome<T> =
  | { ok: true; result: T; usage: import("../../shared/api").AiUsage }
  | { ok: false; code: import("../../shared/api").ErrorCode; message: string };

/**
 * Grades one confirmed answer with prompt grade_v1 (the same task as POST /ai/grade).
 * Used by the help.regrade decision. Logs one ai_calls row with taskId and checks the budget.
 */
export async function runGrade(
  _deps: Deps,
  _input: { taskId: string; deviceId: string | null; grade: number; type: string; taskText: string; passageText: string; answer: string },
): Promise<TaskOutcome<GradeResult>> {
  throw new Error("runGrade: not implemented");
}
