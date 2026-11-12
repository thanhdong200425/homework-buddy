import { cloudflare } from "@cloudflare/vite-plugin";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

// One dev server for the Worker (API) and the React dashboard: http://localhost:8787
// The Android emulator reaches it at http://10.0.2.2:8787.
export default defineConfig({
  plugins: [react(), cloudflare()],
  server: { port: 8787, host: true, strictPort: true },
});
