// /login: the Google button. The Google ID token goes to POST /api/web/auth/google, and the Worker
// answers with the hb_session cookie (HttpOnly). Then we go back to the page the user wanted.

import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router";
import { api, toApiError } from "../api";
import { loadGsi } from "../gsi";
import { isMockMode } from "../mode";
import { Banner, errorText } from "../ui";

type Status = "loading" | "ready" | "signing" | { error: string };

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
      </div>
    </main>
  );
}
