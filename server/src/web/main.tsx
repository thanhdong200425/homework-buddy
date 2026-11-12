// OWNER: web. Entry of the React dashboard.
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import { setMockMode, wantsMock } from "./mode";
import "./styles.css";

async function start() {
  // Dev only: fake data in the browser (see mode.ts). In a production build `import.meta.env.DEV`
  // is false, so this branch and the mock module are removed from the bundle.
  if (import.meta.env.DEV && wantsMock()) {
    const { installMockApi } = await import("./mock/mockApi");
    installMockApi();
    setMockMode(true);
  }
  const root = document.getElementById("root");
  if (root) {
    createRoot(root).render(
      <StrictMode>
        <App />
      </StrictMode>,
    );
  }
}

void start();
