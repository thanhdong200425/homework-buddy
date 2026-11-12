// /settings "Cài đặt": profiles, PIN, devices, AI usage, app errors, log out.

import { useRef, useState } from "react";
import type { z } from "zod";
import { useNavigate } from "react-router";
import { api, toApiError } from "../api";
import type { AiUsageReport, AppEventList, DeviceInfo, ProfileList } from "../../shared/web-api";
import { DailyBars, Meter, MeterList, TableView, dayTitle, fillDays } from "../charts";
import {
  addDays,
  aiErrorText,
  appEventKindText,
  formatAgo,
  formatTimeDate,
  formatUsd,
  formatUsdPrecise,
  formatVnd,
  groupThousands,
  vnToday,
  VND_PER_USD,
} from "../format";
import { useDecision, useLoad } from "../hooks";
import { isValidPin, pinMatches, pinSetFields } from "../pin";
import { Banner, Chip, ConfirmDialog, Empty, LoadView, PageTitle, Section, decisionErrorText, errorText } from "../ui";
import type { BannerTone } from "../ui";

type Profile = z.infer<typeof ProfileList>["profiles"][number];
type Device = z.infer<typeof DeviceInfo>;
type AiUsage = z.infer<typeof AiUsageReport>;
type AppEvent = z.infer<typeof AppEventList>["events"][number];

interface Notice {
  tone: BannerTone;
  text: string;
}

interface PinFields {
  salt: string;
  hash: string;
  iterations: number;
}

const AI_DAYS = 30;

export const MSG_NICKNAME_RULE = "Biệt danh cần từ 1 đến 20 ký tự.";
export const MSG_GRADE_RULE = "Lớp phải từ 1 đến 5.";
export const MSG_PIN_FORMAT = "Mã PIN gồm 4–6 chữ số.";
export const MSG_PIN_MISMATCH = "Hai lần nhập không giống nhau.";

export function SettingsPage() {
  const [profiles, reloadProfiles] = useLoad(() => api.profiles(), []);
  const nicknames = new Map(
    profiles.status === "ready" ? profiles.data.profiles.map((p) => [p.id, p.nickname] as const) : [],
  );
  return (
    <>
      <PageTitle title="Cài đặt" />
      <nav className="jump-links" aria-label="Các phần">
        <a href="#profiles">Hồ sơ</a>
        <a href="#pin">Mã PIN</a>
        <a href="#devices">Thiết bị</a>
        <a href="#ai">Chi phí AI</a>
        <a href="#errors">Lỗi app</a>
      </nav>
      <Section title="Hồ sơ các em" id="profiles">
        <p className="section-note">Dùng biệt danh, không dùng tên thật: tin nhắn Telegram có biệt danh này.</p>
        <LoadView state={profiles} onRetry={reloadProfiles}>
          {(data) =>
            data.profiles.length === 0 ? (
              <Empty>Chưa có hồ sơ nào.</Empty>
            ) : (
              <div className="stack">
                {data.profiles.map((profile) => (
                  <ProfileEditor key={`${profile.id}:${profile.nickname}:${profile.grade}`} profile={profile} onSaved={reloadProfiles} />
                ))}
              </div>
            )
          }
        </LoadView>
      </Section>
      <Section title="Đổi mã PIN" id="pin">
        <PinForm />
      </Section>
      <Section title="Thiết bị" id="devices">
        <Devices />
      </Section>
      <Section title="Chi phí AI" id="ai">
        <AiUsageView />
      </Section>
      <Section title="Lỗi app" id="errors">
        <AppErrors nicknames={nicknames} />
      </Section>
      <Section title="Tài khoản">
        <Logout />
      </Section>
    </>
  );
}

// ---------- Profiles ----------

