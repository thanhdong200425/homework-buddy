// /kids/:id?tab=rewards "Phần thưởng" (CONTRACT.md §15): the parent adds, edits and deletes the
// child's rewards, and sees every reward the child earned (used and not used).
// - The child sees a reward only after earning it, on the tablet. The web is the only place to edit.
// - A new reward keeps the same id after an error, so a retry never makes a second reward.

import { useRef, useState } from "react";
import type { z } from "zod";
import { api, toApiError } from "../api";
import type { KidRewards as KidRewardsSchema, RewardDto, RewardGrantRow } from "../../shared/web-api";
import { formatDay, formatDayTime } from "../format";
import { useLoad } from "../hooks";
import { Banner, Chip, ConfirmDialog, Empty, LoadView, Section, errorText } from "../ui";
import type { BannerTone } from "../ui";

type Reward = z.infer<typeof RewardDto>;
type Grant = z.infer<typeof RewardGrantRow>;
type Data = z.infer<typeof KidRewardsSchema>;

interface Notice {
  tone: BannerTone;
  text: string;
}

/** Quick picks for the emoji field. */
export const EMOJI_PICKS = ["🎁", "🍦", "🍕", "🧸", "🎮", "📺", "📚", "⚽"] as const;

// Same limits as WebRewardCreate (web-api.ts). zod counts code points, so we do too.
const MAX_EMOJI = 16;
const MAX_TITLE = 60;
const MAX_DAYS = 100;

export const MSG_EMOJI_RULE = "Anh/chị chọn hoặc nhập 1 emoji (tối đa 16 ký tự).";
export const MSG_TITLE_RULE = "Tên phần thưởng cần từ 1 đến 60 ký tự.";
export const MSG_DAYS_RULE = "Số ngày phải từ 1 đến 100.";

