import { useState } from "react";
import { Link } from "react-router";
import { api } from "../api";
import { subjectLabel } from "../format";
import { useLoad } from "../hooks";
import { Banner, Chip, Empty, LoadView, Section } from "../ui";
import { ReviewItemActions } from "./ReviewItemActions";

export function KidReviewQueue({ profileId }: { profileId: string }) {
  const [state, reload] = useLoad(() => api.kidReviewQueue(profileId), [profileId]);
  const [notice, setNotice] = useState<string | null>(null);
  const refreshing = state.status === "loading" || (state.status === "ready" && state.reloading);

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
        {({ items }) => items.length === 0 ? <Empty>Hôm nay chưa có câu cần ôn.</Empty> : (
          <ul className="stack plain-list">
            {items.map((item) => {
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
                  <h3 className="review-queue-question">{item.question}</h3>
                  <ReviewItemActions
                    item={item}
                    onStale={reload}
                    onSaved={(action) => {
                      setNotice(action === "SKIP_NEXT" ? "Đã lưu bỏ qua cho phiên kế tiếp." : "Đã xóa câu khỏi danh sách ôn.");
                      reload();
                    }}
                  />
                </li>
              );
            })}
          </ul>
        )}
      </LoadView>
    </Section>
  );
}
