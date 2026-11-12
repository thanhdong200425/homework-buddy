// /help "Cần anh/chị": requests from the children. Open requests first.

import type { z } from "zod";
import { Link, useSearchParams } from "react-router";
import { api } from "../api";
import type { HelpStatusFilter } from "../api";
import type { HelpSummary } from "../../shared/web-api";
import { formatWhen, reasonText, typeText } from "../format";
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
      <PageTitle title="Cần anh/chị" subtitle='Câu app không chấm được, hoặc em bấm "Gọi anh/chị".' />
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

function HelpRow({ request }: { request: HelpValue }) {
  return (
    <li>
      <Link to={`/help/${encodeURIComponent(request.id)}`} className="list-row list-link">
        <div className="row-main">
          <div className="row-title">
            {request.nickname} · {helpTarget(request)}
          </div>
          <div className="row-sub">
            {reasonText(request.reason)} · {formatWhen(request.createdAt)}
          </div>
        </div>
        <span className="chevron" aria-hidden="true">
          ›
        </span>
      </Link>
    </li>
  );
}
