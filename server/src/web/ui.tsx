// Shared UI pieces: loading, error and empty states, banners, dialogs, photos, tabs.
// All text is Vietnamese. Plain CSS classes from styles.css.

import { useEffect, useId, useRef, useState } from "react";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { api } from "./api";
import type { ApiError } from "./api";
import type { Loaded } from "./hooks";
import type { Animal } from "../shared/api";
import { friendEmoji } from "./format";

// ---------- Errors ----------

export function errorText(error: ApiError): string {
  switch (error.kind) {
    case "network":
      return "Chưa kết nối được máy chủ. Anh/chị kiểm tra mạng rồi thử lại.";
    case "unauthorized":
      return "Phiên đăng nhập đã hết. Anh/chị đăng nhập lại nhé.";
    case "forbidden":
      return "Máy chủ từ chối yêu cầu này. Anh/chị tải lại trang rồi thử lại.";
    case "not_found":
      return "Không tìm thấy dữ liệu này.";
    case "already_decided":
      return "Việc này đã được xử lý ở nơi khác.";
    case "conflict":
      return "Chưa làm được lúc này, anh/chị thử lại sau ít phút.";
    case "invalid":
      return "Dữ liệu chưa hợp lệ, anh/chị kiểm tra lại nhé.";
    case "server":
      return error.code === "BUDGET_EXCEEDED"
        ? "Đã hết giới hạn gọi AI hôm nay hoặc tháng này."
        : "Máy chủ đang lỗi, anh/chị thử lại sau nhé.";
    case "bad_response":
      return "Dữ liệu máy chủ gửi về không đúng dạng. Anh/chị thử lại sau nhé.";
  }
}

/** The text for a failed decision. A network error uses the tablet's words. */
export function decisionErrorText(error: ApiError): string {
  return error.kind === "network" ? "Chưa gửi được, kiểm tra mạng rồi thử lại." : errorText(error);
}

// ---------- States ----------

export function Loading({ text = "Đang tải…" }: { text?: string }) {
  return (
    <div className="state state-loading" role="status" aria-live="polite">
      <span className="spinner" aria-hidden="true" />
      <span>{text}</span>
    </div>
  );
}

