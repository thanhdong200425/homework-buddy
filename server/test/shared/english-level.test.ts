// englishLevel and the markup parser (CONTRACT.md §19).
// The level examples are the same as the tablet test (SpokenTextTest), so both sides keep the same rule.
import { englishLevel, hasChoice, hasVietnamese, parseMarkup } from "../../src/shared/english-level";

describe("englishLevel (shared examples with the tablet)", () => {
  const cases: [string, string, number][] = [
    ["{chon:Monday|Sunday|Friday} Em nghe được từ nào? {nghe:Monday}", "Monday", 1],
    ["{en:Monday} nghĩa là gì?", "thứ Hai", 2],
    ["\"Thứ Hai\" tiếng Anh là từ gì?", "Monday", 3],
    ["Sắp xếp thành câu: {en:time / it / What / is}", "What time is it", 4],
    ["{chon:on}", "on", 3], // 1 option is not valid markup
    ["{en:abc", "abc", 3], // a broken brace is plain text
    ["q", "Good\u00A0morning teacher", 4], // a no-break space counts as a space
  ];
  it.each(cases)("%s / %s → %i", (question, answer, level) => {
    expect(englishLevel(question, answer)).toBe(level);
  });

  it("more cases: 2 or 4 options, 5 options, a Vietnamese question with an English answer, word counts", () => {
    expect(englishLevel("Chọn từ đúng: {en:I play football ___ Sundays.} {chon:on|in|at}", "on")).toBe(1);
    expect(englishLevel("{chon:yes|no}", "yes")).toBe(1);
    expect(englishLevel("{chon:a|b|c|d}", "a")).toBe(1);
    expect(englishLevel("{chon:a|b|c|d|e}", "a")).toBe(3);
    expect(englishLevel("Cô hỏi: {nghe:What time do you get up?} Em trả lời.", "I get up at *")).toBe(4);
    expect(englishLevel("q", "good morning")).toBe(3);
    expect(englishLevel("q", "  ")).toBe(3);
  });
});

describe("hasVietnamese", () => {
  it("finds Vietnamese letters and tone marks, in NFC and NFD", () => {
    expect(hasVietnamese("thứ Hai")).toBe(true);
    expect(hasVietnamese("thứ Hai".normalize("NFD"))).toBe(true);
    for (const word of ["ăn", "ÂM", "đi", "Đỏ", "êm", "ô", "ơn", "ư", "quả", "táo", "lá", "mẹ", "bà", "ngã"]) {
      expect(hasVietnamese(word)).toBe(true);
    }
  });

  it("English words have none; Vietnamese without marks is a known weakness", () => {
    expect(hasVietnamese("Monday")).toBe(false);
    expect(hasVietnamese("What time is it?")).toBe(false);
    expect(hasVietnamese("I'm nine years old.")).toBe(false);
    expect(hasVietnamese("ba")).toBe(false);
  });
});

describe("parseMarkup", () => {
  it("plain text only", () => {
    expect(parseMarkup("Câu hỏi?")).toEqual([{ kind: "plain", text: "Câu hỏi?" }]);
    expect(parseMarkup("")).toEqual([]);
  });

  it("mixed parts, trimmed bodies", () => {
    expect(parseMarkup("🎧 Cô hỏi: {nghe:What time is it?} Em chọn: {chon: six | seven |eight} và {en: clock }.")).toEqual([
      { kind: "plain", text: "🎧 Cô hỏi: " },
      { kind: "nghe", text: "What time is it?" },
      { kind: "plain", text: " Em chọn: " },
      { kind: "chon", options: ["six", "seven", "eight"] },
      { kind: "plain", text: " và " },
      { kind: "en", text: "clock" },
      { kind: "plain", text: "." },
    ]);
  });

  it("broken or invalid markup stays plain text", () => {
    expect(parseMarkup("{en:abc")).toEqual([{ kind: "plain", text: "{en:abc" }]);
    expect(parseMarkup("a {chon:on} b")).toEqual([{ kind: "plain", text: "a {chon:on} b" }]);
    expect(parseMarkup("{chon:a||b}")).toEqual([{ kind: "plain", text: "{chon:a||b}" }]);
    expect(parseMarkup("{en:}")).toEqual([{ kind: "plain", text: "{en:}" }]);
    expect(parseMarkup("{fr:bonjour}")).toEqual([{ kind: "plain", text: "{fr:bonjour}" }]);
    expect(parseMarkup("{en:{nghe:x}}")).toEqual([
      { kind: "plain", text: "{en:" },
      { kind: "nghe", text: "x" },
      { kind: "plain", text: "}" },
    ]);
  });

  it("hasChoice needs 2 to 4 options", () => {
    expect(hasChoice("{chon:a|b}")).toBe(true);
    expect(hasChoice("{chon:a}")).toBe(false);
    expect(hasChoice("{chon:a|b|c|d|e}")).toBe(false);
    expect(hasChoice("chon: a|b")).toBe(false);
  });
});
