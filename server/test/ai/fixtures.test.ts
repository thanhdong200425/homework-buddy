// Runs the shared fixture files (test/fixtures/*.json). The Kotlin SharedFixturesTest reads the same
// streak, arithmetic and math-hints files, so the TS ports and the tablet code give the same results.
import { describe, expect, it } from "vitest";
import type { MathItem } from "../../src/shared/api";
import { groundedItems, normalize } from "../../src/worker/ai/grounding";
import { checkArithmetic, hintsFor, mathLine, parseNumber, withAnswer } from "../../src/worker/grading/arithmetic";
import { currentStreak, vietnamDate } from "../../src/worker/stats/streak";
import arithmetic from "../fixtures/arithmetic-cases.json";
import grounding from "../fixtures/grounding-cases.json";
import hints from "../fixtures/math-hints-cases.json";
import streak from "../fixtures/streak-cases.json";

const asItem = (item: { left: string; op: string; right: string; result: string; blank: string }) => item as MathItem;

describe("streak-cases.json", () => {
  it.each(streak.current.map((c) => [c.note, c] as const))("current: %s", (_note, c) => {
    expect(currentStreak(new Set(c.doneDays), c.today)).toBe(c.expected);
  });

  it.each(streak.doneDays.map((c) => [c.note, c] as const))("doneDays: %s", (_note, c) => {
    const doneDays = new Set(c.completedAt.map((at) => vietnamDate(new Date(at))));
    expect([...doneDays].sort()).toEqual([...c.expected].sort());
    expect(currentStreak(doneDays, vietnamDate(new Date(c.now)))).toBe(c.expectedStreak);
  });

  it("throws on a bad date (a bug in the caller)", () => {
    expect(() => currentStreak(new Set(["2026-02-31"]), "2026-03-01")).toThrow();
    expect(() => currentStreak(new Set(["2026-11-9"]), "2026-11-10")).toThrow();
  });
});

describe("arithmetic-cases.json", () => {
  it.each(arithmetic.check.map((c) => [c.note, c] as const))("check: %s", (_note, c) => {
    expect(checkArithmetic(asItem(c.item), c.type)).toEqual(c.expected);
  });

  it.each(arithmetic.parseNumber.map((c) => [c.note, c] as const))("parseNumber: %s", (_note, c) => {
    const parsed = parseNumber(c.text);
    expect(parsed === null ? null : parsed.toString()).toBe(c.expected);
  });

  it.each(arithmetic.withAnswer.map((c) => [c.note, c] as const))("withAnswer: %s", (_note, c) => {
    expect(withAnswer(asItem(c.item), c.type, c.answer)).toEqual(c.expected);
  });

  it.each(arithmetic.mathLine.map((c) => [c.note, c] as const))("mathLine: %s", (_note, c) => {
    expect(mathLine(asItem(c.item), c.type)).toBe(c.expected);
  });
});

describe("math-hints-cases.json", () => {
  it.each(hints.cases.map((c) => [c.note, c] as const))("%s", (_note, c) => {
    expect(hintsFor(asItem(c.item), c.type)).toEqual(c.expected);
  });

  it("every case has 3 different, non-blank hints", () => {
    for (const c of hints.cases) {
      expect(c.expected).toHaveLength(3);
      expect(new Set(c.expected).size).toBe(3);
      for (const hint of c.expected) expect(hint.trim()).not.toBe("");
    }
  });

  // Same checks as MathHintsTest.kt: a hint never shows the answer.
  const neverSays = (answer: string, list: string[]) => {
    const pattern = new RegExp(`(?<!\\d)${answer.replace(".", "\\.")}(?!\\d)`);
    for (const hint of list) expect(pattern.test(hint), hint).toBe(false);
  };
  const a = (l: string, op: string, r: string, res: string) => hintsFor({ left: l, op, right: r, result: res, blank: "RESULT" }, "ARITHMETIC");

  it("hints never say the answer", () => {
    neverSays("45", a("27", "+", "18", "35"));
    neverSays("15", a("7", "+", "8", "16"));
    neverSays("28", a("45", "−", "17", "32"));
    neverSays("8", a("15", "-", "7", "9"));
    neverSays("42", a("6", "x", "7", "48"));
    neverSays("92", a("23", "×", "4", "82"));
    neverSays("7", a("56", ":", "8", "6"));
    neverSays("21", a("84", ":", "4", "22"));
    neverSays("15", hintsFor({ left: "35", op: "+", right: "25", result: "50", blank: "RIGHT" }, "FILL_BLANK"));
    neverSays("42", hintsFor({ left: "18", op: "-", right: "12", result: "30", blank: "LEFT" }, "FILL_BLANK"));
    neverSays("1625", a("1.250", "+", "375", "1.525"));
    neverSays("1.625", a("1.250", "+", "375", "1.525"));
  });

  it("compare hints never show the right sign", () => {
    const list = hintsFor({ left: "45", op: "<", right: "38", result: "", blank: "OP" }, "COMPARE");
    for (const hint of list) {
      expect(hint).not.toContain("45 > 38");
      expect(hint).not.toContain("38 < 45");
    }
    expect(list[1]).toContain("hàng chục");
  });
});

describe("grounding-cases.json", () => {
  it.each(grounding.normalize.map((c) => [c.note, c] as const))("normalize: %s", (_note, c) => {
    expect(normalize(c.text)).toBe(c.expected);
  });

  it.each(grounding.ground.map((c) => [c.note, c] as const))("ground: %s", (_note, c) => {
    const items = c.items.map((item) => ({ ...item, origin: item.origin as "BOOK" | "GENERATED" }));
    const kept = groundedItems({ sourceText: c.sourceText, items });
    expect(kept).toEqual(c.expectedKept.map((i) => items[i]));
  });
});
