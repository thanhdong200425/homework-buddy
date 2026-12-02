// The code check of math variants (CONTRACT.md §18): evaluateExpression and checkMathVariant.
import { checkMathVariant, evaluateExpression, lastNumber } from "../../src/worker/ai/math-check";

describe("evaluateExpression", () => {
  it.each([
    ["27 + 18", 45],
    ["45 - 18", 27],
    ["6 × 7", 42],
    ["6 x 7", 42],
    ["6 * 7", 42],
    ["56 : 7", 8],
    ["56 ÷ 7", 8],
    ["56 / 7", 8],
    ["(45 - 18) × 2", 54],
    ["2 + 3 × 4", 14],
    ["(2 + 3) × 4", 20],
    ["100 - 20 - 30", 50],
    ["((8))", 8],
    ["1.250 + 750", 2000],
    ["2.000 : 4", 500],
    ["0 × 9", 0],
    ["10 − 4", 6], // the Unicode minus sign
    ["  12  ", 12],
  ])("%s = %d", (expr, value) => {
    expect(evaluateExpression(expr)).toBe(value);
  });

  it.each([
    ["", "empty"],
    ["   ", "only spaces"],
    ["7 : 2", "not exact division"],
    ["5 : 0", "division by 0"],
    ["3 - 5", "negative result"],
    ["3 - 5 + 4", "a negative step"],
    ["-3 + 5", "unary minus"],
    ["3 + a", "a letter"],
    ["3 + 4 = 7", "an equals sign"],
    ["2,5 + 1", "a decimal comma"],
    ["2.5 + 1", "a decimal dot"],
    ["(3 + 4", "no closing parenthesis"],
    ["3 + 4)", "an extra parenthesis"],
    ["3 4", "two numbers"],
    ["3 +", "a missing number"],
    ["× 3", "a missing left number"],
    ["99999999999 × 99999999999", "too large"],
  ])("%s → null (%s)", (expr) => {
    expect(evaluateExpression(expr)).toBeNull();
  });
});

describe("lastNumber", () => {
  it.each([
    ["Có tất cả 18 cái bút.", 18],
    ["45 - 18 = 27", 27],
    ["1.250 đồng", 1250],
    ["8", 8],
  ])("%s → %d", (answer, value) => {
    expect(lastNumber(answer)).toBe(value);
  });

  it("null without a number, or when the last number is a decimal", () => {
    expect(lastNumber("Bằng nhau")).toBeNull();
    expect(lastNumber("Nặng 2,5 kg")).toBeNull();
  });
});

describe("checkMathVariant", () => {
  const Q = "Có 45 quả cam, bán đi 18 quả. Sau đó số cam còn lại được nhân 2. Có bao nhiêu quả?";

  it("READY when the result equals the last number in the answer and every number comes from the question", () => {
    expect(checkMathVariant({ question: Q, answer: "Có tất cả 54 quả cam.", expression: "(45 - 18) × 2" })).toBe("READY");
    expect(checkMathVariant({ question: "Mẹ có 1.000 đồng, được thêm 250 đồng.", answer: "1.250", expression: "1000 + 250" })).toBe("READY");
    // The same number twice in the expression needs it only once in the question.
    expect(checkMathVariant({ question: "7 + 7 = ?", answer: "14", expression: "7 + 7" })).toBe("READY");
  });

  it("DROP when the numbers differ, or the expression is not valid", () => {
    expect(checkMathVariant({ question: Q, answer: "Có tất cả 55 quả cam.", expression: "(45 - 18) × 2" })).toBe("DROP");
    expect(checkMathVariant({ question: "7 : 2 = ?", answer: "Có 3 quả.", expression: "7 : 2" })).toBe("DROP");
    expect(checkMathVariant({ question: "3 + 4 = ?", answer: "Bằng nhau.", expression: "3 + 4" })).toBe("DROP");
    expect(checkMathVariant({ question: "3 + 4 = ?", answer: "7", expression: "3 + four" })).toBe("DROP");
    expect(checkMathVariant({ question: "53 = ?", answer: "50", expression: "53" })).toBe("DROP");
  });

  it("PENDING when the expression is empty (the parent reviews it)", () => {
    expect(checkMathVariant({ question: "Hình tam giác có mấy cạnh?", answer: "Hình tam giác có 3 cạnh.", expression: "" })).toBe("PENDING");
    expect(checkMathVariant({ question: "?", answer: "5", expression: "   " })).toBe("PENDING");
  });

  it("PENDING when the expression has no operator (one number only)", () => {
    expect(checkMathVariant({ question: "36 + 17 = ?", answer: "53", expression: "53" })).toBe("PENDING");
    expect(checkMathVariant({ question: "36 + 17 = ?", answer: "53", expression: "(53)" })).toBe("PENDING");
  });

  it("PENDING when a number of the expression is not in the question", () => {
    // The question says "mười", not 10: the code cannot prove the calculation.
    expect(checkMathVariant({ question: "Có mười cái kẹo, ăn 4 cái. Còn mấy cái?", answer: "Còn 6 cái.", expression: "10 - 4" })).toBe("PENDING");
    // Another calculation with the same result.
    expect(checkMathVariant({ question: "36 + 17 = ?", answer: "53", expression: "50 + 3" })).toBe("PENDING");
    // "1.000" in the question is 1000; "1,5" is a decimal and is not a whole number.
    expect(checkMathVariant({ question: "Có 1,5 lít và 1.000 ml.", answer: "1001", expression: "1000 + 1" })).toBe("PENDING");
    expect(checkMathVariant({ question: "Có 1.000 ml, thêm 5 ml.", answer: "1005", expression: "1.000 + 5" })).toBe("READY");
  });
});