function ProfileEditor({ profile, onSaved }: { profile: Profile; onSaved: () => void }) {
  const [nickname, setNickname] = useState(profile.nickname);
  const [grade, setGrade] = useState(profile.grade);
  const [notice, setNotice] = useState<Notice | null>(null);
  const { run, busy } = useDecision();
  const changed = nickname.trim() !== profile.nickname || grade !== profile.grade;

  async function save() {
    const name = nickname.trim();
    if (name.length < 1 || name.length > 20) {
      setNotice({ tone: "error", text: MSG_NICKNAME_RULE });
      return;
    }
    if (!Number.isInteger(grade) || grade < 1 || grade > 5) {
      setNotice({ tone: "error", text: MSG_GRADE_RULE });
      return;
    }
    setNotice(null);
    const outcome = await run(`profile:${name}:${grade}`, (decisionId) =>
      api.updateProfile(profile.id, { decisionId, nickname: name, grade }),
    );
    if (outcome === null) return;
    if (outcome.kind === "failed") {
      setNotice({ tone: "error", text: decisionErrorText(outcome.error) });
      return;
    }
    // profile.update has no "first wins" (last one wins), so a 409 is not expected. Reload in any case.
    onSaved();
  }

  return (
    <form
      className="card profile-form"
      onSubmit={(event) => {
        event.preventDefault();
        void save();
      }}
    >
      <div className="form-row">
        <label className="field field-grow">
          <span className="field-label">Biệt danh</span>
          <input type="text" value={nickname} maxLength={40} onChange={(event) => setNickname(event.target.value)} disabled={busy} />
        </label>
        <label className="field">
          <span className="field-label">Lớp</span>
          <select value={grade} onChange={(event) => setGrade(Number(event.target.value))} disabled={busy}>
            {[1, 2, 3, 4, 5].map((value) => (
              <option key={value} value={value}>
                Lớp {value}
              </option>
            ))}
          </select>
        </label>
      </div>
      {notice && <Banner tone={notice.tone}>{notice.text}</Banner>}
      <button type="submit" className="btn btn-primary" disabled={busy || !changed}>
        {busy ? "Đang lưu…" : "Lưu"}
      </button>
    </form>
  );
}

// ---------- PIN ----------

/**
 * The browser hashes the PIN (PBKDF2, 120 000 rounds) and sends only salt + hash.
 * The PIN itself never leaves this page.
 */
export function PinForm() {
  const [pin, setPin] = useState("");
  const [confirm, setConfirm] = useState("");
  const [notice, setNotice] = useState<Notice | null>(null);
  const [hashing, setHashing] = useState(false);
  const lastTry = useRef<PinFields | null>(null);
  const { run, busy } = useDecision();

  async function submit() {
    if (!isValidPin(pin)) {
      setNotice({ tone: "error", text: MSG_PIN_FORMAT });
      return;
    }
    if (pin !== confirm) {
      setNotice({ tone: "error", text: MSG_PIN_MISMATCH });
      return;
    }
    setNotice(null);
    setHashing(true);
    let fields: PinFields;
    try {
      // Same PIN again after a network error: reuse the same salt + hash, so the action key and the
      // decisionId stay the same (the first request may have been applied). We keep only the hash,
      // never the PIN itself.
      const last = lastTry.current;
      fields = last !== null && (await pinMatches(pin, last)) ? last : await pinSetFields(pin);
    } catch {
      setNotice({ tone: "error", text: "Trình duyệt này không tính được mã PIN. Anh/chị thử trình duyệt khác nhé." });
      return;
    } finally {
      setHashing(false);
    }
    const outcome = await run(`pin:${fields.salt}`, (decisionId) => api.setPin({ decisionId, ...fields }));
    if (outcome === null) return;
    if (outcome.kind === "failed") {
      const unknown = outcome.error.kind === "network" || outcome.error.kind === "server";
      lastTry.current = unknown ? fields : null;
      setNotice({ tone: "error", text: decisionErrorText(outcome.error) });
      return;
    }
    lastTry.current = null;
    setPin("");
    setConfirm("");
    setNotice({ tone: "success", text: "Đã đổi mã PIN. Tablet sẽ dùng mã mới sau lần đồng bộ tới." });
  }

  const working = busy || hashing;
  return (
    <form
      className="card pin-form"
      onSubmit={(event) => {
        event.preventDefault();
        void submit();
      }}
    >
      <p className="section-note">Mã có 4–6 số. Các em không được biết mã này.</p>
      <div className="form-row">
        <label className="field field-grow">
          <span className="field-label">Mã PIN mới</span>
          <input
            type="password"
            inputMode="numeric"
            autoComplete="new-password"
            maxLength={6}
            value={pin}
            onChange={(event) => setPin(event.target.value)}
            disabled={working}
          />
        </label>
        <label className="field field-grow">
          <span className="field-label">Nhập lại mã PIN</span>
          <input
            type="password"
            inputMode="numeric"
            autoComplete="new-password"
            maxLength={6}
            value={confirm}
            onChange={(event) => setConfirm(event.target.value)}
            disabled={working}
          />
        </label>
      </div>
      {notice && <Banner tone={notice.tone}>{notice.text}</Banner>}
      <button type="submit" className="btn btn-primary" disabled={working || pin === "" || confirm === ""}>
        {hashing ? "Đang tính mã…" : busy ? "Đang gửi…" : "Lưu mã PIN"}
      </button>
    </form>
  );
}

