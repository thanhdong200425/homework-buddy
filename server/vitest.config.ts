import { defineConfig } from "vitest/config";

// Tests run in Node. Worker code is tested with fakes (test/helpers) and PGlite for Postgres.
// Web tests live in test/web and start with "// @vitest-environment jsdom".
export default defineConfig({
  test: {
    globals: true,
    environment: "node",
    include: ["test/**/*.test.ts", "test/**/*.test.tsx"],
    testTimeout: 30_000,
  },
});
