// @vitest-environment jsdom
// The "Phần thưởng" tab on /kids/:id (CONTRACT.md §15).
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { formatDayTime } from "../../src/web/format";
import { MSG_DAYS_RULE, MSG_TITLE_RULE } from "../../src/web/pages/KidRewards";
import { fakeFetch, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const R1 = "00000000-0000-4000-8000-000000000001";
const R2 = "00000000-0000-4000-8000-000000000002";
const AT = "2026-11-01T01:00:00.000Z";

const reward = (id: string, emoji: string, title: string, streakDays: number) => ({
  id,
  profileId: "p1",
  emoji,
  title,
  streakDays,
  createdAt: AT,
  updatedAt: AT,
});

const DATA = {
  rewards: [reward(R1, "🍦", "Ăn kem", 3), reward(R2, "🎮", "Chơi game", 5)],
  grants: [
    {
      id: "00000000-0000-4000-8000-000000000011",
      rewardId: R1,
      emoji: "🍦",
      title: "Ăn kem",
      streakDays: 3,
      runStart: "2026-11-09",
      earnedOn: "2026-11-11",
      earnedAt: "2026-11-11T03:00:00.000Z",
      usedAt: null,
    },
    {
      id: "00000000-0000-4000-8000-000000000012",
      rewardId: R2,
      emoji: "🧸",
      title: "Gấu bông (tên cũ)",
      streakDays: 2,
      runStart: "2026-11-02",
      earnedOn: "2026-11-03",
      earnedAt: "2026-11-03T03:00:00.000Z",
      usedAt: "2026-11-04T12:30:00.000Z",
    },
  ],
};

function routes(extra: Record<string, Parameters<typeof fakeFetch>[0][string]> = {}) {
  return {
    "GET /api/web/profiles": json(200, { profiles: [{ id: "p1", nickname: "Bé lớp 2", grade: 2 }] }),
    "GET /api/web/kids/p1/rewards": json(200, DATA),
    ...extra,
  };
}

/** POST /api/web/rewards answers the body as the saved RewardDto. */
function created(call: RecordedCall) {
  const body = call.body as { id: string; emoji: string; title: string; streakDays: number };
  return json(200, { ...reward(body.id, body.emoji, body.title, body.streakDays) });
}

const form = () => within(screen.getByRole("form", { name: "Thêm phần thưởng" }));

describe("rewards tab", () => {
  it("shows the active rewards and the history (used and not used)", async () => {
    fakeFetch(routes());
    renderAt("/kids/p1?tab=rewards");
    expect((await screen.findByRole("tab", { name: "Phần thưởng" })).getAttribute("aria-selected")).toBe("true");

    const list = within((await screen.findByRole("heading", { name: "Phần thưởng" })).closest("section") as HTMLElement);
    expect(list.getByText("· chuỗi 3 ngày")).toBeTruthy();
    // The rule since 2026-11-13: the current run counts too (CONTRACT.md §15).
    expect(list.getByText(/Chuỗi đang có cũng được tính, miễn là em học ít nhất 1 ngày kể từ ngày tạo phần thưởng\./)).toBeTruthy();
    expect(list.getByText(/🍦 Ăn kem/)).toBeTruthy();
    expect(list.getByRole("button", { name: "Sửa Ăn kem" })).toBeTruthy();
    expect(list.getByRole("button", { name: "Xoá Chơi game" })).toBeTruthy();

    const history = within(screen.getByRole("heading", { name: "Lịch sử" }).closest("section") as HTMLElement);
    const rows = history.getAllByRole("listitem");
    expect(rows).toHaveLength(2);
    expect(within(rows[0]!).getByText("Chưa dùng")).toBeTruthy();
    expect(within(rows[0]!).getByText("Nhận 11/11 · chuỗi 3 ngày")).toBeTruthy();
    expect(within(rows[1]!).getByText(/Gấu bông \(tên cũ\)/)).toBeTruthy();
    expect(within(rows[1]!).getByText("Đã dùng")).toBeTruthy();
    // 12:30 UTC = 19:30 in Vietnam.
    expect(within(rows[1]!).getByText(`Dùng ${formatDayTime("2026-11-04T12:30:00.000Z")}`)).toBeTruthy();
    expect(formatDayTime("2026-11-04T12:30:00.000Z", new Date("2026-11-12T00:00:00Z"))).toBe("04/11 19:30");
  });

  it("empty: no rewards and no history", async () => {
    fakeFetch(routes({ "GET /api/web/kids/p1/rewards": json(200, { rewards: [], grants: [] }) }));
    renderAt("/kids/p1?tab=rewards");
    expect(await screen.findByText("Chưa có phần thưởng nào được nhận.")).toBeTruthy();
    expect(screen.getByText("Chưa có phần thưởng nào.")).toBeTruthy();
  });

  it("the tab button puts ?tab=rewards in the address and loads the rewards", async () => {
    const fake = fakeFetch(routes({ "GET /api/web/kids/p1/sessions": json(200, { sessions: [], nextBefore: null }) }));
    renderAt("/kids/p1");
    fireEvent.click(await screen.findByRole("tab", { name: "Phần thưởng" }));
    expect(await screen.findByText("Nhận 11/11 · chuỗi 3 ngày")).toBeTruthy();
    expect(fake.calls.some((c) => c.path === "/api/web/kids/p1/rewards")).toBe(true);
  });

  it("create: POST with X-HB and a UUID id, trimmed texts; the same id again after a network error", async () => {
    const fake = fakeFetch(
      routes({
        "POST /api/web/rewards": [
          () => {
            throw new TypeError("offline");
          },
          created,
        ],
      }),
    );
    renderAt("/kids/p1?tab=rewards");
    await screen.findByText("Nhận 11/11 · chuỗi 3 ngày");
    fireEvent.click(form().getByRole("button", { name: "🍕" }));
    fireEvent.change(form().getByLabelText("Tên phần thưởng"), { target: { value: "  Ăn pizza  " } });
    fireEvent.change(form().getByLabelText("Số ngày liên tiếp"), { target: { value: "4" } });
    fireEvent.click(form().getByRole("button", { name: "Thêm phần thưởng" }));
    expect(await screen.findByText(/Chưa kết nối được máy chủ/)).toBeTruthy();

    fireEvent.click(form().getByRole("button", { name: "Thêm phần thưởng" }));
    expect(await screen.findByText("Đã thêm phần thưởng.")).toBeTruthy();

    const posts = fake.writes();
    expect(posts).toHaveLength(2);
    for (const post of posts) {
      expect(post.method).toBe("POST");
      expect(post.headers.get("X-HB")).toBe("1");
      expect(post.body).toMatchObject({ profileId: "p1", emoji: "🍕", title: "Ăn pizza", streakDays: 4 });
    }
    const [first, second] = posts.map((p) => (p.body as { id: string }).id);
    expect(first).toMatch(UUID_RE);
    expect(second).toBe(first);
    // After a success the next reward gets a new id, and the list loads again.
    await waitFor(() => expect(fake.calls.filter((c) => c.path === "/api/web/kids/p1/rewards").length).toBeGreaterThan(1));
    expect((form().getByLabelText("Tên phần thưởng") as HTMLInputElement).value).toBe("");
  });

  it("bad input: a message on the page and no request", async () => {
    const fake = fakeFetch(routes());
    renderAt("/kids/p1?tab=rewards");
    await screen.findByText("Nhận 11/11 · chuỗi 3 ngày");
    fireEvent.change(form().getByLabelText("Tên phần thưởng"), { target: { value: "   " } });
    fireEvent.click(form().getByRole("button", { name: "Thêm phần thưởng" }));
    expect(await screen.findByText(MSG_TITLE_RULE)).toBeTruthy();

    fireEvent.change(form().getByLabelText("Tên phần thưởng"), { target: { value: "Ăn kem" } });
    for (const days of ["0", "101", "2.5", ""]) {
      fireEvent.change(form().getByLabelText("Số ngày liên tiếp"), { target: { value: days } });
      fireEvent.click(form().getByRole("button", { name: "Thêm phần thưởng" }));
      expect(await screen.findByText(MSG_DAYS_RULE)).toBeTruthy();
    }
    expect(fake.writes()).toHaveLength(0);
  });

  it("edit: the form shows the reward, then PATCH with the new values", async () => {
    const fake = fakeFetch(
      routes({
        "PATCH /api/web/rewards/00000000-0000-4000-8000-000000000001": (call) => json(200, { ...reward(R1, "🍦", "Ăn kem to", 4), ...(call.body as object) }),
      }),
    );
    renderAt("/kids/p1?tab=rewards");
    fireEvent.click(await screen.findByRole("button", { name: "Sửa Ăn kem" }));
    const edit = within(screen.getByRole("form", { name: "Sửa phần thưởng" }));
    expect((edit.getByLabelText("Tên phần thưởng") as HTMLInputElement).value).toBe("Ăn kem");
    expect((edit.getByLabelText("Số ngày liên tiếp") as HTMLInputElement).value).toBe("3");
    fireEvent.change(edit.getByLabelText("Tên phần thưởng"), { target: { value: "Ăn kem to" } });
    fireEvent.change(edit.getByLabelText("Số ngày liên tiếp"), { target: { value: "4" } });
    fireEvent.click(edit.getByRole("button", { name: "Lưu" }));
    expect(await screen.findByText("Đã lưu phần thưởng.")).toBeTruthy();
    expect(fake.writes()).toMatchObject([{ method: "PATCH", body: { emoji: "🍦", title: "Ăn kem to", streakDays: 4 } }]);
    expect(fake.writes()[0]?.headers.get("X-HB")).toBe("1");
    // Back to the add form.
    expect(screen.getByRole("form", { name: "Thêm phần thưởng" })).toBeTruthy();
  });

  it("delete: asks first; Hủy sends nothing; Xoá sends DELETE with X-HB", async () => {
    const fake = fakeFetch(
      routes({ "DELETE /api/web/rewards/00000000-0000-4000-8000-000000000002": () => new Response(null, { status: 204 }) }),
    );
    renderAt("/kids/p1?tab=rewards");
    fireEvent.click(await screen.findByRole("button", { name: "Xoá Chơi game" }));
    const dialog = within(screen.getByRole("alertdialog", { name: "Xoá phần thưởng này?" }));
    expect(dialog.getByText("Phần thưởng em đã nhận mà chưa dùng vẫn giữ nguyên.")).toBeTruthy();
    fireEvent.click(dialog.getByRole("button", { name: "Hủy" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(fake.writes()).toHaveLength(0);

    fireEvent.click(screen.getByRole("button", { name: "Xoá Chơi game" }));
    fireEvent.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "Xoá" }));
    expect(await screen.findByText("Đã xoá phần thưởng.")).toBeTruthy();
    expect(fake.writes()).toMatchObject([{ method: "DELETE", path: `/api/web/rewards/${R2}` }]);
    expect(fake.writes()[0]?.headers.get("X-HB")).toBe("1");
  });
});
