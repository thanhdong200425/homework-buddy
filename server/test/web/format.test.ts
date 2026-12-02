// @vitest-environment jsdom
import {
  addDays,
  formatTimeDate,
  formatUsd,
  formatUsdPrecise,
  formatVnd,
  formatWhen,
  friendEmoji,
  groupThousands,
  mathLine,
  originText,
  photoLabels,
  reasonText,
  stripMarkup,
  vnDay,
} from "../../src/web/format";

describe("format helpers", () => {
  it("friendEmoji: one emoji per zodiac friend (CONTRACT.md §20), null when the child has no friend yet", () => {
    expect(friendEmoji("TIGER")).toBe("🐯");
    expect(friendEmoji("CAT")).toBe("🐱");
    expect(friendEmoji("PIG")).toBe("🐷");
    expect(friendEmoji(null)).toBeNull();
  });

  it("shows times in Vietnam time (UTC+7)", () => {
    const now = new Date("2026-11-12T10:00:00.000Z");
    expect(formatTimeDate("2026-11-12T02:05:00.000Z", now)).toBe("09:05 12/11");
    expect(formatTimeDate("2025-03-01T20:00:00.000Z", now)).toBe("03:00 02/03/2025");
    // 18:30 UTC on the 11th is already the 12th in Vietnam.
    expect(vnDay(new Date("2026-11-11T18:30:00.000Z"))).toBe("2026-11-12");
    expect(formatWhen("2026-11-11T18:30:00.000Z", now)).toBe("Hôm nay 01:30");
    expect(formatWhen("2026-11-11T08:00:00.000Z", now)).toBe("Hôm qua 15:00");
    expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
  });

  it("formats money like ParentFormat.kt", () => {
    expect(formatUsd(0)).toBe("$0.00");
    expect(formatUsd(4_999)).toBe("< $0.01");
    expect(formatUsd(5_000)).toBe("$0.01");
    expect(formatUsd(1_234_567)).toBe("$1.23");
    expect(formatUsdPrecise(31_250)).toBe("$0.0313");
    expect(formatVnd(123_456)).toBe("≈ 3.200đ");
    expect(formatVnd(1)).toBe("< 100đ");
    expect(groupThousands(1_234_567)).toBe("1.234.567");
  });

  it("numbers photos per kind", () => {
    expect(photoLabels([{ kind: "TASK" }, { kind: "ANSWER" }, { kind: "ANSWER" }, { kind: "FIX" }])).toEqual([
      "Ảnh đề bài",
      "Ảnh bài làm 1",
      "Ảnh bài làm 2",
      "Ảnh em chụp lại",
    ]);
  });

  it("has texts for the similar origin and the explain reason (CONTRACT.md §16)", () => {
    expect(originText("SIMILAR")).toBe("Câu tương tự");
    expect(originText("PARENT")).toBe("Anh/chị thêm");
    expect(reasonText("REVIEW_EXPLAIN")).toBe("Em nhờ giải thích câu ôn bài");
    expect(reasonText("KID_ASKED")).toBe('Em bấm "Gọi anh/chị"');
  });

  it("writes the math line like the tablet", () => {
    expect(mathLine({ left: "27", op: "+", right: "18", result: "45", blank: "RESULT" }, "ARITHMETIC")).toBe("27 + 18 = 45");
    expect(mathLine({ left: "45", op: ">", right: "38", result: "", blank: "OP" }, "COMPARE")).toBe("45 > 38");
  });
});

describe("stripMarkup (CONTRACT §19)", () => {
  it("shows the markup as plain text", () => {
    expect(stripMarkup("{en:Monday} nghĩa là gì?")).toBe("Monday nghĩa là gì?");
    expect(stripMarkup("Em nghe được từ nào? {nghe:Monday} {chon:Monday|Sunday|Friday}")).toBe(
      "Em nghe được từ nào? 🎧 Monday [Monday / Sunday / Friday]",
    );
    expect(stripMarkup("Chọn từ đúng: {en:I play football ___ Sundays.} {chon:on|in|at}")).toBe(
      "Chọn từ đúng: I play football ___ Sundays. [on / in / at]",
    );
  });

  it("leaves text without markup and broken braces unchanged", () => {
    expect(stripMarkup("25 + 13 = ?")).toBe("25 + 13 = ?");
    expect(stripMarkup("")).toBe("");
    expect(stripMarkup("{en:abc")).toBe("{en:abc");
    expect(stripMarkup("{chon:on} và {chon:a|b|c|d|e}")).toBe("{chon:on} và {chon:a|b|c|d|e}");
    expect(stripMarkup("Tập hợp {1, 2, 3}")).toBe("Tập hợp {1, 2, 3}");
  });
});
