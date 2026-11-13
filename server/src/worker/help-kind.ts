// OWNER: server-sync. Which kind of help request a row is. No imports, so decisions.ts, the web
// views and notify/telegram.ts can all use it without an import cycle.

/**
 * A request from the review session ("Nhờ anh/chị giải thích", CONTRACT.md §16). Only help.explain
 * closes it, and help.explain closes nothing else.
 * Why also the reason: a REVIEW_EXPLAIN row without review_item_id (a tablet bug) must not stay
 * OPEN for ever. The old kinds cannot close it, so help.explain must.
 */
export function isReviewExplain(h: { reason: string; reviewItemId: string | null }): boolean {
  return h.reason === "REVIEW_EXPLAIN" || h.reviewItemId !== null;
}
