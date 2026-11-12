// OWNER: server-ai. Port of feature/check/ArithmeticChecker.kt, MathHints.kt and the helpers that
// ParentViewModel.regrade uses (withAnswer, mathLine). Same results as Kotlin (shared fixtures in
// test/fixtures/arithmetic-cases.json and math-hints-cases.json; the Kotlin SharedFixturesTest reads
// them too).
//
// - Numbers are BigInt, like BigInteger in Kotlin: grade 4 numbers in the millions are fine, and
//   very long numbers never lose digits.
// - "Long" values in MathHints are BigInt too. Why: a JS number loses digits above 2^53, Kotlin Long does not.
import type { MathItem } from "../../shared/api";
import { ktTrim, ktTrimStart, ktIsBlank } from "./kotlin-text";

export type MathVerdict = { kind: "CORRECT" } | { kind: "INCORRECT"; expected: string } | { kind: "CANNOT_PARSE" };

type Blank = MathItem["blank"];

const CORRECT: MathVerdict = { kind: "CORRECT" };
const CANNOT_PARSE: MathVerdict = { kind: "CANNOT_PARSE" };
const incorrect = (expected: string): MathVerdict => ({ kind: "INCORRECT", expected });

// ---------------------------------------------------------------------------------------------
// ArithmeticChecker
// ---------------------------------------------------------------------------------------------

type Op = "PLUS" | "MINUS" | "TIMES" | "DIVIDE";

/**
 * Grades short math items with code, without AI (port of ArithmeticChecker.check).
 * - + − × : on whole numbers.
 * - ARITHMETIC: `a op b = _`. FILL_BLANK: the blank can be LEFT, RIGHT or RESULT. COMPARE: `a _ b`.
 * - Anything else (fractions, decimals, units, division with a remainder) → CANNOT_PARSE.
 */
export function checkArithmetic(item: MathItem, type: string): MathVerdict {
  switch (type) {
    case "ARITHMETIC":
      return item.blank === "RESULT" ? checkEquation(item) : CANNOT_PARSE;
    case "FILL_BLANK":
      return checkEquation(item);
    case "COMPARE":
      return checkCompare(item);
    default:
      return CANNOT_PARSE;
  }
}

/** `left op right = result`, where the student wrote the `blank` part. */
function checkEquation(item: MathItem): MathVerdict {
  const op = parseOp(item.op);
  if (op === null) return CANNOT_PARSE;
  const left = parseNumber(item.left);
  if (left === null) return CANNOT_PARSE;
  const right = parseNumber(item.right);
  if (right === null) return CANNOT_PARSE;
  const result = parseNumber(item.result);
  if (result === null) return CANNOT_PARSE;
  let studentAnswer: bigint;
  let expected: bigint | null;
  switch (item.blank) {
    case "RESULT":
      studentAnswer = result;
      expected = apply(op, left, right);
      break;
    case "LEFT":
      studentAnswer = left;
      expected = solveLeft(op, right, result);
      break;
    case "RIGHT":
      studentAnswer = right;
      expected = solveRight(op, left, result);
      break;
    default:
      return CANNOT_PARSE;
  }
  if (expected !== null) {
    return studentAnswer === expected ? CORRECT : incorrect(expected.toString());
  }
  // No single whole-number answer. Some tasks accept any number, for example `_ × 0 = 0`.
  // So the student is right if their number makes the equation true. Otherwise AI grades it.
  return apply(op, left, right) === result ? CORRECT : CANNOT_PARSE;
}

/** `left _ right`: the student wrote the sign in `op`. */
function checkCompare(item: MathItem): MathVerdict {
  if (item.blank !== "OP" || !ktIsBlank(item.result)) return CANNOT_PARSE;
  const written = ktTrim(item.op);
  if (!COMPARE_SIGNS.has(written)) return CANNOT_PARSE;
  const left = parseNumber(item.left);
  if (left === null) return CANNOT_PARSE;
  const right = parseNumber(item.right);
  if (right === null) return CANNOT_PARSE;
  const expected = left > right ? ">" : left < right ? "<" : "=";
  return written === expected ? CORRECT : incorrect(expected);
}

const COMPARE_SIGNS = new Set([">", "<", "="]);

/** `a op b`, or null when the answer is not a whole number. Division must be exact. */
function apply(op: Op, a: bigint, b: bigint): bigint | null {
  switch (op) {
    case "PLUS":
      return a + b;
    case "MINUS":
      return a - b;
    case "TIMES":
      return a * b;
    case "DIVIDE":
      return exactDivide(a, b);
  }
}

/** `x op b = c` → the one whole-number x, or null if there is none or more than one. */
function solveLeft(op: Op, b: bigint, c: bigint): bigint | null {
  switch (op) {
    case "PLUS":
      return c - b;
    case "MINUS":
      return c + b;
    case "TIMES":
      return exactDivide(c, b);
    case "DIVIDE":
      return b === 0n ? null : c * b;
  }
}

