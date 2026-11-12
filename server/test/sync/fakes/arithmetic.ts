// Test fake for server-ai's grading/arithmetic.ts: small integer math only (+, -, and COMPARE).
// withAnswer and mathLine are copies of the Kotlin helpers in ParentViewModel.kt.
import type { MathItem } from "../../../src/shared/api";
import type { MathVerdict } from "../../../src/worker/grading/arithmetic";

const int = (s: string): number | null => (/^-?\d+$/.test(s.trim()) ? Number(s.trim()) : null);

export function checkArithmetic(item: MathItem, type: string): MathVerdict {
  const left = int(item.left);
  const right = int(item.right);
  if (left === null || right === null) return { kind: "CANNOT_PARSE" };
  if (type === "COMPARE") {
    const want = left < right ? "<" : left > right ? ">" : "=";
    return item.op.trim() === want ? { kind: "CORRECT" } : { kind: "INCORRECT", expected: want };
  }
  const result = int(item.result);
  const op = item.op.trim();
  if (result === null || (op !== "+" && op !== "-")) return { kind: "CANNOT_PARSE" };
  const value = op === "+" ? left + right : left - right;
  return value === result ? { kind: "CORRECT" } : { kind: "INCORRECT", expected: String(value) };
}

export function withAnswer(item: MathItem, type: string, typed: string): MathItem | null {
  const blank =
    item.blank !== "NONE" ? item.blank : type === "COMPARE" ? "OP" : type === "ARITHMETIC" ? "RESULT" : null;
  switch (blank) {
    case "LEFT":
      return { ...item, left: typed, blank };
    case "OP":
      return { ...item, op: typed, blank };
    case "RIGHT":
      return { ...item, right: typed, blank };
    case "RESULT":
      return { ...item, result: typed, blank };
    default:
      return null;
  }
}

export function mathLine(item: MathItem, type: string): string {
  const base = `${item.left.trim()} ${item.op.trim()} ${item.right.trim()}`;
  return type === "COMPARE" || item.blank === "OP" ? base : `${base} = ${item.result.trim()}`;
}

export function hintsFor(item: MathItem, _type: string): string[] {
  return [`Tính lại ${item.left.trim()} ${item.op.trim()} ${item.right.trim()}`];
}
