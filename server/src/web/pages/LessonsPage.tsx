// /lessons "Duyệt bài": lessons by status. Pending lessons first.

import type { z } from "zod";
import { Link, useSearchParams } from "react-router";
import { api } from "../api";
import type { LessonStatusFilter } from "../api";
import type { LessonSummary } from "../../shared/web-api";
import { formatWhen, subjectLabel } from "../format";
import { useFlash, useLoad } from "../hooks";
import { Banner, Empty, LoadView, PageTitle, Tabs } from "../ui";

type LessonValue = z.infer<typeof LessonSummary>;

const TABS = [
  { key: "PENDING_REVIEW", label: "Chờ duyệt" },
  { key: "READY", label: "Đã duyệt" },
  { key: "REJECTED", label: "Đã từ chối" },
] as const;

function statusOf(value: string | null): LessonStatusFilter {
  return value === "READY" || value === "REJECTED" ? value : "PENDING_REVIEW";
}

export function lessonTitle(lesson: { title: string; extracted: boolean }): string {
  if (lesson.title.trim() !== "") return lesson.title;
  return lesson.extracted ? "(chưa có tên bài)" : "(chưa đọc được)";
}

export function LessonsPage() {
  const [params, setParams] = useSearchParams();
  const status = statusOf(params.get("status"));
  const [state, reload] = useLoad(() => api.lessons(status), [status]);
  const [flash, clearFlash] = useFlash();

  return (
    <>
      <PageTitle title="Duyệt bài" subtitle="Bài học các em chụp trên tablet. Duyệt xong, em sẽ ôn được các câu hỏi." />
      {flash && (
        <Banner tone="success" onClose={clearFlash}>
          {flash}
        </Banner>
      )}
      <Tabs
        label="Trạng thái"
        tabs={TABS}
        value={status}
        onChange={(key) => setParams(key === "PENDING_REVIEW" ? {} : { status: key }, { replace: true })}
      />
      <LoadView state={state} onRetry={reload}>
        {(data) =>
          data.lessons.length === 0 ? (
            <Empty>
              {status === "PENDING_REVIEW"
                ? "Không có bài nào cần duyệt."
                : status === "READY"
                  ? "Chưa có bài nào được duyệt."
                  : "Không có bài nào bị từ chối."}
            </Empty>
          ) : (
            <ul className="list">
              {data.lessons.map((lesson) => (
                <LessonRow key={lesson.id} lesson={lesson} />
              ))}
            </ul>
          )
        }
      </LoadView>
    </>
  );
}

function LessonRow({ lesson }: { lesson: LessonValue }) {
  const parts = [lesson.nickname, subjectLabel(lesson.subject)];
  parts.push(lesson.extracted ? `${lesson.itemCount} câu hỏi` : "AI chưa đọc được ảnh");
  parts.push(`${lesson.pageCount} trang`);
  return (
    <li>
      <Link to={`/lessons/${encodeURIComponent(lesson.id)}`} className="list-row list-link">
        <div className="row-main">
          <div className="row-title">{lessonTitle(lesson)}</div>
          <div className="row-sub">{parts.join(" · ")}</div>
          {lesson.submittedAt && <div className="row-sub">Gửi lúc {formatWhen(lesson.submittedAt)}</div>}
        </div>
        <span className="chevron" aria-hidden="true">
          ›
        </span>
      </Link>
    </li>
  );
}