/** `a op x = c` → the one whole-number x, or null if there is none or more than one. */
function solveRight(op: Op, a: bigint, c: bigint): bigint | null {
  switch (op) {
    case "PLUS":
      return c - a;
    case "MINUS":
      return a - c;
    case "TIMES":
      return exactDivide(c, a);
    case "DIVIDE": {
      // x = a : c, and x must not be 0 because the task divides by x.
      const x = exactDivide(a, c);
      return x !== null && x !== 0n ? x : null;
    }
  }
}

/** a : b when it has no remainder. Null for a remainder or for division by zero. */
function exactDivide(a: bigint, b: bigint): bigint | null {
  if (b === 0n) return null;
  // BigInt division truncates toward zero, like BigInteger.divideAndRemainder.
  return a % b === 0n ? a / b : null;
}

function parseOp(raw: string): Op | null {
  switch (ktTrim(raw)) {
    case "+":
      return "PLUS";
    case "-":
    case "−":
    case "–":
      return "MINUS";
    case "x":
    case "X":
    case "*":
    case "×":
      return "TIMES";
    case ":":
    case "÷":
    case "/":
      return "DIVIDE";
    default:
      return null;
  }
}

// A whole number: plain digits ("1250"), or groups of 3 digits split by "." or by spaces
// ("1.250", "1 250 000"), the Vietnamese way. A leading minus is allowed.
// A comma is never accepted: in Vietnamese "2,5" is a decimal number.
// `\d` is ASCII 0-9 in JS, like in Java regex.
const PLAIN = /^\d+$/;
const GROUPED_DOT = /^\d{1,3}(\.\d{3})+$/;
const GROUPED_SPACE = /^\d{1,3}( \d{3})+$/;
const MINUS_SIGNS = new Set(["-", "−", "–"]);

/** Parses a whole number as a child writes it, or returns null (port of ArithmeticChecker.parseNumber). */
export function parseNumber(raw: string): bigint | null {
  // No-break spaces come from copied or formatted text. Treat them as normal spaces.
  let text = ktTrim(raw.replaceAll(" ", " ").replaceAll(" ", " "));
  let negative = false;
  if (text.length > 0 && MINUS_SIGNS.has(text.charAt(0))) {
    negative = true;
    text = ktTrimStart(text.substring(1));
  }
  const valid = PLAIN.test(text) || GROUPED_DOT.test(text) || GROUPED_SPACE.test(text);
  if (!valid) return null;
  const value = BigInt(text.replace(/[^0-9]/g, ""));
  return negative ? -value : value;
}

// ---------------------------------------------------------------------------------------------
// ParentViewModel helpers (private there; CheckFlowViewModel has the same copies)
// ---------------------------------------------------------------------------------------------

/** Port of the math line the tablet shows (mathLine), for example "27 + 18 = 45" or "45 > 38". */
export function mathLine(item: MathItem, type: string): string {
  const left = ktTrim(item.left);
  const op = ktTrim(item.op);
  const right = ktTrim(item.right);
  if (type === "COMPARE" || item.blank === "OP") return `${left} ${op} ${right}`;
  return `${left} ${op} ${right} = ${ktTrim(item.result)}`;
}

