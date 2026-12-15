// /lessons "Duyệt bài": lessons by status. Pending lessons first.
// Grok Bot badges (CONTRACT.md §21): "Chờ anh/chị" (open flag), "Bot sửa" (bot approved with edits),
// "Bot duyệt" (bot decided, no edits).

import type { z } from "zod";
import { Link, useSearchParams } from "react-router";
import { api } from "../api";
import type { LessonStatusFilter } from "../api";
import type { LessonSummary } from "../../shared/web-api";
import { BOT_NAME, formatWhen, subjectLabel } from "../format";
import { useFlash, useLoad } from "../hooks";
import { Banner, Chip, Empty, LoadView, PageTitle, Tabs } from "../ui";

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

/** The badges of one lesson row, in this order. */
export function lessonBadges(
  lesson: Pick<LessonValue, "status" | "decidedBy" | "botEditCount" | "openFlag">,
): ("FLAG" | "BOT_EDIT" | "BOT_APPROVE")[] {
  const badges: ("FLAG" | "BOT_EDIT" | "BOT_APPROVE")[] = [];
  if (lesson.openFlag) badges.push("FLAG");
  // Only approved lessons: a lesson the bot rejected gets no "Bot duyệt" badge.
  if (lesson.status === "READY" && lesson.decidedBy === BOT_NAME) badges.push((lesson.botEditCount ?? 0) > 0 ? "BOT_EDIT" : "BOT_APPROVE");
  return badges;
}

const BADGE = {
  FLAG: { text: "Chờ anh/chị", tone: "warn", testId: "badge-flag" },
  BOT_EDIT: { text: "Bot sửa", tone: "accent", testId: "badge-bot-edit" },
  BOT_APPROVE: { text: "Bot duyệt", tone: "good", testId: "badge-bot-approve" },
} as const;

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
  const badges = lessonBadges(lesson);
  return (
    <li>
      <Link to={`/lessons/${encodeURIComponent(lesson.id)}`} className="list-row list-link">
        <div className="row-main">
          <div className="row-title">{lessonTitle(lesson)}</div>
          {badges.length > 0 && (
            <div className="row-badges">
              {badges.map((badge) => (
                <span key={badge} data-testid={BADGE[badge].testId}>
                  <Chip tone={BADGE[badge].tone}>{BADGE[badge].text}</Chip>
                </span>
              ))}
            </div>
          )}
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
