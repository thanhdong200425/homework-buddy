// @vitest-environment jsdom
import { screen, within } from "@testing-library/react";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const now = Date.now();
const minutesAgo = (m: number) => new Date(now - m * 60_000).toISOString();

const OVERVIEW = {
  kids: [
    {
      profileId: "p1",
      nickname: "Bé lớp 2",
      grade: 2,
      animal: "TIGER",
      color: "ORANGE",
      streakDays: 5,
      doneToday: true,
      lastSessionAt: minutesAgo(30),
      pendingLessons: 2,
      openHelp: 1,
    },
    {
      profileId: "p2",
      nickname: "Bé lớp 4",
      grade: 4,
      animal: null,
      color: null,
      streakDays: 0,
      doneToday: false,
      lastSessionAt: null,
      pendingLessons: 0,
      openHelp: 0,
    },
  ],
  devices: [
    { id: "d1", name: "Tablet Tab S10 FE", createdAt: minutesAgo(9000), lastSeenAt: minutesAgo(3), lastSyncAt: minutesAgo(3), revokedAt: null },
    { id: "d0", name: "Tablet cũ", createdAt: minutesAgo(90000), lastSeenAt: null, lastSyncAt: null, revokedAt: minutesAgo(80000) },
  ],
};

describe("overview page", () => {
  it("renders one card per child from the API answer", async () => {
    fakeFetch({ "GET /api/web/overview": json(200, OVERVIEW) });
    renderAt("/");

    const first = within(await screen.findByRole("article", { name: "Bé lớp 2" }));
    expect(first.getByText("Lớp 2")).toBeTruthy();
    expect(first.getByText(/Chuỗi 5 ngày/)).toBeTruthy();
    expect(first.getByText("Hôm nay đã học")).toBeTruthy();
    expect(first.getByText(/Buổi gần nhất: Hôm nay/)).toBeTruthy();
    expect(first.getByRole("link", { name: "2 bài chờ duyệt" }).getAttribute("href")).toBe("/lessons");
    expect(first.getByRole("link", { name: "1 câu cần anh/chị" }).getAttribute("href")).toBe("/help");
    expect(first.getByRole("link", { name: /Bé lớp 2/ }).getAttribute("href")).toBe("/kids/p1");

    // CONTRACT.md §20: the friend next to the nickname; the heading name stays the nickname.
    expect(first.getByRole("heading", { name: "Bé lớp 2" }).textContent).toBe("🐯 Bé lớp 2");

    const second = within(screen.getByRole("article", { name: "Bé lớp 4" }));
    expect(second.getByRole("heading", { name: "Bé lớp 4" }).textContent).toBe("Bé lớp 4"); // no friend yet: nothing
    expect(second.getByText("Hôm nay chưa học")).toBeTruthy();
    expect(second.getByText("Chưa có buổi học nào")).toBeTruthy();
    expect(second.getByText("Chưa có chuỗi ngày học")).toBeTruthy();

    // Tablet sync line; revoked devices are not shown here.
    expect(screen.getByText(/Đồng bộ lần cuối: Hôm nay .* \(3 phút trước\)/)).toBeTruthy();
    expect(screen.queryByText("Tablet cũ")).toBeNull();
  });

  it("shows the empty state when there is no profile", async () => {
    fakeFetch({ "GET /api/web/overview": json(200, { kids: [], devices: [] }) });
    renderAt("/");
    expect(await screen.findByText(/Chưa có hồ sơ nào/)).toBeTruthy();
    expect(screen.getByText("Chưa có tablet nào được kết nối.")).toBeTruthy();
  });

  it("shows an error with 'Thử lại' when the server fails", async () => {
    fakeFetch({ "GET /api/web/overview": json(500, { code: "INTERNAL", message: "boom" }) });
    renderAt("/");
    expect(await screen.findByText("Máy chủ đang lỗi, anh/chị thử lại sau nhé.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeTruthy();
  });
});
