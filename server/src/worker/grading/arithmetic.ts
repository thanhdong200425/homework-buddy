// OWNER: server-ai. Port of feature/check/ArithmeticChecker.kt, MathHints.kt and the helpers that
// ParentViewModel.regrade uses (withAnswer, mathLine). Same results as Kotlin (shared fixtures).
import type { MathItem } from "../../shared/api";

export type MathVerdict = { kind: "CORRECT" } | { kind: "INCORRECT"; expected: string } | { kind: "CANNOT_PARSE" };

export function checkArithmetic(_item: MathItem, _type: string): MathVerdict {
  throw new Error("checkArithmetic: not implemented");
}