/** Port of ParentViewModel.withAnswer: puts the typed answer into the blank part. null when it does not fit. */
export function withAnswer(item: MathItem, type: string, typed: string): MathItem | null {
  let blank: Blank;
  if (item.blank !== "NONE") blank = item.blank;
  else if (type === "COMPARE") blank = "OP";
  else if (type === "ARITHMETIC") blank = "RESULT";
  else return null;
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

// ---------------------------------------------------------------------------------------------
// MathHints
// ---------------------------------------------------------------------------------------------

/**
 * Port of MathHints.hintsFor: 3 ready-made hints in Vietnamese for a wrong short math item.
 * 1. gentle, 2. more direct (with the real digits), 3. a worked example with other numbers.
 * A hint never says the right answer: a hint that would show it is replaced by a safe one.
 */
export function hintsFor(item: MathItem, type: string): string[] {
  const blank = blankOf(item, type);
  const fallback = blank === "OP" ? COMPARE_FALLBACK : FALLBACK;
  // No single right answer (for example a division with a remainder): only general hints.
  const expected = expectedOf(item, blank);
  if (expected === null) return texts(fallback);
  const op = opOf(item.op);
  let draft: Draft | null;
  switch (blank) {
    case "OP":
      draft = compareDraft(item);
      break;
    case "RESULT":
      draft = op === null ? null : resultDraft(op, item, expected);
      break;
    case "LEFT":
    case "RIGHT":
      draft = op === null ? null : blankDraft(op, blank, item);
      break;
    default:
      draft = null;
  }
  if (draft === null) return texts(fallback);

  const taskNumbers = knownNumbers(item, blank);
  const expectedNumber = parseNumber(expected);
  if (expectedNumber !== null) taskNumbers.add(expectedNumber);
  const safe = (text: string) => !reveals(text, expected, item);
  const example = draft.examples.find(
    (ex) => ![...ex.numbers].some((n) => taskNumbers.has(n)) && safe(ex.text),
  );
  return [
    draft.gentle !== null && safe(draft.gentle) ? draft.gentle : fallback.gentle,
    draft.direct !== null && safe(draft.direct) ? draft.direct : fallback.direct,
    example?.text ?? fallback.example,
  ];
}

const OP_SIGN: Record<Op, string> = { PLUS: "+", MINUS: "−", TIMES: "×", DIVIDE: ":" };

/** Draft hints. A null hint is replaced by the fallback hint of the same level. */
interface Draft {
  gentle: string | null;
  direct: string | null;
  examples: Example[];
}

/** A worked example. `numbers` are its numbers that must differ from the task's numbers. */
interface Example {
  text: string;
  numbers: Set<bigint>;
}

function ex(text: string, ...nums: number[]): Example {
  return { text, numbers: new Set(nums.map((n) => BigInt(n))) };
}

interface Fallback {
  gentle: string;
  direct: string;
  example: string;
}

const texts = (f: Fallback) => [f.gentle, f.direct, f.example];

function opOf(raw: string): Op | null {
  return parseOp(raw);
}

/** The part the child wrote. For NONE we guess from the type, like the ViewModel does. */
function blankOf(item: MathItem, type: string): Blank {
  if (item.blank !== "NONE") return item.blank;
  if (type === "COMPARE") return "OP";
  if (type === "ARITHMETIC") return "RESULT";
  return "NONE";
}

/**
 * The right value of the blank: digits ("45") or a sign (">"). Null when the code cannot tell.
 * We put a dummy value in the blank, so the check works even when the child's part is not a number.
 */
function expectedOf(item: MathItem, blank: Blank): string | null {
  let probe: MathItem;
  switch (blank) {
    case "RESULT":
      probe = { ...item, result: "0", blank };
      break;
    case "LEFT":
      probe = { ...item, left: "0", blank };
      break;
    case "RIGHT":
      probe = { ...item, right: "0", blank };
      break;
    case "OP":
      probe = { ...item, op: "=", result: "", blank };
      break;
    default:
      return null;
  }
  const type = blank === "OP" ? "COMPARE" : "FILL_BLANK";
  const verdict = checkArithmetic(probe, type);
  switch (verdict.kind) {
    case "INCORRECT":
      return verdict.expected;
    case "CORRECT":
      return blank === "OP" ? "=" : "0";
    case "CANNOT_PARSE":
      return null;
  }
}

/** The numbers printed in the task (not the child's part). */
function knownNumbers(item: MathItem, blank: Blank): Set<bigint> {
  const parts: string[] = [];
  if (blank !== "LEFT") parts.push(item.left);
  if (blank !== "RIGHT") parts.push(item.right);
  if (blank !== "RESULT" && blank !== "OP") parts.push(item.result);
  const out = new Set<bigint>();
  for (const part of parts) {
    const n = parseNumber(part);
    if (n !== null) out.add(n);
  }
  return out;
}

// A number as we write it in hints: plain digits, or digits grouped with "." ("1.250").
const NUMBER_TOKEN = /\d{1,3}(?:\.\d{3})+(?!\d)|\d+/g;
// Java's `\s` (no UNICODE_CHARACTER_CLASS) is only these 6 characters. JS `\s` is wider.
const JAVA_SPACE = "[ \\t\\n\\x0B\\f\\r]*";

/** Like Regex.escape (Pattern.quote) in Kotlin: every character is literal. */
function escapeRegex(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\/-]/g, "\\$&");
}

/** True when `text` shows the answer: the expected number, or "45 > 38" for COMPARE. */
function reveals(text: string, expected: string, item: MathItem): boolean {
  if (COMPARE_SIGNS.has(expected)) {
    const left = escapeRegex(ktTrim(item.left));
    const right = escapeRegex(ktTrim(item.right));
    const flipped = escapeRegex(flip(expected));
    const sign = escapeRegex(expected);
    const forward = new RegExp(`(?<!\\d)${left}${JAVA_SPACE}${sign}${JAVA_SPACE}${right}(?!\\d)`);
    const backward = new RegExp(`(?<!\\d)${right}${JAVA_SPACE}${flipped}${JAVA_SPACE}${left}(?!\\d)`);
    return forward.test(text) || backward.test(text);
  }
  const answer = parseNumber(expected);
  if (answer === null) return false;
  for (const match of text.matchAll(NUMBER_TOKEN)) {
    if (parseNumber(match[0]) === answer) return true;
  }
  return false;
}

function flip(sign: string): string {
  if (sign === ">") return "<";
  if (sign === "<") return ">";
  return sign;
}

const LONG_LIMIT = 2n ** 61n;

/** Kotlin `BigInteger.toSmallLong()`: signum >= 0 and bitLength < 62, else null. */
function toSmallLong(n: bigint | null): bigint | null {
  return n !== null && n >= 0n && n < LONG_LIMIT ? n : null;
}

