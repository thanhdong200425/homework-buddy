// @vitest-environment jsdom
// A bot session (CONTRACT.md §21) sees only "Duyệt bài"; other pages go to /lessons. The owner is unchanged.
import { screen, waitFor, within } from "@testing-library/react";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const overview = { kids: [], devices: [] };

describe("bot navigation", () => {
  it("the bot sees only Duyệt bài, and / goes to /lessons", async () => {
    fakeFetch({
      "GET /api/web/auth/me": json(200, { email: "bot@example.com", role: "bot" }),
      "GET /api/web/overview": json(403, { code: "FORBIDDEN", message: "Not for the bot" }),
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/");
    expect(await screen.findByText("Không có bài nào cần duyệt.")).toBeTruthy();
    const nav = within(screen.getByRole("navigation", { name: "Menu chính" }));
    expect(nav.getAllByRole("link").map((link) => link.textContent)).toEqual(["Duyệt bài"]);
  });

  it("the bot is sent from /help to /lessons", async () => {
    fakeFetch({
      "GET /api/web/auth/me": json(200, { email: "bot@example.com", role: "bot" }),
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/help");
    expect(await screen.findByText("Không có bài nào cần duyệt.")).toBeTruthy();
  });

  it("the owner (or an older server with no role) keeps the full menu and the overview", async () => {
    const fake = fakeFetch({
      "GET /api/web/auth/me": json(200, { email: "a@example.com" }),
      "GET /api/web/overview": json(200, overview),
    });
    renderAt("/");
    await waitFor(() =>
      expect(within(screen.getByRole("navigation", { name: "Menu chính" })).getAllByRole("link")).toHaveLength(4),
    );
    expect(fake.calls.some((call) => call.path === "/api/web/lessons")).toBe(false);
  });
});
