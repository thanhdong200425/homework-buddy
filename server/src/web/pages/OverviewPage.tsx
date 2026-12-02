// "/" Tổng quan: one card per child, and when the tablet last synced.

import type { z } from "zod";
import { Link } from "react-router";
import { api } from "../api";
import type { DeviceInfo, KidCard, Overview } from "../../shared/web-api";
import { formatAgo, formatWhen } from "../format";
import { useLoad } from "../hooks";
import { Empty, Friend, LoadView, PageTitle, Section } from "../ui";

type KidCardValue = z.infer<typeof KidCard>;
type DeviceValue = z.infer<typeof DeviceInfo>;

/** A tablet that has not synced for this long gets a warning line. */
const SYNC_WARN_MS = 24 * 60 * 60 * 1000;

export function OverviewPage() {
  const [state, reload] = useLoad(() => api.overview(), []);
  return (
    <>
      <PageTitle title="Tổng quan" />
      <LoadView state={state} onRetry={reload}>
        {(data) => <OverviewBody data={data} />}
      </LoadView>
    </>
  );
}

function OverviewBody({ data }: { data: Overview }) {
  const devices = data.devices.filter((device) => device.revokedAt === null);
  return (
    <>
      {data.kids.length === 0 ? (
        <Empty>Chưa có hồ sơ nào. Anh/chị mở app trên tablet để tạo hồ sơ cho các em.</Empty>
      ) : (
        <div className="kid-grid">
          {data.kids.map((kid) => (
            <KidCardView key={kid.profileId} kid={kid} />
          ))}
        </div>
      )}
      <Section title="Tablet">
        {devices.length === 0 ? (
          <Empty>Chưa có tablet nào được kết nối.</Empty>
        ) : (
          <ul className="list">
            {devices.map((device) => (
              <DeviceSyncLine key={device.id} device={device} />
            ))}
          </ul>
        )}
      </Section>
    </>
  );
}

function KidCardView({ kid }: { kid: KidCardValue }) {
  return (
    <article className="card kid-card" aria-label={kid.nickname}>
      <Link to={`/kids/${encodeURIComponent(kid.profileId)}`} className="kid-card-head">
        <div>
          <h2>
            <Friend animal={kid.animal} />
            {kid.nickname}
          </h2>
          <span className="muted">Lớp {kid.grade}</span>
        </div>
        <span className="chevron" aria-hidden="true">
          ›
        </span>
      </Link>
      <div className="kid-facts">
        <p className="streak">
          {kid.streakDays > 0 ? (
            <>
              <span aria-hidden="true">🔥</span> Chuỗi {kid.streakDays} ngày
            </>
          ) : (
            <span className="muted">Chưa có chuỗi ngày học</span>
          )}
        </p>
        <p className={kid.doneToday ? "today today-done" : "today today-not"}>
          <span aria-hidden="true">{kid.doneToday ? "✓" : "○"}</span>{" "}
          {kid.doneToday ? "Hôm nay đã học" : "Hôm nay chưa học"}
        </p>
        <p className="muted">
          {kid.lastSessionAt === null ? "Chưa có buổi học nào" : `Buổi gần nhất: ${formatWhen(kid.lastSessionAt)}`}
        </p>
      </div>
      <div className="kid-actions">
        <Link to="/lessons" className={kid.pendingLessons > 0 ? "count-link count-active" : "count-link"}>
          <strong>{kid.pendingLessons}</strong> bài chờ duyệt
        </Link>
        <Link to="/help" className={kid.openHelp > 0 ? "count-link count-active" : "count-link"}>
          <strong>{kid.openHelp}</strong> câu cần anh/chị
        </Link>
      </div>
    </article>
  );
}

function DeviceSyncLine({ device }: { device: DeviceValue }) {
  const last = device.lastSyncAt;
  const old = last !== null && Date.now() - new Date(last).getTime() > SYNC_WARN_MS;
  return (
    <li className="list-row">
      <div>
        <div className="row-title">{device.name}</div>
        <div className={old ? "row-sub warn-text" : "row-sub"}>
          {last === null ? "Chưa đồng bộ lần nào" : `Đồng bộ lần cuối: ${formatWhen(last)} (${formatAgo(last)})`}
        </div>
      </div>
    </li>
  );
}
