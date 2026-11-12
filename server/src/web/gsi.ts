// Google Identity Services (the "Sign in with Google" button).
// We load https://accounts.google.com/gsi/client only on the login page, and only once.
// Only the types we use are declared here.

export interface GsiCredentialResponse {
  /** The Google ID token (a JWT). The Worker checks it. */
  credential: string;
}

export interface GsiId {
  initialize(config: {
    client_id: string;
    callback: (response: GsiCredentialResponse) => void;
    ux_mode?: "popup" | "redirect";
    auto_select?: boolean;
    cancel_on_tap_outside?: boolean;
    itp_support?: boolean;
  }): void;
  renderButton(
    parent: HTMLElement,
    options: {
      type?: "standard" | "icon";
      theme?: "outline" | "filled_blue" | "filled_black";
      size?: "large" | "medium" | "small";
      text?: "signin_with" | "signup_with" | "continue_with" | "signin";
      shape?: "rectangular" | "pill" | "circle" | "square";
      logo_alignment?: "left" | "center";
      width?: number;
      locale?: string;
    },
  ): void;
  disableAutoSelect(): void;
}

declare global {
  interface Window {
    google?: { accounts: { id: GsiId } };
  }
}

const GSI_SRC = "https://accounts.google.com/gsi/client";
let loading: Promise<GsiId> | null = null;

/** Loads the Google script once. Rejects when it cannot load (offline, blocked by CSP). */
export function loadGsi(): Promise<GsiId> {
  const ready = window.google?.accounts?.id;
  if (ready) return Promise.resolve(ready);
  if (loading) return loading;
  loading = new Promise<GsiId>((resolve, reject) => {
    const script = document.createElement("script");
    script.src = GSI_SRC;
    script.async = true;
    script.defer = true;
    script.onload = () => {
      const id = window.google?.accounts?.id;
      if (id) resolve(id);
      else reject(new Error("GsiMissing"));
    };
    script.onerror = () => {
      // Allow a new try later (for example after the network is back).
      loading = null;
      script.remove();
      reject(new Error("GsiLoadFailed"));
    };
    document.head.appendChild(script);
  });
  return loading;
}
