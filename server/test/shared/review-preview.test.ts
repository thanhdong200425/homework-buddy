// previewReviewQueue (the web "Ôn hôm nay" tab): due cards, then bonus cards (CONTRACT.md §18).
// The bonus cases and the English order cases are the same examples as ReviewSchedulerTest on the tablet.
import { bonusSlots, isBonusCandidate, type PreviewCandidate, previewReviewQueue, sessionLevel } from "../../src/shared/review-preview";

const TODAY = 20_500;

function due(id: string, over: Partial<PreviewCandidate> = {}): PreviewCandidate {
  return {
    id,
    lessonId: "l1",
    lessonTitle: "Bài 1",
    subject: "TOAN",
    question: `Câu ${id}`,
    answer: `Đáp án ${id}`,
    dueDate: null,
    lastResultCorrect: null,
    createdOrder: 0,
    queue: { itemId: id, retired: false, skipRevision: 0, skippedRevision: 0 },
    ...over,
  };
}

/** A retired item that is a bonus candidate unless [over] changes a rule. */
function retired(id: string, over: Partial<PreviewCandidate> = {}): PreviewCandidate {
  return due(id, {
    dueDate: TODAY - 2,
    lastResultCorrect: true,
    everWrong: true,
    bonusDate: null,
    hasReadyVariant: true,
    queue: { itemId: id, retired: true, skipRevision: 0, skippedRevision: 0, retiredByParent: false },
    ...over,
  });
}

const rows = (q: ReturnType<typeof previewReviewQueue>) => q.items.map((i) => [i.id, i.nextPosition, i.bonus ?? false]);

describe("bonus cards (CONTRACT.md §18)", () => {
  it("slots = 5 − due − answered today, at least 0", () => {
    expect(bonusSlots(2, 1)).toBe(2);
    expect(bonusSlots(0, 0)).toBe(5);
    expect(bonusSlots(5, 0)).toBe(0);
    expect(bonusSlots(4, 3)).toBe(0);
  });

  it("2 due + 1 answered today → 2 bonus cards after the due cards, oldest due date first", () => {
    const queue = previewReviewQueue(
      [due("d1"), due("d2"), retired("b3", { dueDate: TODAY - 1 }), retired("b1", { dueDate: TODAY - 5 }), retired("b2", { dueDate: TODAY - 3 })],
      TODAY,
      1,
    );
    expect(rows(queue)).toEqual([
      ["d1", 1, false],
      ["d2", 2, false],
      ["b1", 3, true],
      ["b2", 4, true],
    ]);
  });

  it("same due date: created order, then id", () => {
    const queue = previewReviewQueue(
      [retired("bz", { createdOrder: 1 }), retired("bb", { createdOrder: 2 }), retired("ba", { createdOrder: 1 })],
      TODAY,
    );
    expect(queue.items.map((i) => i.id)).toEqual(["ba", "bz", "bb"]);
  });

  it("5 due cards → no bonus card", () => {
    const queue = previewReviewQueue([...["a", "b", "c", "d", "e"].map((id) => due(id)), retired("b1")], TODAY);
    expect(queue.items.some((i) => i.bonus)).toBe(false);
  });

  it("a skipped due card does not use a slot", () => {
    const skipped = due("s1", { queue: { itemId: "s1", retired: false, skipRevision: 1, skippedRevision: 0 } });
    const queue = previewReviewQueue([skipped, due("d1"), due("d2"), due("d3"), due("d4"), retired("b1")], TODAY);
    expect(rows(queue)).toEqual([
      ["d1", 1, false],
      ["d2", 2, false],
      ["d3", 3, false],
      ["d4", 4, false],
      ["s1", null, false],
      ["b1", 5, true],
    ]);
  });

  it("each rule leaves an item out", () => {
    const base = retired("ok");
    const out: [string, PreviewCandidate][] = [
      ["retired by the parent", retired("x", { queue: { itemId: "x", retired: true, skipRevision: 0, skippedRevision: 0, retiredByParent: true } })],
      ["a bonus card before", retired("x", { bonusDate: TODAY - 1 })],
      ["due date older than 14 days", retired("x", { dueDate: TODAY - 15 })],
      ["no READY variant", retired("x", { hasReadyVariant: false })],
      ["never wrong", retired("x", { everWrong: false })],
      ["not retired", retired("x", { queue: { itemId: "x", retired: false, skipRevision: 0, skippedRevision: 0 }, dueDate: TODAY + 1 })],
      ["no due date", retired("x", { dueDate: null })],
      ["retired today, with an answer today", retired("x", { dueDate: TODAY, answeredToday: true })],
    ];
    expect(isBonusCandidate(base, TODAY)).toBe(true);
    expect(isBonusCandidate(retired("edge", { dueDate: TODAY - 14 }), TODAY)).toBe(true);
    for (const [, item] of out) {
      expect(isBonusCandidate(item, TODAY)).toBe(false);
      expect(previewReviewQueue([item], TODAY).items).toEqual([]);
    }
  });
});