/** Kotlin `String.toLongOrNull()` for the digits that `expected` can hold. */
function toLongOrNull(text: string): bigint | null {
  if (!/^[+-]?\d+$/.test(text)) return null;
  const n = BigInt(text);
  return n >= -(2n ** 63n) && n < 2n ** 63n ? n : null;
}

const maxOf = (a: bigint, b: bigint) => (a > b ? a : b);
const minOf = (a: bigint, b: bigint) => (a < b ? a : b);

// ---------- a op b = ? ----------

function resultDraft(op: Op, item: MathItem, expected: string): Draft | null {
  const a = toSmallLong(parseNumber(item.left));
  if (a === null) return null;
  const b = toSmallLong(parseNumber(item.right));
  if (b === null) return null;
  const l = ktTrim(item.left);
  const r = ktTrim(item.right);
  switch (op) {
    case "PLUS":
      return plusDraft(a, b, l, r);
    case "MINUS":
      return minusDraft(a, b, l, r);
    case "TIMES":
      return timesDraft(a, b, l, r);
    case "DIVIDE":
      return divideDraft(a, b, l, r, toLongOrNull(expected));
  }
}

function plusDraft(a: bigint, b: bigint, l: string, r: string): Draft {
  if (a < 10n && b < 10n) {
    const big = maxOf(a, b);
    const small = minOf(a, b);
    const direct =
      a + b > 10n
        ? `Em tách ${small} để ${big} cộng thành 10 trước: ${big} + ${10n - big} = 10. ` +
          `Rồi em cộng thêm phần còn lại của ${small} nhé.`
        : `Em bắt đầu từ ${big} rồi đếm thêm ${small} bước nhé.`;
    return {
      gentle: `Em tính lại ${l} + ${r} thật chậm nhé. Em có thể đếm thêm trên ngón tay.`,
      direct,
      examples: PLUS_SMALL,
    };
  }
  const ua = a % 10n;
  const ub = b % 10n;
  const sum = ua + ub;
  const direct =
    sum >= 10n
      ? `Hàng đơn vị: ${ua} + ${ub} = ${sum}, em viết ${sum - 10n} và nhớ 1 sang hàng chục. Em đã cộng thêm 1 nhớ chưa?`
      : `Hàng đơn vị: ${ua} + ${ub} = ${sum}. Rồi em cộng tiếp từng hàng bên trái, nhớ thẳng cột nhé.`;
  const examples =
    maxOf(a, b) < 100n ? [...PLUS_TWO_DIGITS, ...PLUS_THREE_DIGITS] : [...PLUS_THREE_DIGITS, ...PLUS_TWO_DIGITS];
  return { gentle: "Em đặt tính thẳng cột, rồi cộng từ hàng đơn vị sang trái nhé.", direct, examples };
}

function minusDraft(a: bigint, b: bigint, l: string, r: string): Draft {
  if (a <= 20n && b < 10n) {
    const units = a % 10n;
    let direct: string;
    if (a <= 10n || units === 0n) direct = `Em nghĩ xem: ${r} cộng mấy thì bằng ${l}?`;
    else if (units < b) direct = `Em trừ về 10 trước: ${l} − ${units} = 10. Rồi em trừ tiếp phần còn lại của ${r} nhé.`;
    else direct = `Em chỉ cần trừ hàng đơn vị: ${units} − ${b}. Hàng chục giữ nguyên nhé.`;
    const examples = a <= 10n ? [...MINUS_COUNT_DOWN, ...MINUS_TEENS] : [...MINUS_TEENS, ...MINUS_COUNT_DOWN];
    return { gentle: `Em tính lại ${l} − ${r} thật chậm nhé. Em có thể đếm lùi.`, direct, examples };
  }
  const ua = a % 10n;
  const ub = b % 10n;
  const direct =
    ua < ub
      ? `Hàng đơn vị: ${ua} không trừ được ${ub}, nên em lấy ${ua + 10n} − ${ub}, rồi nhớ 1 sang hàng chục nhé.`
      : `Hàng đơn vị: ${ua} − ${ub} = ${ua - ub}. Rồi em trừ tiếp từng hàng bên trái nhé.`;
  const examples = a < 100n ? [...MINUS_TWO_DIGITS, ...MINUS_THREE_DIGITS] : [...MINUS_THREE_DIGITS, ...MINUS_TWO_DIGITS];
  return { gentle: "Em đặt tính thẳng cột, rồi trừ từ hàng đơn vị sang trái nhé.", direct, examples };
}

