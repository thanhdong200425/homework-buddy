import type { ReviewItemDto } from "./api";
import { englishLevel } from "./english-level";
import type { KidReviewQueue } from "./web-api";

type PreviewItem = KidReviewQueue["items"][number];

/**
 * One review item for the preview. Active items and retired items (bonus candidates) together.
 * hasReadyVariant: the item has at least 1 READY variant (a bonus card always shows a variant).
 * answeredToday: the item has a review answer today (Vietnam date). Such an item is never a bonus card.
 * answer: only for the English order (CONTRACT.md §19). It is never in the web answer.
 */
export type PreviewCandidate = Omit<PreviewItem, "nextPosition" | "bonus"> &
  Pick<ReviewItemDto, "answer" | "dueDate" | "lastResultCorrect" | "createdOrder" | "everWrong" | "bonusDate"> & {
    hasReadyVariant?: boolean;
    answeredToday?: boolean;
  };

// Keep this order, the session size and the bonus rules in sync with ReviewScheduler on Android.
export const MAX_CARDS = 5;
/** A bonus card comes from an item whose last due date is at most this many days ago (CONTRACT.md §18). */
export const BONUS_WINDOW_DAYS = 14;

function priority(item: PreviewCandidate): number {
  if (item.dueDate === null) return 1;
  return item.lastResultCorrect === false ? 0 : 2;
}

function byId(a: PreviewCandidate, b: PreviewCandidate): number {
  return a.id < b.id ? -1 : Number(a.id > b.id);
}

/** A skip is pending: the next session leaves the item out. */
function isSkipped(queue: PreviewItem["queue"]): boolean {
  return queue !== undefined && queue.skipRevision > queue.skippedRevision;
}

/**
 * Bonus slots for a short day (CONTRACT.md §18): 5 − due cards − items answered today, at least 0.
 * dueCount = due cards without a pending skip. answeredToday = distinct items with an answer today.
 */
export function bonusSlots(dueCount: number, answeredToday: number): number {
  return Math.max(0, MAX_CARDS - dueCount - answeredToday);
}

/**
 * A retired item that can fill a short day: retired by the schedule (not by the parent), the child got it
 * wrong once, never a bonus card before, its last due date at most 14 days ago, it has a READY variant,
 * and no answer today. Why the last rule: a card that retires today must not come back the same day.
 */
export function isBonusCandidate(item: PreviewCandidate, today: number): boolean {
  return (
    item.queue?.retired === true &&
    item.queue.retiredByParent !== true &&
    item.everWrong === true &&
    (item.bonusDate ?? null) === null &&
    item.dueDate !== null &&
    item.dueDate >= today - BONUS_WINDOW_DAYS &&
    item.hasReadyVariant === true &&
    item.answeredToday !== true
  );
}

/**
 * Sort key for the order inside a session (CONTRACT.md §19): English cards easy first, other subjects 0.
 * Same rule as ReviewScheduler.selectReview on the tablet.
 */
export function sessionLevel(item: Pick<PreviewCandidate, "subject" | "question" | "answer">): number {
  return item.subject === "TIENG_ANH" ? englishLevel(item.question, item.answer) : 0;
}

/**
 * The child's next review session as the tablet will build it (ReviewScheduler.available + bonus cards).
 * - Due cards first: wrong, new, other due; then due date, created order, id. Up to 5 get a position.
 * - The picked due cards (positions 1 to 5) are then sorted by sessionLevel, a stable sort: English cards
 *   easy first, other subjects keep their order. Which cards are picked does not change. In the list,
 *   the picked cards stay in the same places, only their order among themselves changes. Cards without
 *   a position keep their place.
 * - Then the bonus cards (CONTRACT.md §18), oldest due date first. They come after the due cards, and the
 *   5-card limit covers both. Every listed bonus card gets a position, because slots ≤ 5 − due cards.
 * @param today Vietnam date as epoch day.
 * @param answeredToday distinct items with a review answer today (Vietnam date).
 */
export function previewReviewQueue(candidates: PreviewCandidate[], today: number, answeredToday = 0): KidReviewQueue {
  const due = candidates
    .filter((item) => !item.queue?.retired && (item.dueDate === null || item.dueDate <= today))
    .sort((a, b) =>
      priority(a) - priority(b) ||
      (a.dueDate ?? 0) - (b.dueDate ?? 0) ||
      a.createdOrder - b.createdOrder ||
      byId(a, b),
    );
  const dueCount = due.filter((item) => !isSkipped(item.queue)).length;
  const bonus = candidates
    .filter((item) => isBonusCandidate(item, today))
    .sort((a, b) => (a.dueDate ?? 0) - (b.dueDate ?? 0) || a.createdOrder - b.createdOrder || byId(a, b))
    .slice(0, bonusSlots(dueCount, answeredToday));

  // The first 5 due cards without a pending skip, as the tablet takes them, then easy first.
  const slots = due.flatMap((item, index) => (isSkipped(item.queue) ? [] : [index])).slice(0, MAX_CARDS);
  // Array.prototype.sort is stable (ES2019), so equal levels keep the order above.
  const easyFirst = slots.map((index) => due[index] as PreviewCandidate).sort((a, b) => sessionLevel(a) - sessionLevel(b));
  const ordered = [...due];
  slots.forEach((index, i) => {
    ordered[index] = easyFirst[i] as PreviewCandidate;
  });
  const pickedIds = new Set(easyFirst.map((item) => item.id));

  let picked = 0;
  const dueItems = ordered.map(({ id, lessonId, question, queue, lessonTitle, subject }): PreviewItem => {
    const nextPosition = pickedIds.has(id) ? ++picked : null;
    return { id, lessonId, question, queue, lessonTitle, subject, nextPosition };
  });
  const bonusItems = bonus.map(({ id, lessonId, question, queue, lessonTitle, subject }): PreviewItem => {
    const nextPosition = picked < MAX_CARDS ? ++picked : null;
    return { id, lessonId, question, queue, lessonTitle, subject, nextPosition, bonus: true };
  });
  return { items: [...dueItems, ...bonusItems] };
}