describe("due cards (CONTRACT.md §17)", () => {
  it("wrong first, then new, then other due; retired and future cards are not listed", () => {
    const queue = previewReviewQueue(
      [
        due("other", { dueDate: TODAY, lastResultCorrect: true }),
        due("new"),
        due("wrong", { dueDate: TODAY - 1, lastResultCorrect: false }),
        due("future", { dueDate: TODAY + 1, lastResultCorrect: true }),
        retired("gone", { everWrong: false }),
      ],
      TODAY,
    );
    expect(rows(queue)).toEqual([
      ["wrong", 1, false],
      ["new", 2, false],
      ["other", 3, false],
    ]);
  });
});

describe("easy cards first (CONTRACT.md §19)", () => {
  // One English card per level (same examples as english-level.test.ts and the tablet test).
  const L1 = { question: "{chon:Monday|Sunday|Friday} Em nghe được từ nào? {nghe:Monday}", answer: "Monday" };
  const L2 = { question: "{en:Monday} nghĩa là gì?", answer: "thứ Hai" };
  const L3 = { question: "\"Thứ Hai\" tiếng Anh là từ gì?", answer: "Monday" };
  const L4 = { question: "Sắp xếp thành câu: {en:time / it / What / is}", answer: "What time is it" };
  const en = (id: string, level: { question: string; answer: string }, over: Partial<PreviewCandidate> = {}) =>
    due(id, { subject: "TIENG_ANH", ...level, ...over });

  it("sessionLevel: English → englishLevel, other subjects → 0", () => {
    expect([L1, L2, L3, L4].map((l) => sessionLevel({ subject: "TIENG_ANH", ...l }))).toEqual([1, 2, 3, 4]);
    expect(sessionLevel({ subject: "TOAN", ...L1 })).toBe(0);
    expect(sessionLevel({ subject: "TIENG_VIET", ...L4 })).toBe(0);
  });

  it("the picked English due cards are sorted by level", () => {
    const queue = previewReviewQueue([en("a", L4), en("b", L1), en("c", L3), en("d", L2)], TODAY);
    expect(rows(queue)).toEqual([
      ["b", 1, false],
      ["d", 2, false],
      ["c", 3, false],
      ["a", 4, false],
    ]);
  });

  it("other subjects keep their order (stable sort, level 0 first)", () => {
    const queue = previewReviewQueue([due("a"), en("b", L3), due("c"), en("d", L1), due("e")], TODAY);
    expect(rows(queue)).toEqual([
      ["a", 1, false],
      ["c", 2, false],
      ["e", 3, false],
      ["d", 4, false],
      ["b", 5, false],
    ]);
    // Same level: the order of the due rules stays (here: id).
    const same = previewReviewQueue([en("x", L2), en("y", L2), en("w", L2)], TODAY);
    expect(rows(same).map(([id]) => id)).toEqual(["w", "x", "y"]);
  });

  it("which cards are picked does not change: a 6th easy card stays without a position", () => {
    const queue = previewReviewQueue([en("a", L4), en("b", L4), en("c", L4), en("d", L4), en("e", L4), en("f", L1)], TODAY);
    expect(rows(queue)).toEqual([
      ["a", 1, false],
      ["b", 2, false],
      ["c", 3, false],
      ["d", 4, false],
      ["e", 5, false],
      ["f", null, false],
    ]);
  });

  it("a skipped card keeps its place; the picked cards are sorted around it", () => {
    const skipped = en("b", L1, { queue: { itemId: "b", retired: false, skipRevision: 1, skippedRevision: 0 } });
    const queue = previewReviewQueue([en("a", L4), skipped, en("c", L2)], TODAY);
    expect(rows(queue)).toEqual([
      ["c", 1, false],
      ["b", null, false],
      ["a", 2, false],
    ]);
  });

  it("bonus cards stay after the sorted due cards", () => {
    const queue = previewReviewQueue([en("a", L4), en("b", L1), retired("z")], TODAY);
    expect(rows(queue)).toEqual([
      ["b", 1, false],
      ["a", 2, false],
      ["z", 3, true],
    ]);
  });

  it("the web answer never has the answer field", () => {
    const queue = previewReviewQueue([en("a", L4), retired("z")], TODAY);
    for (const item of queue.items) expect(item).not.toHaveProperty("answer");
  });
});