// ---------- Devices ----------

function Devices() {
  const [state, reload] = useLoad(() => api.devices(), []);
  const [revoking, setRevoking] = useState<Device | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<Notice | null>(null);

  async function revoke(device: Device) {
    setBusy(true);
    try {
      await api.revokeDevice(device.id);
      setNotice({ tone: "success", text: `Đã thu hồi ${device.name}.` });
      reload();
    } catch (thrown) {
      setNotice({ tone: "error", text: errorText(toApiError(thrown)) });
    } finally {
      setBusy(false);
      setRevoking(null);
    }
  }

  return (
    <>
      {notice && (
        <Banner tone={notice.tone} onClose={() => setNotice(null)}>
          {notice.text}
        </Banner>
      )}
      <LoadView state={state} onRetry={reload}>
        {(data) =>
          data.devices.length === 0 ? (
            <Empty>Chưa có thiết bị nào.</Empty>
          ) : (
            <ul className="list">
              {data.devices.map((device) => (
                <li key={device.id} className="list-row device-row">
                  <div className="row-main">
                    <div className="row-title">
                      {device.name} {device.revokedAt !== null && <Chip tone="bad">Đã thu hồi</Chip>}
                    </div>
                    <div className="row-sub">
                      Thấy lần cuối: {device.lastSeenAt ? `${formatTimeDate(device.lastSeenAt)} (${formatAgo(device.lastSeenAt)})` : "chưa thấy"}
                    </div>
                    <div className="row-sub">
                      Đồng bộ lần cuối: {device.lastSyncAt ? formatTimeDate(device.lastSyncAt) : "chưa đồng bộ"}
                    </div>
                    <div className="row-sub">
                      {device.revokedAt !== null
                        ? `Thu hồi lúc ${formatTimeDate(device.revokedAt)}`
                        : `Tạo lúc ${formatTimeDate(device.createdAt)}`}
                    </div>
                  </div>
                  {device.revokedAt === null && (
                    <button type="button" className="btn btn-small btn-danger-ghost" onClick={() => setRevoking(device)} disabled={busy}>
                      Thu hồi
                    </button>
                  )}
                </li>
              ))}
            </ul>
          )
        }
      </LoadView>
      {revoking && (
        <ConfirmDialog
          title={`Thu hồi ${revoking.name}?`}
          confirmLabel="Thu hồi"
          tone="danger"
          busy={busy}
          onConfirm={() => void revoke(revoking)}
          onCancel={() => setRevoking(null)}
        >
          <p>Thiết bị này sẽ không gửi bài và không gọi AI được nữa.</p>
          <p>Muốn dùng lại, anh/chị phải tạo token mới và cài lại app.</p>
        </ConfirmDialog>
      )}
    </>
  );
}

// ---------- AI usage ----------

function AiUsageView() {
  const [state, reload] = useLoad(() => api.aiUsage(AI_DAYS), []);
  return (
    <LoadView state={state} onRetry={reload}>
      {(usage) => <AiUsageBody usage={usage} />}
    </LoadView>
  );
}

