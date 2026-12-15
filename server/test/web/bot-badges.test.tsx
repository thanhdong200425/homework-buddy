// @vitest-environment jsdom
// Lesson list badges (Grok Bot, CONTRACT.md §21): "Chờ anh/chị", "Bot sửa", "Bot duyệt".
import { screen, within } from "@testing-library/react";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

function summary(id: string, title: string, extra: Record<string, unknown>) {
  return {
    id, profileId: "p1", nickname: "Bé lớp 2", subject: "TOAN", title, status: "READY", extracted: true,
    submittedAt: "2026-12-15T01:00:00.000Z", pageCount: 1, itemCount: 3, ...extra,
  };
}

const rowOf = (title: string) => within(screen.getByText(title).closest("li")!);

it("shows Chờ anh/chị, Bot sửa and Bot duyệt; no badge for the owner's decision or an older server", async () => {
  fakeFetch({
    "GET /api/web/lessons": json(200, {
      lessons: [
        summary("l1", "Bài cờ", {
          status: "PENDING_REVIEW", decidedBy: null, botEditCount: 0,
          openFlag: { id: "f1", category: "UNSURE", note: "?", createdAt: "2026-12-15T02:00:00.000Z" },
        }),
        summary("l2", "Bài bot sửa", { decidedBy: "Grok Bot", botEditCount: 2, openFlag: null }),
        summary("l3", "Bài bot duyệt", { decidedBy: "Grok Bot", botEditCount: 0, openFlag: null }),
        summary("l4", "Bài anh chị duyệt", { decidedBy: "web", botEditCount: 0, openFlag: null }),
        summary("l5", "Bài server cũ", {}),
        summary("l6", "Bài bot bỏ", { status: "REJECTED", decidedBy: "Grok Bot", botEditCount: 0, openFlag: null }),
      ],
    }),
  });
  renderAt("/lessons");
  await screen.findByText("Bài cờ");
  expect(rowOf("Bài cờ").getByText("Chờ anh/chị")).toBeTruthy();
  expect(rowOf("Bài cờ").queryByText(/^Bot/)).toBeNull();
  expect(rowOf("Bài bot sửa").getByText("Bot sửa")).toBeTruthy();
  expect(rowOf("Bài bot sửa").queryByText("Bot duyệt")).toBeNull();
  expect(rowOf("Bài bot duyệt").getByText("Bot duyệt")).toBeTruthy();
  expect(rowOf("Bài bot duyệt").queryByText("Bot sửa")).toBeNull();
  expect(rowOf("Bài anh chị duyệt").queryByTestId(/^badge-/)).toBeNull();
  expect(rowOf("Bài server cũ").queryByTestId(/^badge-/)).toBeNull();
  expect(rowOf("Bài bot bỏ").queryByTestId(/^badge-/)).toBeNull();
  expect(screen.getAllByTestId("badge-flag")).toHaveLength(1);
});
