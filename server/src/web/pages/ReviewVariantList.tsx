// The variants of one approved review item (CONTRACT.md §18), on the READY lesson page.
// - Each variant shows its status: "Dùng được" (READY), "Chờ duyệt" (PENDING), "Đã bỏ" (REJECTED).
// - A PENDING variant has "Duyệt" and "Bỏ". No editing: the parent only decides.
// - After a decision (or when the server changed nothing), the page loads the lesson again.
// - "Cần anh/chị xem" (Grok Bot, CONTRACT.md §21) sends a flag. An open flag shows above the buttons.
//   "Duyệt" / "Bỏ" stay, so the owner can decide. Only the flag button is hidden while a flag is open.
import { useState } from "react";
import type { WebReviewVariant } from "../../shared/web-api";
import { api } from "../api";
import { stripMarkup } from "../format";
import { useDecision } from "../hooks";
import { Banner, Chip, decisionErrorText } from "../ui";
import { FLAG_BUTTON_LABEL, FlagDialog, OpenFlagBox } from "./FlagParts";

type Status = WebReviewVariant["status"];
type Action = "APPROVE" | "REJECT";

export const VARIANT_STATUS_TEXT: Record<Status, string> = {
  READY: "Dùng được",
  PENDING: "Chờ duyệt",
  REJECTED: "Đã bỏ",
};

const STATUS_TONE: Record<Status, "good" | "warn" | "neutral"> = { READY: "good", PENDING: "warn", REJECTED: "neutral" };

/**
 * @param variants the variants of one item (any order; shown by position).
 * @param onChanged called after a decision, and when the server changed nothing (the page is old).
 */
export function ReviewVariantList({ variants, onChanged }: { variants: readonly WebReviewVariant[]; onChanged: () => void }) {
  if (variants.length === 0) return null;
  const sorted = [...variants].sort((a, b) => a.position - b.position || a.id.localeCompare(b.id));
  return (
    <div className="variant-list">
      <h4>Câu cùng dạng ({variants.length})</h4>
      <ul className="plain-list">
        {sorted.map((variant) => (
          <VariantRow key={`${variant.id}:${variant.status}`} variant={variant} onChanged={onChanged} />
        ))}
      </ul>
    </div>
  );
}

function VariantRow({ variant, onChanged }: { variant: WebReviewVariant; onChanged: () => void }) {
  const { run, busy } = useDecision();
  const [error, setError] = useState<string | null>(null);
  const [flagging, setFlagging] = useState(false);
  const openFlag = variant.openFlag ?? null;

  async function decide(action: Action) {
    setError(null);
    const outcome = await run(`${variant.id}:${action}`, (decisionId) => api.decideVariant(variant.id, { decisionId, action }));
    if (!outcome) return;
    if (outcome.kind === "done" || outcome.kind === "done_before") {
      onChanged();
      return;
    }
    setError(outcome.kind === "failed" ? decisionErrorText(outcome.error) : "Chưa lưu được thay đổi. Anh/chị thử lại nhé.");
  }

  return (
    <li className={`variant-row variant-${variant.status.toLowerCase()}`}>
      <div className="variant-head">
        <Chip tone={STATUS_TONE[variant.status]}>{VARIANT_STATUS_TEXT[variant.status]}</Chip>
      </div>
      <dl className="facts">
        <div className="info">
          <dt>Câu hỏi</dt>
          <dd>{stripMarkup(variant.question)}</dd>
        </div>
        <div className="info">
          <dt>Đáp án</dt>
          <dd>{stripMarkup(variant.answer)}</dd>
        </div>
        {variant.hint !== "" && (
          <div className="info">
            <dt>Gợi ý</dt>
            <dd>{stripMarkup(variant.hint)}</dd>
          </div>
        )}
      </dl>
      {openFlag && <OpenFlagBox flag={openFlag} />}
      {error && <Banner tone="error" onClose={() => setError(null)}>{error}</Banner>}
      {variant.status === "PENDING" && (
        <div className="action-buttons">
          {openFlag === null && (
            <button
              type="button"
              className="btn btn-small"
              disabled={busy}
              onClick={() => setFlagging(true)}
              data-testid="variant-flag-open"
              data-variant-id={variant.id}
            >
              {FLAG_BUTTON_LABEL}
            </button>
          )}
          <button
            type="button"
            className="btn btn-small btn-danger-ghost"
            disabled={busy}
            onClick={() => void decide("REJECT")}
            data-testid="variant-reject"
            data-variant-id={variant.id}
          >
            Bỏ
          </button>
          <button
            type="button"
            className="btn btn-small btn-primary"
            disabled={busy}
            onClick={() => void decide("APPROVE")}
            data-testid="variant-approve"
            data-variant-id={variant.id}
          >
            Duyệt
          </button>
        </div>
      )}
      {flagging && (
        <FlagDialog
          title="Nhờ anh/chị xem câu này"
          send={(body) => api.flagVariant(variant.id, body)}
          onSent={() => {
            setFlagging(false);
            onChanged();
          }}
          onConflict={(text) => {
            setFlagging(false);
            setError(text);
            onChanged();
          }}
          onCancel={() => setFlagging(false)}
        />
      )}
    </li>
  );
}