function timesDraft(a: bigint, b: bigint, l: string, r: string): Draft {
  if (a <= 10n && b <= 10n) {
    // In Vietnamese schools "a × b" means "a taken b times": 2 × 3 = 2 + 2 + 2.
    let direct: string | null;
    if (b >= 2n && b <= 5n) {
      direct = `${l} × ${r} là ${l} được lấy ${r} lần: ${Array<string>(Number(b)).fill(l).join(" + ")}.`;
    } else if (b > 5n) {
      direct = `Em tính ${l} × ${b - 1n} trước, rồi cộng thêm ${l} nhé.`;
    } else {
      direct = null;
    }
    return { gentle: `Em đọc lại bảng nhân ${l} nhé.`, direct, examples: TIMES_SMALL };
  }
  // One number has one digit: multiply the other number digit by digit.
  const pair: [bigint, bigint] | null = b < 10n ? [a, b] : a < 10n ? [b, a] : null;
  let direct: string;
  if (pair === null) {
    direct = `Em nhân ${l} với từng chữ số của ${r}, rồi cộng các kết quả lại nhé.`;
  } else {
    const [many, one] = pair;
    const units = many % 10n;
    const product = units * one;
    direct =
      product >= 10n
        ? `Hàng đơn vị: ${units} × ${one} = ${product}, em viết ${product % 10n} ` +
          `và nhớ ${product / 10n} sang hàng chục nhé.`
        : `Hàng đơn vị: ${units} × ${one} = ${product}. Rồi em nhân tiếp từng hàng bên trái nhé.`;
  }
  return {
    gentle: "Em đặt tính, rồi nhân từ hàng đơn vị sang trái. Nhớ cộng thêm phần nhớ nhé.",
    direct,
    examples: TIMES_BIG,
  };
}

function divideDraft(a: bigint, b: bigint, l: string, r: string, quotient: bigint | null): Draft {
  if (b <= 10n && quotient !== null && quotient <= 10n) {
    return {
      gentle: `Phép chia ngược với phép nhân. Em nhớ lại bảng nhân ${r} nhé.`,
      direct: `Em tìm xem số nào nhân với ${r} thì bằng ${l} nhé: ? × ${r} = ${l}.`,
      examples: DIVIDE_SMALL,
    };
  }
  let direct: string | null = null;
  if (b >= 1n && b <= 9n) {
    // The first digits of a that are big enough to divide by b.
    const digits = a.toString();
    let first = digits;
    for (let i = 0; i < digits.length; i++) {
      const prefix = digits.substring(0, i + 1);
      if (BigInt(prefix) >= b) {
        first = prefix;
        break;
      }
    }
    direct = `Em bắt đầu với ${first} : ${r} trước, rồi hạ chữ số tiếp theo xuống nhé.`;
  }
  return { gentle: `Em đặt tính, rồi chia lần lượt từ chữ số bên trái của ${l} nhé.`, direct, examples: DIVIDE_BIG };
}

// ---------- a op ? = c and ? op b = c ----------

function blankDraft(op: Op, blank: Blank, item: MathItem): Draft | null {
  const l = ktTrim(item.left);
  const r = ktTrim(item.right);
  const c = ktTrim(item.result);
  const known = blank === "LEFT" ? r : l;
  if (parseNumber(known) === null || parseNumber(c) === null) return null;
  let direct: string;
  switch (op) {
    case "PLUS":
      direct = `Muốn tìm số hạng chưa biết, em lấy ${c} − ${known} nhé.`;
      break;
    case "MINUS":
      direct = blank === "LEFT" ? `Muốn tìm số bị trừ, em lấy ${c} + ${r} nhé.` : `Muốn tìm số trừ, em lấy ${l} − ${c} nhé.`;
      break;
    case "TIMES":
      direct = `Muốn tìm thừa số chưa biết, em lấy ${c} : ${known} nhé.`;
      break;
    case "DIVIDE":
      direct = blank === "LEFT" ? `Muốn tìm số bị chia, em lấy ${c} × ${r} nhé.` : `Muốn tìm số chia, em lấy ${l} : ${c} nhé.`;
      break;
  }
  return {
    gentle: "Em thử đặt số của em vào chỗ trống, rồi tính lại xem phép tính có đúng không nhé.",
    direct,
    examples: FILL_PAIRS[op].map(([x, y]) => fillExample(op, blank, x, y)),
  };
}

/** A worked "find the missing number" example for `x op y = z`, with the blank at `blank`. */
function fillExample(op: Op, blank: Blank, x: number, y: number): Example {
  const z = op === "PLUS" ? x + y : op === "MINUS" ? x - y : op === "TIMES" ? x * y : Math.trunc(x / y);
  const s = OP_SIGN[op];
  const onLeft = blank === "LEFT";
  const equation = onLeft ? `? ${s} ${y} = ${z}` : `${x} ${s} ? = ${z}`;
  const missing = onLeft ? x : y;
  let inverse: string;
  switch (op) {
    case "PLUS":
      inverse = onLeft ? `${z} − ${y}` : `${z} − ${x}`;
      break;
    case "MINUS":
      inverse = onLeft ? `${z} + ${y}` : `${x} − ${z}`;
      break;
    case "TIMES":
      inverse = onLeft ? `${z} : ${y}` : `${z} : ${x}`;
      break;
    case "DIVIDE":
      inverse = onLeft ? `${z} × ${y}` : `${x} : ${z}`;
      break;
  }
  const text = `Ví dụ: ${equation}. Em lấy ${inverse} = ${missing}. Thử lại: ${x} ${s} ${y} = ${z}. Vậy số cần điền là ${missing}.`;
  return ex(text, x, y, z);
}

