// /kids/:id: one child's review queue, history, stats, and rewards. The selected tab is in the URL.

import { lazy, Suspense, useState } from "react";
import type { z } from "zod";
import { Link, useParams, useSearchParams } from "react-router";
import { api, toApiError } from "../api";
import type { ApiError } from "../api";
import type { SessionSummary } from "../../shared/web-api";
import { formatDuration, formatWhen } from "../format";
import { useLoad } from "../hooks";
import { Chip, Empty, ErrorBox, Friend, Loading, LoadView, PageTitle, Tabs } from "../ui";
import { KidReviewQueue } from "./KidReviewQueue";
import { KidRewards } from "./KidRewards";

// The charts library is big, so the stats tab is loaded only when it opens.
const KidStats = lazy(() => import("./KidStats").then((module) => ({ default: module.KidStats })));

type SessionValue = z.infer<typeof SessionSummary>;
type TabKey = "history" | "review" | "stats" | "rewards";

const TABS = [
  { key: "history", label: "Lịch sử" },
  { key: "review", label: "Ôn hôm nay" },
  { key: "stats", label: "Thống kê" },
  { key: "rewards", label: "Phần thưởng" },
] as const;

function tabOf(value: string | null): TabKey {
  return value === "review" || value === "stats" || value === "rewards" ? value : "history";
}

export function KidPage() {
  const { id = "" } = useParams();
  const [params, setParams] = useSearchParams();
  const tab = tabOf(params.get("tab"));
  const [profiles] = useLoad(() => api.profiles(), []);
  const kid = profiles.status === "ready" ? profiles.data.profiles.find((p) => p.id === id) : undefined;

  return (
    <>
      <PageTitle
        title={
          kid ? (
            <>
              <Friend animal={kid.animal} />
              {kid.nickname}
            </>
          ) : (
            "Em"
          )
        }
        subtitle={kid ? `Lớp ${kid.grade}` : undefined}
        back={{ to: "/", label: "Tổng quan" }}
      />
      <Tabs
        label="Xem"
        tabs={TABS}
        value={tab}
        onChange={(key) => setParams(key === "history" ? {} : { tab: key }, { replace: true })}
      />
      <div role="tabpanel">
        {tab === "history" && <KidHistory key={id} profileId={id} />}
        {tab === "review" && <KidReviewQueue key={id} profileId={id} />}
        {tab === "stats" && (
          <Suspense fallback={<Loading />}>
            <KidStats key={id} profileId={id} />
          </Suspense>
        )}
        {tab === "rewards" && <KidRewards key={id} profileId={id} />}
      </div>
    </>
  );
}

function KidHistory({ profileId }: { profileId: string }) {
  const [first, reload] = useLoad(() => api.sessions(profileId, null), [profileId]);
  // Pages loaded with "Xem thêm", after the first page.
  const [more, setMore] = useState<{ sessions: SessionValue[]; nextBefore: string | null } | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const [moreError, setMoreError] = useState<ApiError | null>(null);

  return (
    <LoadView state={first} onRetry={reload}>
      {(page) => {
        const sessions = [...page.sessions, ...(more?.sessions ?? [])];
        const nextBefore = more ? more.nextBefore : page.nextBefore;
        if (sessions.length === 0) return <Empty>Em chưa có buổi học nào.</Empty>;
        const loadMore = async () => {
          if (nextBefore === null || loadingMore) return;
          setLoadingMore(true);
          setMoreError(null);
          try {
            const next = await api.sessions(profileId, nextBefore);
            setMore({ sessions: [...(more?.sessions ?? []), ...next.sessions], nextBefore: next.nextBefore });
          } catch (thrown) {
            setMoreError(toApiError(thrown));
          } finally {
            setLoadingMore(false);
          }
        };
        return (
          <>
            <ul className="list">
              {sessions.map((session) => (
                <SessionRow key={`${session.kind}:${session.id}`} session={session} />
              ))}
            </ul>
            {moreError && <ErrorBox error={moreError} onRetry={() => void loadMore()} />}
            {nextBefore !== null && !moreError && (
              <button type="button" className="btn btn-wide" onClick={() => void loadMore()} disabled={loadingMore}>
                {loadingMore ? "Đang tải…" : "Xem thêm"}
              </button>
            )}
          </>
        );
      }}
    </LoadView>
  );
}

function SessionRow({ session }: { session: SessionValue }) {
  const isCheck = session.kind === "CHECK";
  const to = isCheck ? `/check-sessions/${encodeURIComponent(session.id)}` : `/review-sessions/${encodeURIComponent(session.id)}`;
  const duration = formatDuration(session.startedAt, session.completedAt);
  const parts = [
    `${session.total} câu`,
    `${session.firstTry} đúng ngay`,
    `${session.afterHelp} đúng sau gợi ý`,
    isCheck ? `${session.notRight} cần anh/chị` : `${session.notRight} chưa làm được`,
  ];
  return (
    <li>
      <Link to={to} className="list-row list-link">
        <div className="row-main">
          <div className="row-title">
            <Chip tone={isCheck ? "accent" : "neutral"}>{isCheck ? "Kiểm tra bài" : "Ôn bài"}</Chip>{" "}
            <span>{formatWhen(session.startedAt)}</span>
            {duration && <span className="muted"> · {duration}</span>}
            {session.completedAt === null && (
              <>
                {" "}
                <Chip tone="warn">Chưa xong</Chip>
              </>
            )}
          </div>
          <div className="row-sub">{parts.join(" · ")}</div>
        </div>
        <span className="chevron" aria-hidden="true">
          ›
        </span>
      </Link>
    </li>
  );
}
