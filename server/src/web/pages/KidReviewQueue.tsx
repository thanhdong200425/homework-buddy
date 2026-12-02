import { useState } from "react";
import { Link } from "react-router";
import type { KidReviewQueue as Queue } from "../../shared/web-api";
import { api } from "../api";
import { stripMarkup, subjectLabel } from "../format";
import { useLoad } from "../hooks";
import { Banner, Chip, Empty, LoadView, Section } from "../ui";
import { ReviewItemActions } from "./ReviewItemActions";

type Item = Queue["items"][number];
type PendingLesson = NonNullable<Queue["pendingVariants"]>[number];

/** Title of the group of bonus cards (CONTRACT.md §18). */
export const BONUS_GROUP_TITLE = "Câu ôn thêm";

export function KidReviewQueue({ profileId }: { profileId: string }) {
  const [state, reload] = useLoad(() => api.kidReviewQueue(profileId), [profileId]);
  const [notice, setNotice] = useState<string | null>(null);
  const refreshing = state.status === "loading" || (state.status === "ready" && state.reloading);

  const row = (item: Item) => {
    const pending = item.queue && item.queue.skipRevision > item.queue.skippedRevision;
    return (
      <li key={item.id} className="card item-card">
        <div className="item-head">
          <Chip>{subjectLabel(item.subject)}</Chip>
          <Link to={`/lessons/${encodeURIComponent(item.lessonId)}`}>{item.lessonTitle.trim() || "Bài đã duyệt"}</Link>
          {item.nextPosition !== null
            ? <Chip tone="accent">Câu {item.nextPosition} trên tablet</Chip>
            : !pending && <Chip>Chờ đến lượt</Chip>}
        </div>
        <h3 className="review-queue-question">{stripMarkup(item.question)}</h3>
        {/* A bonus card is retired already: nothing to skip or retire. */}
        {!item.bonus && (
          <ReviewItemActions
            item={item}
            onStale={reload}
            onSaved={(action) => {
              setNotice(action === "SKIP_NEXT" ? "Đã lưu bỏ qua cho phiên kế tiếp." : "Đã xóa câu khỏi danh sách ôn.");
              reload();
            }}
          />
        )}
      </li>
    );
  };

  return (
    <Section
      title="Dự kiến cho phiên kế tiếp"
      aside={<button type="button" className="btn btn-small" disabled={refreshing} onClick={reload}>Làm mới</button>}
    >
      <p className="muted review-queue-note">
        Danh sách dựa trên dữ liệu đã đồng bộ. Tablet áp dụng thay đổi từ phiên mới sau khi đồng bộ.
      </p>
      {notice && <Banner tone="success" onClose={() => setNotice(null)}>{notice}</Banner>}
      <LoadView state={state} onRetry={reload}>
        {({ items, pendingVariants = [] }) => {
          const due = items.filter((item) => !item.bonus);
          const bonus = items.filter((item) => item.bonus);
          return (
            <>
              <PendingVariants lessons={pendingVariants} />
              {items.length === 0 ? <Empty>Hôm nay chưa có câu cần ôn.</Empty> : (
                <>
                  {due.length > 0 && <ul className="stack plain-list">{due.map(row)}</ul>}
                  {bonus.length > 0 && (
                    <>
                      <h3 className="review-queue-group">{BONUS_GROUP_TITLE}</h3>
                      <ul className="stack plain-list">{bonus.map(row)}</ul>
                    </>
                  )}
                </>
              )}
            </>
          );
        }}
      </LoadView>
    </Section>
  );
}

/** "<n> câu ôn mới chờ duyệt" with a link to each lesson. Nothing when no variant waits. */
function PendingVariants({ lessons }: { lessons: readonly PendingLesson[] }) {
  const total = lessons.reduce((sum, lesson) => sum + lesson.count, 0);
  if (total === 0) return null;
  return (
    <div className="banner banner-info review-queue-pending" role="status">
      <div className="banner-text">
        <strong>{total} câu ôn mới chờ duyệt</strong>
        <ul>
          {lessons.map((lesson) => (
            <li key={lesson.lessonId}>
              <Link to={`/lessons/${encodeURIComponent(lesson.lessonId)}`}>{lesson.lessonTitle.trim() || "Bài đã duyệt"}</Link>
              <span className="muted"> · {subjectLabel(lesson.subject)} · {lesson.count} câu</span>
            </li>
          ))}
        </ul>
      </div>
    </div>
  );
}
