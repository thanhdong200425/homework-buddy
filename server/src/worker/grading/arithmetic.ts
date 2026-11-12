// OWNER: server-ai. Port of feature/check/ArithmeticChecker.kt, MathHints.kt and the helpers that
// ParentViewModel.regrade uses (withAnswer, mathLine). Same results as Kotlin (shared fixtures).
import type { MathItem } from "../../shared/api";

export type MathVerdict = { kind: "CORRECT" } | { kind: "INCORRECT"; expected: string } | { kind: "CANNOT_PARSE" };

export function checkArithmetic(_item: MathItem, _type: string): MathVerdict {
  throw new Error("checkArithmetic: not implemented");
}

/** Port of ParentViewModel.withAnswer: puts the typed answer into the blank part. null when it does not fit. */
export function withAnswer(_item: MathItem, _type: string, _typed: string): MathItem | null {
  throw new Error("withAnswer: not implemented");
}

/** Port of the math line the tablet shows (mathLine), for example "27 + 18 = 45" or "45 > 38". */
export function mathLine(_item: MathItem, _type: string): string {
  throw new Error("mathLine: not implemented");
}

/** Port of MathHints.hintsFor (feature/check/MathHints.kt). */
export function hintsFor(_item: MathItem, _type: string): string[] {
  throw new Error("hintsFor: not implemented");
}
