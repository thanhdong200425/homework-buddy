// previewReviewQueue (the web "Ôn hôm nay" tab): due cards, then bonus cards (CONTRACT.md §18).
// The bonus cases are the same examples as ReviewSchedulerTest on the tablet.
import { bonusSlots, isBonusCandidate, type PreviewCandidate, previewReviewQueue } from "../../src/shared/review-preview";

const TODAY = 20_500;

function due(id: string, over: Partial<PreviewCandidate> = {}): PreviewCandidate {
  return {
    id,
    lessonId: "l1",
    lessonTitle: "Bài 1",
    subject: "TOAN",
    question: `Câu ${id}`,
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
