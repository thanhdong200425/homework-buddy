// /help "Cần anh/chị": requests from the children. Open requests first.
// A REVIEW_EXPLAIN request (CONTRACT.md §16) shows the review question and its lesson, not a question label.

import type { z } from "zod";
import { Link, useSearchParams } from "react-router";
import { api } from "../api";
import type { HelpStatusFilter } from "../api";
import type { HelpSummary } from "../../shared/web-api";
import { formatWhen, reasonText, stripMarkup, typeText } from "../format";
import { useFlash, useLoad } from "../hooks";
import { Banner, Empty, LoadView, PageTitle, Tabs } from "../ui";

type HelpValue = z.infer<typeof HelpSummary>;

const TABS = [
  { key: "OPEN", label: "Đang chờ" },
  { key: "RESOLVED", label: "Đã xử lý" },
] as const;

export function HelpListPage() {
  const [params, setParams] = useSearchParams();
  const status: HelpStatusFilter = params.get("status") === "RESOLVED" ? "RESOLVED" : "OPEN";
  const [state, reload] = useLoad(() => api.helpList(status), [status]);
  const [flash, clearFlash] = useFlash();

  return (
    <>
      <PageTitle title="Cần anh/chị" subtitle='Câu app không chấm được, em bấm "Gọi anh/chị", hoặc em nhờ giải thích câu ôn bài.' />
      {flash && (
        <Banner tone="success" onClose={clearFlash}>
          {flash}
        </Banner>
      )}
      <Tabs
        label="Trạng thái"
        tabs={TABS}
        value={status}
        onChange={(key) => setParams(key === "OPEN" ? {} : { status: key }, { replace: true })}
      />
      <LoadView state={state} onRetry={reload}>
        {(data) =>
          data.requests.length === 0 ? (
            <Empty>{status === "OPEN" ? "Không có câu nào cần xem." : "Chưa có câu nào đã xử lý."}</Empty>
          ) : (
            <ul className="list">
              {data.requests.map((request) => (
                <HelpRow key={request.id} request={request} />
              ))}
            </ul>
          )
        }
      </LoadView>
    </>
  );
}

export function helpTarget(request: { questionLabel: string | null; questionType: HelpValue["questionType"] }): string {
  if (request.questionLabel === null) return "Cả trang bài";
  return request.questionType === null ? request.questionLabel : `${request.questionLabel} (${typeText(request.questionType)})`;
}

/** The question of a REVIEW_EXPLAIN request, for a list row or a page title. */
export function reviewQuestionText(review: HelpValue["review"]): string {
  return review?.question != null ? stripMarkup(review.question) : "(không còn câu này trên máy chủ)";
}

function HelpRow({ request }: { request: HelpValue }) {
  const isReview = request.review !== null;
  const lessonTitle = request.review?.lessonTitle?.trim() ?? "";
  return (
    <li>
      <Link to={`/help/${encodeURIComponent(request.id)}`} className="list-row list-link">
        <div className="row-main">
          <div className="row-title">
            {request.nickname} · {isReview ? reviewQuestionText(request.review) : helpTarget(request)}
          </div>
          <div className="row-sub">
            {reasonText(request.reason)}
            {lessonTitle !== "" && ` · ${lessonTitle}`} · {formatWhen(request.createdAt)}
          </div>
        </div>
        <span className="chevron" aria-hidden="true">
          ›
        </span>
      </Link>
    </li>
  );
}
