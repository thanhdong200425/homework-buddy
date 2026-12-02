import { useState } from "react";
import type { ReviewItemDto, ReviewQueueState } from "../../shared/api";
import { api } from "../api";
import { useDecision } from "../hooks";
import { Banner, ConfirmDialog, decisionErrorText } from "../ui";

type ReviewAction = "SKIP_NEXT" | "RETIRE";

/** Text of the skip button. The skip is for the child's next review session (CONTRACT.md §17). */
export const SKIP_NEXT_LABEL = "Bỏ qua ở lượt ôn kế tiếp của bé";
export const SKIP_PENDING_LABEL = "Sẽ bỏ qua ở lượt ôn kế tiếp của bé";

/**
 * "Bỏ qua" and "Xóa khỏi danh sách ôn" for one approved item.
 * @param onStale called when the server changed nothing (applied = false): this page shows an old
 *   state, so the page loads the lesson again.
 */
export function ReviewItemActions({ item, onStale, onSaved }: {
  item: Pick<ReviewItemDto, "id" | "lessonId" | "queue">;
  onStale: () => void;
  onSaved?: (action: ReviewAction) => void;
}) {
  const [saved, setSaved] = useState<{ previous: ReviewQueueState | undefined; queue: ReviewQueueState } | null>(null);
  const [confirmRetire, setConfirmRetire] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { run, busy } = useDecision();
  const queue = saved && saved.previous === item.queue ? saved.queue : item.queue;
  const pending = (queue?.skipRevision ?? 0) > (queue?.skippedRevision ?? 0);

  async function manage(action: ReviewAction) {
    setError(null);
    const outcome = await run(action, (decisionId) => api.manageReview(item.lessonId, item.id, { decisionId, action }));
    if (!outcome) return;
    if (outcome.kind === "done") {
      if (!outcome.answer.applied) {
        setConfirmRetire(false);
        onStale();
        return;
      }
      const change = outcome.answer.change?.change;
      if (change?.kind === "REVIEW_ITEM_MANAGED") {
        setSaved({ previous: item.queue, queue: change.queue });
        setConfirmRetire(false);
        onSaved?.(action);
        return;
      }
    }
    setError(outcome.kind === "failed" ? decisionErrorText(outcome.error) : "Chưa lưu được thay đổi. Anh/chị thử lại nhé.");
    setConfirmRetire(false);
  }

  if (queue?.retired) return <p className="muted">Đã ngừng ôn</p>;
  return (
    <>
      {error && <Banner tone="error" onClose={() => setError(null)}>{error}</Banner>}
      <div className="action-buttons">
        <button type="button" className="btn btn-small" disabled={busy || pending} onClick={() => void manage("SKIP_NEXT")}>
          {pending ? SKIP_PENDING_LABEL : SKIP_NEXT_LABEL}
        </button>
        <button type="button" className="btn btn-small btn-danger-ghost" disabled={busy} onClick={() => setConfirmRetire(true)}>
          Xóa khỏi danh sách ôn
        </button>
      </div>
      {confirmRetire && (
        <ConfirmDialog
          title="Xóa câu khỏi danh sách ôn?"
          confirmLabel="Xóa khỏi danh sách ôn"
          tone="danger"
          busy={busy}
          onCancel={() => setConfirmRetire(false)}
          onConfirm={() => void manage("RETIRE")}
        >
          Câu sẽ ngừng xuất hiện trong các lượt ôn mới. Anh/chị vẫn xem được các lần trả lời trong lịch sử.
        </ConfirmDialog>
      )}
    </>
  );
}
