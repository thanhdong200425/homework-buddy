// /login: the Google button. The Google ID token goes to POST /api/web/auth/google, and the Worker
// answers with the hb_session cookie (HttpOnly). Then we go back to the page the user wanted.
// "Đăng nhập bằng email" (Grok Bot, CONTRACT.md §21): a small email + password form behind a link.
// The autocomplete names help the bot's browser find the fields.

import { useEffect, useId, useRef, useState } from "react";
import type { FormEvent } from "react";
import { useLocation, useNavigate } from "react-router";
import { api, roleOf, toApiError } from "../api";
import type { WebRole } from "../../shared/web-api";
import { botMayOpen } from "../botRoutes";
import type { ApiError } from "../api";
import { loadGsi } from "../gsi";
import { isMockMode } from "../mode";
import { Banner, errorText } from "../ui";

type Status = "loading" | "ready" | "signing" | { error: string };

export const MSG_BAD_PASSWORD = "Sai email hoặc mật khẩu";
export const MSG_LOCKED = "Thử sai nhiều lần, chờ 15 phút";

/** The text for a failed email + password login. */
export function passwordLoginErrorText(error: ApiError): string {
  if (error.kind === "unauthorized") return MSG_BAD_PASSWORD;
  if (error.status === 429) return MSG_LOCKED;
  return errorText(error);
}

function backTo(state: unknown): string {
  if (typeof state === "object" && state !== null && "from" in state) {
    const from = (state as { from: unknown }).from;
    if (typeof from === "string" && from.startsWith("/") && !from.startsWith("/login")) return from;
  }
  return "/";
}

export function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const target = backTo(location.state);
  const buttonRef = useRef<HTMLDivElement>(null);
  const [status, setStatus] = useState<Status>("loading");
  const [attempt, setAttempt] = useState(0);
  // `import.meta.env.DEV &&` so the production build drops the mock button.
  const mock = import.meta.env.DEV && isMockMode();

  async function onCredential(credential: string) {
    setStatus("signing");
    try {
      await api.login(credential);
      navigate(target, { replace: true });
    } catch (thrown) {
      const error = toApiError(thrown);
      setStatus({
        error:
          error.kind === "unauthorized" || error.kind === "forbidden"
            ? "Tài khoản Google này không được phép dùng trang này."
            : errorText(error),
      });
    }
  }
  // The Google callback is set once; it must call the newest onCredential.
  const onCredentialRef = useRef(onCredential);
  onCredentialRef.current = onCredential;

  useEffect(() => {
    if (mock) {
      setStatus("ready");
      return;
    }
    let alive = true;
    void (async () => {
      try {
        const config = await api.authConfig();
        const gsi = await loadGsi();
        if (!alive || buttonRef.current === null) return;
        gsi.initialize({
          client_id: config.googleClientId,
          callback: (response) => void onCredentialRef.current(response.credential),
          ux_mode: "popup",
          auto_select: false,
          cancel_on_tap_outside: true,
        });
        buttonRef.current.replaceChildren();
        gsi.renderButton(buttonRef.current, {
          type: "standard",
          theme: "outline",
          size: "large",
          text: "signin_with",
          shape: "pill",
          logo_alignment: "left",
          width: 280,
          locale: "vi",
        });
        setStatus("ready");
      } catch (thrown) {
        if (!alive) return;
        const error = toApiError(thrown);
        setStatus({
          error:
            thrown instanceof Error && thrown.message.startsWith("Gsi")
              ? "Chưa tải được nút đăng nhập Google. Anh/chị kiểm tra mạng rồi thử lại."
              : errorText(error),
        });
      }
    })();
    return () => {
      alive = false;
    };
  }, [mock, attempt]);

  return (
    <main className="login">
      <div className="login-card">
        <div className="login-logo" aria-hidden="true">
          📚
        </div>
        <h1>Homework Buddy</h1>
        <p className="login-text">Trang quản lý cho anh/chị: xem bài của các em, duyệt bài và trả lời khi em cần giúp.</p>
        {mock ? (
          <button type="button" className="btn btn-primary btn-wide" onClick={() => void onCredential("mock-credential-for-dev")}>
            Đăng nhập (dữ liệu giả)
          </button>
        ) : (
          <div ref={buttonRef} className="gsi-button" />
        )}
        {status === "loading" && <p className="login-hint">Đang tải nút đăng nhập…</p>}
        {status === "signing" && <p className="login-hint">Đang đăng nhập…</p>}
        {typeof status === "object" && (
          <Banner tone="error">
            <p>{status.error}</p>
            <button
              type="button"
              className="btn btn-small"
              onClick={() => {
                setStatus("loading");
                setAttempt((value) => value + 1);
              }}
            >
              Thử lại
            </button>
          </Banner>
        )}
        <p className="login-hint">Chỉ một tài khoản Google được phép đăng nhập.</p>
        <EmailLogin onDone={(role) => navigate(role === "bot" && !botMayOpen(target) ? "/lessons" : target, { replace: true })} />
      </div>
    </main>
  );
}

/** "Đăng nhập bằng email": a link that opens the email + password form. */
function EmailLogin({ onDone }: { onDone: (role: WebRole) => void }) {
  const emailId = useId();
  const passwordId = useId();
  const [open, setOpen] = useState(false);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const emailRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (open) emailRef.current?.focus();
  }, [open]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy || email.trim() === "" || password === "") return;
    setBusy(true);
    setError(null);
    try {
      const me = await api.passwordLogin(email.trim(), password);
      onDone(roleOf(me));
    } catch (thrown) {
      const failed = toApiError(thrown);
      setError(passwordLoginErrorText(failed));
      if (failed.kind === "unauthorized") setPassword("");
      setBusy(false);
    }
  }

  if (!open) {
    return (
      <button type="button" className="text-link" onClick={() => setOpen(true)} data-testid="bot-login-toggle">
        Đăng nhập bằng email
      </button>
    );
  }
  return (
    <form className="login-form" onSubmit={(event) => void submit(event)} aria-label="Đăng nhập bằng email">
      <div className="field">
        <label className="field-label" htmlFor={emailId}>
          Email
        </label>
        <input
          ref={emailRef}
          id={emailId}
          type="email"
          name="email"
          autoComplete="username"
          value={email}
          onChange={(event) => setEmail(event.target.value)}
          required
          disabled={busy}
          data-testid="bot-email"
        />
      </div>
      <div className="field">
        <label className="field-label" htmlFor={passwordId}>
          Mật khẩu
        </label>
        <input
          id={passwordId}
          type="password"
          name="password"
          autoComplete="current-password"
          value={password}
          onChange={(event) => setPassword(event.target.value)}
          required
          disabled={busy}
          data-testid="bot-password"
        />
      </div>
      {error && <Banner tone="error">{error}</Banner>}
      <button type="submit" className="btn btn-primary" disabled={busy} data-testid="bot-login">
        {busy ? "Đang đăng nhập…" : "Đăng nhập"}
      </button>
    </form>
  );
}