export function KidRewards({ profileId }: { profileId: string }) {
  const [state, reload] = useLoad(() => api.kidRewards(profileId), [profileId]);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [editing, setEditing] = useState<Reward | null>(null);
  const [deleting, setDeleting] = useState<Reward | null>(null);
  const [deleteBusy, setDeleteBusy] = useState(false);
  // The id of the next new reward. It stays the same after an error (the first request may have
  // been saved and only the answer was lost); it changes only after a success. It lives here, not
  // in the form, so it also stays when the form changes to "edit" and back.
  const createId = useRef(crypto.randomUUID());

  async function remove(reward: Reward) {
    setDeleteBusy(true);
    try {
      await api.deleteReward(reward.id);
      setNotice({ tone: "success", text: "Đã xoá phần thưởng." });
      if (editing?.id === reward.id) setEditing(null);
      reload();
    } catch (thrown) {
      setNotice({ tone: "error", text: errorText(toApiError(thrown)) });
    } finally {
      setDeleteBusy(false);
      setDeleting(null);
    }
  }

  function saved(text: string) {
    setEditing(null);
    setNotice({ tone: "success", text });
    reload();
  }

  return (
    <LoadView state={state} onRetry={reload}>
      {(data: Data) => (
        <>
          <Section title="Phần thưởng">
            <p className="section-note">
              Em nhận phần thưởng khi chuỗi ngày học đủ số ngày. Chuỗi đang có cũng được tính, miễn là em học ít nhất 1
              ngày kể từ ngày tạo phần thưởng. Em chỉ thấy phần thưởng sau khi nhận.
            </p>
            {notice && (
              <Banner tone={notice.tone} onClose={() => setNotice(null)}>
                {notice.text}
              </Banner>
            )}
            {data.rewards.length === 0 ? (
              <Empty>Chưa có phần thưởng nào.</Empty>
            ) : (
              <ul className="list">
                {data.rewards.map((reward) => (
                  <li key={reward.id} className="list-row">
                    <div className="row-main">
                      <div className="row-title">
                        {reward.emoji} {reward.title} <span className="muted">· chuỗi {reward.streakDays} ngày</span>
                      </div>
                    </div>
                    <div className="row-actions">
                      <button
                        type="button"
                        className="btn btn-small"
                        aria-label={`Sửa ${reward.title}`}
                        onClick={() => {
                          setNotice(null);
                          setEditing(reward);
                        }}
                      >
                        Sửa
                      </button>
                      <button
                        type="button"
                        className="btn btn-small btn-danger-ghost"
                        aria-label={`Xoá ${reward.title}`}
                        onClick={() => setDeleting(reward)}
                        disabled={deleteBusy}
                      >
                        Xoá
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            )}
            <RewardForm
              key={editing?.id ?? "new"}
              profileId={profileId}
              editing={editing}
              createId={createId}
              onSaved={saved}
              onCancel={() => setEditing(null)}
            />
          </Section>
          <Section title="Lịch sử">
            {data.grants.length === 0 ? (
              <Empty>Chưa có phần thưởng nào được nhận.</Empty>
            ) : (
              <ul className="list">
                {data.grants.map((grant) => (
                  <GrantRow key={grant.id} grant={grant} />
                ))}
              </ul>
            )}
          </Section>
          {deleting && (
            <ConfirmDialog
              title="Xoá phần thưởng này?"
              confirmLabel="Xoá"
              tone="danger"
              busy={deleteBusy}
              onConfirm={() => void remove(deleting)}
              onCancel={() => setDeleting(null)}
            >
              <p>
                {deleting.emoji} {deleting.title}
              </p>
              <p>Phần thưởng em đã nhận mà chưa dùng vẫn giữ nguyên.</p>
            </ConfirmDialog>
          )}
        </>
      )}
    </LoadView>
  );
}

function GrantRow({ grant }: { grant: Grant }) {
  const used = grant.usedAt !== null;
  return (
    <li className="list-row">
      <div className="row-main">
        <div className="row-title">
          {grant.emoji} {grant.title} {used ? <Chip>Đã dùng</Chip> : <Chip tone="accent">Chưa dùng</Chip>}
        </div>
        <div className="row-sub">
          Nhận {formatDay(grant.earnedOn)} · chuỗi {grant.streakDays} ngày
        </div>
        {grant.usedAt !== null && <div className="row-sub">Dùng {formatDayTime(grant.usedAt)}</div>}
      </div>
    </li>
  );
}

/** The checked form values, or the message of the first problem. */
function validate(emoji: string, title: string, days: string): { emoji: string; title: string; streakDays: number } | string {
  const e = emoji.trim();
  const t = title.trim();
  const n = /^\d{1,3}$/.test(days.trim()) ? Number(days.trim()) : NaN;
  if (e === "" || [...e].length > MAX_EMOJI) return MSG_EMOJI_RULE;
  if (t === "" || [...t].length > MAX_TITLE) return MSG_TITLE_RULE;
  if (!Number.isInteger(n) || n < 1 || n > MAX_DAYS) return MSG_DAYS_RULE;
  return { emoji: e, title: t, streakDays: n };
}

/** Add a new reward, or edit [editing]. */
function RewardForm({
  profileId,
  editing,
  createId,
  onSaved,
  onCancel,
}: {
  profileId: string;
  editing: Reward | null;
  createId: { current: string };
  onSaved: (text: string) => void;
  onCancel: () => void;
}) {
  const [emoji, setEmoji] = useState(editing?.emoji ?? EMOJI_PICKS[0]);
  const [title, setTitle] = useState(editing?.title ?? "");
  const [days, setDays] = useState(editing ? String(editing.streakDays) : "3");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit() {
    if (busy) return;
    const checked = validate(emoji, title, days);
    if (typeof checked === "string") {
      setError(checked);
      return;
    }
    setError(null);
    setBusy(true);
    try {
      if (editing) {
        await api.updateReward(editing.id, checked);
        onSaved("Đã lưu phần thưởng.");
      } else {
        await api.createReward({ id: createId.current, profileId, ...checked });
        createId.current = crypto.randomUUID();
        setTitle("");
        onSaved("Đã thêm phần thưởng.");
      }
    } catch (thrown) {
      setError(errorText(toApiError(thrown)));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form
      className="card reward-form"
      aria-label={editing ? "Sửa phần thưởng" : "Thêm phần thưởng"}
      onSubmit={(event) => {
        event.preventDefault();
        void submit();
      }}
    >
      <h3>{editing ? "Sửa phần thưởng" : "Thêm phần thưởng"}</h3>
      <div className="field">
        <span className="field-label" id="reward-emoji-picks">
          Chọn nhanh
        </span>
        <div className="chip-group" role="group" aria-labelledby="reward-emoji-picks">
          {EMOJI_PICKS.map((pick) => (
            <button
              key={pick}
              type="button"
              className={pick === emoji.trim() ? "chip-radio chip-radio-on emoji-pick" : "chip-radio emoji-pick"}
              aria-pressed={pick === emoji.trim()}
              onClick={() => setEmoji(pick)}
              disabled={busy}
            >
              {pick}
            </button>
          ))}
        </div>
      </div>
      <div className="reward-fields">
        <label className="field">
          <span className="field-label">Emoji</span>
          <input type="text" value={emoji} onChange={(event) => setEmoji(event.target.value)} disabled={busy} />
        </label>
        <label className="field field-grow">
          <span className="field-label">Tên phần thưởng</span>
          <input
            type="text"
            value={title}
            maxLength={MAX_TITLE}
            placeholder="Ví dụ: Ăn kem"
            onChange={(event) => setTitle(event.target.value)}
            disabled={busy}
          />
        </label>
        <label className="field">
          <span className="field-label">Số ngày liên tiếp</span>
          <input
            type="text"
            inputMode="numeric"
            value={days}
            maxLength={3}
            onChange={(event) => setDays(event.target.value)}
            disabled={busy}
          />
        </label>
      </div>
      {error && <Banner tone="error">{error}</Banner>}
      <div className="form-actions">
        <button type="submit" className="btn btn-primary" disabled={busy}>
          {busy ? "Đang lưu…" : editing ? "Lưu" : "Thêm phần thưởng"}
        </button>
        {editing && (
          <button type="button" className="btn btn-ghost" onClick={onCancel} disabled={busy}>
            Hủy
          </button>
        )}
      </div>
    </form>
  );
}