// ---------- a ? b (COMPARE) ----------

function compareDraft(item: MathItem): Draft | null {
  const a = parseNumber(item.left);
  if (a === null) return null;
  const b = parseNumber(item.right);
  if (b === null) return null;
  if (a < 0n || b < 0n) return null;
  const l = ktTrim(item.left);
  const r = ktTrim(item.right);
  const da = a.toString();
  const db = b.toString();
  let direct: string;
  if (da.length !== db.length) {
    direct =
      `Số ${l} có ${da.length} chữ số, số ${r} có ${db.length} chữ số. ` +
      "Số nào có nhiều chữ số hơn thì lớn hơn nhé.";
  } else if (da === db) {
    direct = `Em so sánh từng chữ số của ${l} và ${r} nhé. Các chữ số có giống nhau hết không?`;
  } else {
    let i = 0;
    while (da.charAt(i) === db.charAt(i)) i++;
    const same = i > 0 ? "Các chữ số bên trái giống nhau. " : "";
    direct =
      `${same}Em nhìn ${placeName(da.length - 1 - i)}: ${l} có ${da.charAt(i)}, ${r} có ${db.charAt(i)}. ` +
      `Em so sánh ${da.charAt(i)} và ${db.charAt(i)} nhé.`;
  }
  const examples = maxOf(a, b) < 100n ? COMPARE_SMALL : COMPARE_BIG;
  return {
    gentle: "Em so sánh hai số từ chữ số bên trái nhé. " + "Nhớ: đầu nhọn của dấu > hoặc < luôn chỉ vào số bé hơn.",
    direct,
    examples,
  };
}

function placeName(power: number): string {
  return PLACES[power] ?? "chữ số đầu tiên khác nhau";
}

const PLACES = [
  "hàng đơn vị",
  "hàng chục",
  "hàng trăm",
  "hàng nghìn",
  "hàng chục nghìn",
  "hàng trăm nghìn",
  "hàng triệu",
  "hàng chục triệu",
  "hàng trăm triệu",
];

// ---------- Fallbacks: no numbers, so they can never show the answer ----------

const FALLBACK: Fallback = {
  gentle: "Em đọc lại phép tính và tính lại thật chậm nhé.",
  direct: "Em làm lại từng bước. Xong rồi em thử lại bằng phép tính ngược nhé.",
  example: "Em đặt số của em vào phép tính, rồi kiểm tra xem phép tính có đúng không nhé.",
};

const COMPARE_FALLBACK: Fallback = {
  gentle: "Em so sánh hai số từ chữ số bên trái nhé.",
  direct: "Số nào có nhiều chữ số hơn thì lớn hơn. Nếu bằng nhau, em so sánh từng hàng từ trái sang phải nhé.",
  example: "Nhớ nhé: đầu nhọn của dấu > hoặc < luôn chỉ vào số bé hơn.",
};

// ---------- Worked examples. The first one with no task number in it is used. ----------

const PLUS_SMALL = [
  ex("Ví dụ: 8 + 5. Em tách 5 thành 2 và 3. 8 + 2 = 10, rồi 10 + 3 = 13. Vậy 8 + 5 = 13.", 8, 5, 13),
  ex("Ví dụ: 9 + 6. Em tách 6 thành 1 và 5. 9 + 1 = 10, rồi 10 + 5 = 15. Vậy 9 + 6 = 15.", 9, 6, 15),
  ex("Ví dụ: 7 + 4. Em tách 4 thành 3 và 1. 7 + 3 = 10, rồi 10 + 1 = 11. Vậy 7 + 4 = 11.", 7, 4, 11),
  ex(
    "Ví dụ: 5 + 9. Em đổi chỗ thành 9 + 5. Tách 5 thành 1 và 4. 9 + 1 = 10, rồi 10 + 4 = 14. Vậy 5 + 9 = 14.",
    5,
    9,
    14,
  ),
  ex("Ví dụ: 2 + 5. Em bắt đầu từ 5 rồi đếm thêm 2 bước: 6, 7. Vậy 2 + 5 = 7.", 2, 5, 7),
];

