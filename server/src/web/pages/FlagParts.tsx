// "Cần anh/chị xem" (Grok Bot, CONTRACT.md §21): the dialog that sends a flag, and the box that
// shows an open flag. Used by the lesson page and by the variant list.
// - The note is shown as plain text (React escapes it). Never as HTML.
// - The data-testid names are stable: the bot and the tests find the fields with them.

import { useEffect, useId, useRef, useState } from "react";
import type { FlagCategory, OpenFlag } from "../../shared/web-api";
import { toApiError } from "../api";
import type { ApiError } from "../api";
import { FLAG_CATEGORIES, FLAG_CATEGORY_TEXT } from "../format";
import { Banner, decisionErrorText } from "../ui";

export const FLAG_BUTTON_LABEL = "Cần anh/chị xem";
export const MAX_FLAG_NOTE = 500;

/** The text for a failed flag. 409: someone flagged or decided it first. */
export function flagErrorText(error: ApiError): string {
  if (error.rawCode === "ALREADY_FLAGGED") return "Mục này đã được gửi cho anh/chị xem rồi.";
  if (error.rawCode === "NOT_PENDING") return "Mục này đã được xử lý rồi.";
  return decisionErrorText(error);
}

/** A yellow box: why the bot asks the owner to look, and its note. */
export function OpenFlagBox({ flag }: { flag: OpenFlag }) {
  return (
    <div className="banner banner-warn flag-box" data-testid="open-flag">
      <div className="banner-text">
        <p>
          <strong>Bot cần anh/chị xem: {FLAG_CATEGORY_TEXT[flag.category]}</strong>
        </p>
        {flag.note.trim() !== "" && (
          <p className="pre-wrap" data-testid="open-flag-note">
            {flag.note}
          </p>
        )}
      </div>
    </div>
  );
}

/**
 * The dialog: one category (radio list) + a note (required, at most 500 characters) + "Gửi" / "Huỷ".
 * @param send sends the flag. A thrown error stays in the dialog as a message.
 * @param onConflict called on a 409 (already flagged or decided): the caller closes and reloads.
 */
export function FlagDialog({
  title,
  send,
  onSent,
  onConflict,
  onCancel,
}: {
  title: string;
  send: (body: { category: FlagCategory; note: string }) => Promise<unknown>;
  onSent: () => void;
  onConflict: (text: string) => void;
  onCancel: () => void;
}) {
  const titleId = useId();
  const noteId = useId();
  const [category, setCategory] = useState<FlagCategory | null>(null);
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const firstRadio = useRef<HTMLInputElement>(null);
  const sending = useRef(false);
  const ready = category !== null && note.trim() !== "" && note.trim().length <= MAX_FLAG_NOTE;

  useEffect(() => {
    firstRadio.current?.focus();
  }, []);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !sending.current) onCancel();
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [onCancel]);

  async function submit() {
    if (!ready || category === null || sending.current) return;
    sending.current = true;
    setBusy(true);
    setError(null);
    try {
      await send({ category, note: note.trim() });
      onSent();
    } catch (thrown) {
      const failed = toApiError(thrown);
      if (failed.kind === "conflict") onConflict(flagErrorText(failed));
      else setError(flagErrorText(failed));
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  return (
    <div
      className="dialog-backdrop"
      onClick={(event) => {
        if (event.target === event.currentTarget && !sending.current) onCancel();
      }}
    >
      <div className="dialog" role="dialog" aria-modal="true" aria-labelledby={titleId} data-testid="flag-dialog">
        <h2 id={titleId}>{title}</h2>
        <form
          className="dialog-body"
          onSubmit={(event) => {
            event.preventDefault();
            void submit();
          }}
        >
          <fieldset className="field">
            <legend className="field-label">Lý do</legend>
            <div className="chip-group">
              {FLAG_CATEGORIES.map((value, index) => (
                <label key={value} className={value === category ? "chip-radio chip-radio-on" : "chip-radio"}>
                  <input
                    ref={index === 0 ? firstRadio : undefined}
                    type="radio"
                    name="flag-category"
                    value={value}
                    checked={value === category}
                    onChange={() => setCategory(value)}
                    disabled={busy}
                    data-testid={`flag-category-${value}`}
                  />
                  {FLAG_CATEGORY_TEXT[value]}
                </label>
              ))}
            </div>
          </fieldset>
          <div className="field">
            <label className="field-label" htmlFor={noteId}>
              Ghi chú cho anh/chị
            </label>
            <textarea
              id={noteId}
              rows={3}
              value={note}
              onChange={(event) => setNote(event.target.value)}
              maxLength={MAX_FLAG_NOTE}
              required
              disabled={busy}
              data-testid="flag-note"
            />
            <span className="field-help field-count">
              {note.length}/{MAX_FLAG_NOTE}
            </span>
          </div>
          {error && <Banner tone="error">{error}</Banner>}
          <div className="dialog-actions">
            <button type="button" className="btn btn-ghost" onClick={onCancel} disabled={busy} data-testid="flag-cancel">
              Huỷ
            </button>
            <button type="submit" className="btn btn-primary" disabled={busy || !ready} data-testid="flag-submit">
              {busy ? "Đang gửi…" : "Gửi"}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
