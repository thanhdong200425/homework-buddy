// OWNER: server-ai. Checks a math variant with code (CONTRACT.md §18): the AI also returns the
// calculation ("expression"), and we compute it ourselves. Why: Haiku sometimes computes wrong, and
// a math variant is used without a parent review.
// - A small recursive-descent parser. No eval.
// - Whole numbers only. "1.250" is 1250 (Vietnamese thousands dot).
// - Operators: + and -, × x * for times, : ÷ / for division. Parentheses.
// - Division must be exact. A negative result (also a negative step) is not valid.
// - READY needs a real calculation (at least one operator) whose numbers all come from the question.
//   Why: "53" alone, or a calculation with other numbers, says nothing about the question the child sees.

export type MathVariantStatus = "READY" | "DROP" | "PENDING";

type Token = { kind: "num"; value: number } | { kind: "op"; value: "+" | "-" | "*" | "/" } | { kind: "(" } | { kind: ")" };

const TIMES = new Set(["×", "x", "X", "*", "·"]);
const DIVIDE = new Set([":", "÷", "/"]);

/**
 * A number as Vietnamese text: plain digits ("1250"), or groups of 3 with a dot ("1.250").
 * null for anything else (a decimal like "2.5" or "2,5", or a number too large to be exact).
 */
export function parseWholeNumber(text: string): number | null {
  if (!/^\d+$/.test(text) && !/^\d{1,3}(\.\d{3})+$/.test(text)) return null;
  const value = Number(text.replace(/\./g, ""));
  return Number.isSafeInteger(value) ? value : null;
}

function tokenize(expr: string): Token[] | null {
  const tokens: Token[] = [];
  let i = 0;
  while (i < expr.length) {
    const ch = expr[i] as string;
    if (/\s/.test(ch)) {
      i += 1;
      continue;
    }
    if (/\d/.test(ch)) {
      // Digits and dots between digits ("1.250"). A dot that is not between digits ends the number.
      let end = i;
      while (end < expr.length && (/\d/.test(expr[end] as string) || (expr[end] === "." && /\d/.test(expr[end + 1] ?? "")))) {
        end += 1;
      }
      const value = parseWholeNumber(expr.slice(i, end));
      if (value === null) return null;
      tokens.push({ kind: "num", value });
      i = end;
      continue;
    }
    if (ch === "+") tokens.push({ kind: "op", value: "+" });
    // "-" and the Unicode minus sign "−" (U+2212), which the AI sometimes writes.
    else if (ch === "-" || ch === "−") tokens.push({ kind: "op", value: "-" });
    else if (TIMES.has(ch)) tokens.push({ kind: "op", value: "*" });
    else if (DIVIDE.has(ch)) tokens.push({ kind: "op", value: "/" });
    else if (ch === "(") tokens.push({ kind: "(" });
    else if (ch === ")") tokens.push({ kind: ")" });
    else return null; // any other character: not a calculation we trust
    i += 1;
  }
  return tokens;
}

/** Thrown inside the parser for any invalid input. evaluateExpression turns it into null. */
class Invalid extends Error {}

/**
 * The whole-number result of a small calculation, or null.
 * null when: a character that is not a digit, an operator or a parenthesis; a syntax error;
 * a division that is not exact (or by 0); a negative result in any step; a number too large.
 */
export function evaluateExpression(expr: string): number | null {
  const tokens = tokenize(expr);
  if (tokens === null || tokens.length === 0) return null;
  let pos = 0;

  const check = (value: number): number => {
    if (value < 0 || !Number.isSafeInteger(value)) throw new Invalid();
    return value;
  };

  // expression := term (("+" | "-") term)*
  const expression = (): number => {
    let value = term();
    for (;;) {
      const t = tokens[pos];
      if (t?.kind !== "op" || (t.value !== "+" && t.value !== "-")) return value;
      pos += 1;
      const right = term();
      value = check(t.value === "+" ? value + right : value - right);
    }
  };

  // term := factor (("*" | "/") factor)*
  const term = (): number => {
    let value = factor();
    for (;;) {
      const t = tokens[pos];
      if (t?.kind !== "op" || (t.value !== "*" && t.value !== "/")) return value;
      pos += 1;
      const right = factor();
      if (t.value === "*") {
        value = check(value * right);
      } else {
        if (right === 0 || value % right !== 0) throw new Invalid();
        value = check(value / right);
      }
    }
  };

  // factor := number | "(" expression ")". No unary minus: children's math has no negative numbers.
  const factor = (): number => {
    const t = tokens[pos];
    if (t?.kind === "num") {
      pos += 1;
      return t.value;
    }
    if (t?.kind === "(") {
      pos += 1;
      const value = expression();
      if (tokens[pos]?.kind !== ")") throw new Invalid();
      pos += 1;
      return value;
    }
    throw new Invalid();
  };

  try {
    const value = expression();
    return pos === tokens.length ? value : null; // extra tokens, for example "3 4" or "3 + 4)"
  } catch (err) {
    if (err instanceof Invalid) return null;
    throw err;
  }
}

/**
 * The last number in an answer ("Có tất cả 18 cái bút." → 18, "1.250 đồng" → 1250), or null when the
 * answer has no number, or the last number is not a whole number ("2,5 kg").
 */
export function lastNumber(answer: string): number | null {
  // Digits with dots or commas between them, so "2,5" is one token (and not "5").
  const tokens = answer.match(/\d+(?:[.,]\d+)*/g);
  const last = tokens?.[tokens.length - 1];
  return last === undefined ? null : parseWholeNumber(last);
}

/** The whole numbers in [text], with the same thousands-dot rule. Decimals ("2,5") are skipped. */
function numbersIn(text: string): number[] {
  return (text.match(/\d+(?:[.,]\d+)*/g) ?? []).flatMap((token) => {
    const value = parseWholeNumber(token);
    return value === null ? [] : [value];
  });
}

/**
 * The status of a new math variant (CONTRACT.md §18):
 * - PENDING: expression "" (the AI says it cannot be one calculation). The parent reviews it.
 * - DROP: the expression is not valid, or its result is not the last number in the answer. Not saved.
 * - PENDING: the result matches, but the expression has no operator (one number only), or it uses a
 *   number that is not in the question. The code cannot prove the answer, so the parent reviews it.
 * - READY: everything else. The variant is used without a parent review.
 */
export function checkMathVariant(v: { question: string; answer: string; expression: string }): MathVariantStatus {
  if (v.expression.trim() === "") return "PENDING";
  const value = evaluateExpression(v.expression);
  if (value === null) return "DROP";
  if (lastNumber(v.answer) !== value) return "DROP";
  const tokens = tokenize(v.expression) ?? [];
  if (!tokens.some((t) => t.kind === "op")) return "PENDING";
  const inQuestion = new Set(numbersIn(v.question));
  const used = tokens.flatMap((t) => (t.kind === "num" ? [t.value] : []));
  return used.every((n) => inQuestion.has(n)) ? "READY" : "PENDING";
}