const PLUS_TWO_DIGITS = [
  ex(
    "Ví dụ: 36 + 25. Hàng đơn vị: 6 + 5 = 11, viết 1, nhớ 1. " +
      "Hàng chục: 3 + 2 = 5, thêm 1 nhớ là 6. Vậy 36 + 25 = 61.",
    36,
    25,
    61,
  ),
  ex(
    "Ví dụ: 48 + 17. Hàng đơn vị: 8 + 7 = 15, viết 5, nhớ 1. " +
      "Hàng chục: 4 + 1 = 5, thêm 1 nhớ là 6. Vậy 48 + 17 = 65.",
    48,
    17,
    65,
  ),
  ex(
    "Ví dụ: 29 + 34. Hàng đơn vị: 9 + 4 = 13, viết 3, nhớ 1. " +
      "Hàng chục: 2 + 3 = 5, thêm 1 nhớ là 6. Vậy 29 + 34 = 63.",
    29,
    34,
    63,
  ),
];

const PLUS_THREE_DIGITS = [
  ex(
    "Ví dụ: 256 + 137. Hàng đơn vị: 6 + 7 = 13, viết 3, nhớ 1. Hàng chục: 5 + 3 = 8, thêm 1 là 9, viết 9. " +
      "Hàng trăm: 2 + 1 = 3, viết 3. Vậy 256 + 137 = 393.",
    256,
    137,
    393,
  ),
  ex(
    "Ví dụ: 418 + 275. Hàng đơn vị: 8 + 5 = 13, viết 3, nhớ 1. Hàng chục: 1 + 7 = 8, thêm 1 là 9, viết 9. " +
      "Hàng trăm: 4 + 2 = 6, viết 6. Vậy 418 + 275 = 693.",
    418,
    275,
    693,
  ),
];

const MINUS_TEENS = [
  ex("Ví dụ: 13 − 5. Em tách 5 thành 3 và 2. 13 − 3 = 10, rồi 10 − 2 = 8. Vậy 13 − 5 = 8.", 13, 5, 8),
  ex("Ví dụ: 12 − 7. Em tách 7 thành 2 và 5. 12 − 2 = 10, rồi 10 − 5 = 5. Vậy 12 − 7 = 5.", 12, 7, 5),
  ex("Ví dụ: 16 − 9. Em tách 9 thành 6 và 3. 16 − 6 = 10, rồi 10 − 3 = 7. Vậy 16 − 9 = 7.", 16, 9, 7),
  ex("Ví dụ: 14 − 5. Em tách 5 thành 4 và 1. 14 − 4 = 10, rồi 10 − 1 = 9. Vậy 14 − 5 = 9.", 14, 5, 9),
];

const MINUS_COUNT_DOWN = [
  ex("Ví dụ: 9 − 4. Em đếm lùi 4 bước từ 9: 8, 7, 6, 5. Vậy 9 − 4 = 5.", 9, 4, 5),
  ex("Ví dụ: 7 − 3. Em đếm lùi 3 bước từ 7: 6, 5, 4. Vậy 7 − 3 = 4.", 7, 3, 4),
  ex("Ví dụ: 8 − 2. Em đếm lùi 2 bước từ 8: 7, 6. Vậy 8 − 2 = 6.", 8, 2, 6),
];

const MINUS_TWO_DIGITS = [
  ex(
    "Ví dụ: 52 − 17. Hàng đơn vị: 2 không trừ được 7, lấy 12 − 7 = 5, viết 5, nhớ 1. " +
      "Hàng chục: 1 thêm 1 là 2, 5 − 2 = 3, viết 3. Vậy 52 − 17 = 35.",
    52,
    17,
    35,
  ),
  ex(
    "Ví dụ: 71 − 26. Hàng đơn vị: 1 không trừ được 6, lấy 11 − 6 = 5, viết 5, nhớ 1. " +
      "Hàng chục: 2 thêm 1 là 3, 7 − 3 = 4, viết 4. Vậy 71 − 26 = 45.",
    71,
    26,
    45,
  ),
  ex(
    "Ví dụ: 64 − 38. Hàng đơn vị: 4 không trừ được 8, lấy 14 − 8 = 6, viết 6, nhớ 1. " +
      "Hàng chục: 3 thêm 1 là 4, 6 − 4 = 2, viết 2. Vậy 64 − 38 = 26.",
    64,
    38,
    26,
  ),
];

const MINUS_THREE_DIGITS = [
  ex(
    "Ví dụ: 534 − 218. Hàng đơn vị: 4 không trừ được 8, lấy 14 − 8 = 6, viết 6, nhớ 1. " +
      "Hàng chục: 1 thêm 1 là 2, 3 − 2 = 1, viết 1. Hàng trăm: 5 − 2 = 3, viết 3. Vậy 534 − 218 = 316.",
    534,
    218,
    316,
  ),
  ex(
    "Ví dụ: 725 − 341. Hàng đơn vị: 5 − 1 = 4, viết 4. Hàng chục: 2 không trừ được 4, " +
      "lấy 12 − 4 = 8, viết 8, nhớ 1. Hàng trăm: 3 thêm 1 là 4, 7 − 4 = 3, viết 3. Vậy 725 − 341 = 384.",
    725,
    341,
    384,
  ),
];