function AiUsageBody({ usage }: { usage: AiUsage }) {
  const today = vnToday();
  const days = fillDays(usage.daily, addDays(today, -(AI_DAYS - 1)), today, (day) => ({
    day,
    calls: 0,
    errors: 0,
    costMicroUsd: 0,
  }));
  const todayRow = days[days.length - 1];
  const monthLimitMicro = Math.round(usage.limits.monthlyUsd * 1_000_000);
  const totalErrors = usage.errorsByCode.reduce((sum, row) => sum + row.count, 0);
  const hasCalls = usage.daily.some((day) => day.calls > 0);

  return (
    <div className="stack">
      <div className="card">
        <Meter
          label="Chi phí tháng này (ước tính)"
          value={usage.monthCostMicroUsd}
          max={monthLimitMicro}
          valueText={`${formatUsd(usage.monthCostMicroUsd)} / ${formatUsd(monthLimitMicro)} · ${formatVnd(usage.monthCostMicroUsd)}`}
        />
        <Meter
          label="Số lần gọi AI hôm nay"
          value={todayRow?.calls ?? 0}
          max={usage.limits.dailyCalls}
          valueText={`${todayRow?.calls ?? 0} / ${usage.limits.dailyCalls} lần`}
        />
        <p className="section-note">
          Tính theo giá trong app, {groupThousands(VND_PER_USD)}đ = 1 USD. Số chính xác ở Usage trên Claude Console.
        </p>
      </div>

      <figure className="chart-card">
        <figcaption className="chart-head">
          <span className="chart-title">Chi phí mỗi ngày ({AI_DAYS} ngày)</span>
          <span className="chart-aside">đồng (ước tính)</span>
        </figcaption>
        {!hasCalls ? (
          <Empty>Chưa có lần gọi AI nào trong {AI_DAYS} ngày qua.</Empty>
        ) : (
          <>
            <DailyBars
              data={days}
              valueOf={(day) => Math.round((day.costMicroUsd * VND_PER_USD) / 1_000_000)}
              axisFormat={(value) => `${groupThousands(value)}đ`}
              tooltipValue={(day) => `${formatUsdPrecise(day.costMicroUsd)} (${formatVnd(day.costMicroUsd)})`}
              tooltipLines={(day) => [`${day.calls} lần gọi`, `${day.errors} lỗi`]}
            />
            <TableView caption="Chi phí AI mỗi ngày">
              <thead>
                <tr>
                  <th scope="col">Ngày</th>
                  <th scope="col">Lần gọi</th>
                  <th scope="col">Lỗi</th>
                  <th scope="col">Chi phí</th>
                </tr>
              </thead>
              <tbody>
                {[...days]
                  .filter((day) => day.calls > 0)
                  .reverse()
                  .map((day) => (
                    <tr key={day.day}>
                      <td>{dayTitle(day.day)}</td>
                      <td className="num">{day.calls}</td>
                      <td className="num">{day.errors}</td>
                      <td className="num">{formatUsdPrecise(day.costMicroUsd)}</td>
                    </tr>
                  ))}
              </tbody>
            </TableView>
          </>
        )}
      </figure>

      <div className="card">
        <h3>Lỗi AI theo mã ({AI_DAYS} ngày)</h3>
        {usage.errorsByCode.length === 0 ? (
          <p className="muted">Không có lỗi nào.</p>
        ) : (
          <MeterList
            label="Lỗi AI theo mã"
            rows={[...usage.errorsByCode]
              .sort((a, b) => b.count - a.count)
              .map((row) => ({
                key: row.code,
                name: aiErrorText(row.code),
                detail: row.code,
                ratio: totalErrors > 0 ? row.count / totalErrors : 0,
                figure: `${row.count} lần`,
              }))}
          />
        )}
      </div>
    </div>
  );
}

// ---------- App errors ----------

const EVENTS_PAGE = 20;

function AppErrors({ nicknames }: { nicknames: ReadonlyMap<string, string> }) {
  const [state, reload] = useLoad(() => api.appEvents(100), []);
  const [shown, setShown] = useState(EVENTS_PAGE);
  return (
    <LoadView state={state} onRetry={reload}>
      {(data) =>
        data.events.length === 0 ? (
          <Empty>Không có lỗi nào.</Empty>
        ) : (
          <>
            <ul className="list">
              {data.events.slice(0, shown).map((event) => (
                <AppEventRow key={event.id} event={event} nickname={event.profileId ? nicknames.get(event.profileId) : undefined} />
              ))}
            </ul>
            {shown < data.events.length && (
              <button type="button" className="btn btn-wide" onClick={() => setShown((value) => value + EVENTS_PAGE)}>
                Xem thêm
              </button>
            )}
          </>
        )
      }
    </LoadView>
  );
}

function AppEventRow({ event, nickname }: { event: AppEvent; nickname: string | undefined }) {
  return (
    <li className="list-row">
      <div className="row-main">
        <div className="row-title">
          <Chip tone={event.kind === "CRASH" ? "bad" : "neutral"}>{appEventKindText(event.kind)}</Chip>{" "}
          <span className="mono">{event.detail}</span>
        </div>
        <div className="row-sub">
          {formatTimeDate(event.at)} · bản {event.appVersion}
          {nickname && ` · ${nickname}`}
        </div>
      </div>
    </li>
  );
}

// ---------- Log out ----------

function Logout() {
  const navigate = useNavigate();
  const [me] = useLoad(() => api.me(), []);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function logout() {
    setBusy(true);
    setError(null);
    try {
      await api.logout();
      window.google?.accounts.id.disableAutoSelect();
      void navigate("/login", { replace: true });
    } catch (thrown) {
      setError(errorText(toApiError(thrown)));
      setBusy(false);
    }
  }

  return (
    <div className="card">
      {me.status === "ready" && <p>Đang đăng nhập: {me.data.email}</p>}
      {error && <Banner tone="error">{error}</Banner>}
      <button type="button" className="btn" onClick={() => void logout()} disabled={busy}>
        {busy ? "Đang đăng xuất…" : "Đăng xuất"}
      </button>
    </div>
  );
}