export function ErrorBox({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  return (
    <div className="state state-error" role="alert">
      <p>{errorText(error)}</p>
      {onRetry && (
        <button type="button" className="btn" onClick={onRetry}>
          Thử lại
        </button>
      )}
    </div>
  );
}

export function Empty({ children }: { children: ReactNode }) {
  return <p className="state state-empty">{children}</p>;
}

/** Loading → spinner, error → message + "Thử lại", ready → children(data). */
export function LoadView<T>({
  state,
  onRetry,
  children,
}: {
  state: Loaded<T>;
  onRetry: () => void;
  children: (data: T) => ReactNode;
}) {
  if (state.status === "loading") return <Loading />;
  if (state.status === "error") return <ErrorBox error={state.error} onRetry={onRetry} />;
  return <div className={state.reloading ? "reloading" : undefined}>{children(state.data)}</div>;
}

// ---------- Layout pieces ----------

export function PageTitle({
  title,
  subtitle,
  back,
}: {
  title: ReactNode;
  subtitle?: ReactNode;
  back?: { to: string; label: string };
}) {
  return (
    <header className="page-title">
      {back && (
        <Link to={back.to} className="back-link">
          <span aria-hidden="true">←</span> {back.label}
        </Link>
      )}
      <h1>{title}</h1>
      {subtitle && <p className="page-subtitle">{subtitle}</p>}
    </header>
  );
}

export function Section({ title, children, id, aside }: { title: ReactNode; children: ReactNode; id?: string; aside?: ReactNode }) {
  return (
    <section className="section" id={id}>
      <div className="section-head">
        <h2>{title}</h2>
        {aside}
      </div>
      {children}
    </section>
  );
}

export function Info({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="info">
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

/**
 * The child's friend next to the nickname (CONTRACT.md §20, view only). Nothing when the child has no
 * friend yet. aria-hidden: the nickname alone stays the name of the heading.
 */
export function Friend({ animal }: { animal: Animal | null }) {
  const emoji = friendEmoji(animal);
  if (emoji === null) return null;
  return (
    <span className="kid-friend" aria-hidden="true">
      {emoji}{" "}
    </span>
  );
}

export function Chip({ tone = "neutral", children }: { tone?: "good" | "bad" | "warn" | "neutral" | "accent"; children: ReactNode }) {
  return <span className={`chip chip-${tone}`}>{children}</span>;
}

export type BannerTone = "info" | "success" | "warn" | "error";

export function Banner({ tone, children, onClose }: { tone: BannerTone; children: ReactNode; onClose?: () => void }) {
  return (
    <div className={`banner banner-${tone}`} role={tone === "error" || tone === "warn" ? "alert" : "status"}>
      <div className="banner-text">{children}</div>
      {onClose && (
        <button type="button" className="icon-btn" onClick={onClose} aria-label="Đóng thông báo">
          ×
        </button>
      )}
    </div>
  );
}

// ---------- Tabs ----------

export function Tabs<K extends string>({
  tabs,
  value,
  onChange,
  label,
}: {
  tabs: readonly { key: K; label: string }[];
  value: K;
  onChange: (key: K) => void;
  label: string;
}) {
  return (
    <div className="tabs" role="tablist" aria-label={label}>
      {tabs.map((tab) => (
        <button
          key={tab.key}
          type="button"
          role="tab"
          aria-selected={tab.key === value}
          className={tab.key === value ? "tab tab-active" : "tab"}
          onClick={() => onChange(tab.key)}
        >
          {tab.label}
        </button>
      ))}
    </div>
  );
}

// ---------- Dialog ----------

/**
 * A small confirm dialog. Escape or a tap outside = cancel. The confirm button gets focus first,
 * except for a dangerous action (tone "danger"): then "Hủy" gets focus, so Enter does not destroy.
 */
export function ConfirmDialog({
  title,
  children,
  confirmLabel,
  cancelLabel = "Hủy",
  tone = "primary",
  busy = false,
  onConfirm,
  onCancel,
}: {
  title: string;
  children: ReactNode;
  confirmLabel: string;
  cancelLabel?: string;
  tone?: "primary" | "danger" | "good";
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  const titleId = useId();
  const confirmRef = useRef<HTMLButtonElement>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    (tone === "danger" ? cancelRef.current : confirmRef.current)?.focus();
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") onCancel();
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [tone, onCancel]);

  return (
    <div
      className="dialog-backdrop"
      onClick={(event) => {
        if (event.target === event.currentTarget) onCancel();
      }}
    >
      <div className="dialog" role="alertdialog" aria-modal="true" aria-labelledby={titleId}>
        <h2 id={titleId}>{title}</h2>
        <div className="dialog-body">{children}</div>
        <div className="dialog-actions">
          <button type="button" ref={cancelRef} className="btn btn-ghost" onClick={onCancel} disabled={busy}>
            {cancelLabel}
          </button>
          <button
            type="button"
            ref={confirmRef}
            className={`btn btn-${tone}`}
            onClick={onConfirm}
            disabled={busy}
          >
            {confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}

// ---------- Photos ----------

/**
 * One photo from /api/web/photos/:id. Tap opens it full size in a new tab (pinch to zoom there).
 * When it does not load, we ask the server why: 404 → "Ảnh đã hết hạn" (photos are kept 90 days).
 */
export function Photo({ url, label }: { url: string; label: string }) {
  const [problem, setProblem] = useState<null | "checking" | "expired" | "error">(null);
  const [attempt, setAttempt] = useState(0);

  if (problem === "expired") {
    return (
      <figure className="photo photo-missing">
        <div className="photo-box">
          <span>Ảnh đã hết hạn</span>
          <small>Ảnh chỉ được giữ 90 ngày.</small>
        </div>
        <figcaption>{label}</figcaption>
      </figure>
    );
  }
  if (problem === "error" || problem === "checking") {
    return (
      <figure className="photo photo-missing">
        <div className="photo-box">
          {problem === "checking" ? (
            <span>Đang kiểm tra ảnh…</span>
          ) : (
            <>
              <span>Chưa tải được ảnh</span>
              <button
                type="button"
                className="btn btn-small"
                onClick={() => {
                  setProblem(null);
                  setAttempt((value) => value + 1);
                }}
              >
                Thử lại
              </button>
            </>
          )}
        </div>
        <figcaption>{label}</figcaption>
      </figure>
    );
  }
  return (
    <figure className="photo">
      <a href={url} target="_blank" rel="noopener noreferrer" className="photo-box" aria-label={`${label} (mở ảnh lớn)`}>
        <img
          key={attempt}
          src={url}
          alt={label}
          loading="lazy"
          decoding="async"
          onError={() => {
            setProblem("checking");
            void api.photoProblem(url).then((result) => setProblem(result === "expired" ? "expired" : "error"));
          }}
        />
      </a>
      <figcaption>{label}</figcaption>
    </figure>
  );
}

export function PhotoGrid({ photos }: { photos: readonly { key: string; url: string; label: string }[] }) {
  if (photos.length === 0) return <Empty>Không có ảnh.</Empty>;
  return (
    <div className="photo-grid">
      {photos.map((photo) => (
        <Photo key={photo.key} url={photo.url} label={photo.label} />
      ))}
    </div>
  );
}