const TIMES_SMALL = [
  ex("Ví dụ: 4 × 3 là 4 được lấy 3 lần: 4 + 4 + 4 = 12. Vậy 4 × 3 = 12.", 4, 3, 12),
  ex("Ví dụ: 5 × 4 là 5 được lấy 4 lần: 5 + 5 + 5 + 5 = 20. Vậy 5 × 4 = 20.", 5, 4, 20),
  ex("Ví dụ: 3 × 5 là 3 được lấy 5 lần: 3 + 3 + 3 + 3 + 3 = 15. Vậy 3 × 5 = 15.", 3, 5, 15),
  ex("Ví dụ: 7 × 2 là 7 được lấy 2 lần: 7 + 7 = 14. Vậy 7 × 2 = 14.", 7, 2, 14),
];

const TIMES_BIG = [
  ex(
    "Ví dụ: 23 × 4. Hàng đơn vị: 3 × 4 = 12, viết 2, nhớ 1. " +
      "Hàng chục: 2 × 4 = 8, thêm 1 là 9, viết 9. Vậy 23 × 4 = 92.",
    23,
    4,
    92,
  ),
  ex(
    "Ví dụ: 16 × 3. Hàng đơn vị: 6 × 3 = 18, viết 8, nhớ 1. " +
      "Hàng chục: 1 × 3 = 3, thêm 1 là 4, viết 4. Vậy 16 × 3 = 48.",
    16,
    3,
    48,
  ),
  ex(
    "Ví dụ: 127 × 3. Hàng đơn vị: 7 × 3 = 21, viết 1, nhớ 2. Hàng chục: 2 × 3 = 6, thêm 2 là 8, viết 8. " +
      "Hàng trăm: 1 × 3 = 3, viết 3. Vậy 127 × 3 = 381.",
    127,
    3,
    381,
  ),
];

const DIVIDE_SMALL = [
  ex("Ví dụ: 20 : 4. Em nhớ bảng nhân 4: 4 × 5 = 20. Vậy 20 : 4 = 5.", 20, 4, 5),
  ex("Ví dụ: 18 : 3. Em nhớ bảng nhân 3: 3 × 6 = 18. Vậy 18 : 3 = 6.", 18, 3, 6),
  ex("Ví dụ: 14 : 2. Em nhớ bảng nhân 2: 2 × 7 = 14. Vậy 14 : 2 = 7.", 14, 2, 7),
  ex("Ví dụ: 45 : 5. Em nhớ bảng nhân 5: 5 × 9 = 45. Vậy 45 : 5 = 9.", 45, 5, 9),
];

const DIVIDE_BIG = [
  ex("Ví dụ: 84 : 4. Lấy 8 : 4 = 2, viết 2. Hạ 4, lấy 4 : 4 = 1, viết 1. Vậy 84 : 4 = 21.", 84, 4, 21),
  ex("Ví dụ: 96 : 3. Lấy 9 : 3 = 3, viết 3. Hạ 6, lấy 6 : 3 = 2, viết 2. Vậy 96 : 3 = 32.", 96, 3, 32),
  ex(
    "Ví dụ: 72 : 3. Lấy 7 : 3 được 2, viết 2. 2 × 3 = 6, 7 − 6 = 1. " +
      "Hạ 2 được 12, lấy 12 : 3 = 4, viết 4. Vậy 72 : 3 = 24.",
    72,
    3,
    24,
  ),
];

/** Number pairs (x, y) for "find the missing number" examples. `x op y` is always a whole number. */
const FILL_PAIRS: Record<Op, [number, number][]> = {
  PLUS: [
    [20, 12],
    [15, 24],
    [36, 17],
  ],
  MINUS: [
    [45, 12],
    [38, 15],
    [60, 25],
  ],
  TIMES: [
    [4, 6],
    [3, 7],
    [5, 8],
  ],
  DIVIDE: [
    [24, 4],
    [35, 5],
    [18, 2],
  ],
};

const COMPARE_SMALL = [
  ex("Ví dụ: so sánh 52 và 57. Hàng chục đều là 5. Hàng đơn vị: 2 bé hơn 7. Vậy 52 < 57.", 52, 57),
  ex("Ví dụ: so sánh 63 và 36. Hàng chục: 6 lớn hơn 3. Vậy 63 > 36.", 63, 36),
  ex("Ví dụ: so sánh 105 và 98. Số 105 có 3 chữ số, số 98 có 2 chữ số. Vậy 105 > 98.", 105, 98),
];

const COMPARE_BIG = [
  ex(
    "Ví dụ: so sánh 4512 và 4521. Hàng nghìn và hàng trăm giống nhau. Hàng chục: 1 bé hơn 2. Vậy 4512 < 4521.",
    4512,
    4521,
  ),
  ex("Ví dụ: so sánh 105 và 98. Số 105 có 3 chữ số, số 98 có 2 chữ số. Vậy 105 > 98.", 105, 98),
  ex("Ví dụ: so sánh 63 và 36. Hàng chục: 6 lớn hơn 3. Vậy 63 > 36.", 63, 36),
];
