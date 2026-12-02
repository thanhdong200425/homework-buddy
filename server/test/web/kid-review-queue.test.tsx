// @vitest-environment jsdom
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { KidReviewQueue } from "../../src/shared/web-api";
import { SKIP_NEXT_LABEL, SKIP_PENDING_LABEL } from "../../src/web/pages/ReviewItemActions";
import { fakeFetch, json, renderAt, type RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

it("opens Ôn hôm nay, shows waiting cards, and refreshes after each action", async () => {
  const items: KidReviewQueue["items"] = Array.from({ length: 6 }, (_, index) => {
    const id = `i${index + 1}`;
    return {
      id,
      lessonId: "l1",
      lessonTitle: "Bài tập về nhà",
      question: `Đề bài ${index + 1}`,
      subject: "TOAN",
      nextPosition: index < 5 ? index + 1 : null,
      queue: { itemId: id, retired: false, skipRevision: 0, skippedRevision: 0 },
    };
  });
  const first = items[0]!;
  const skipped = { ...first.queue!, skipRevision: 1 };
  const retired = { ...skipped, retired: true };
  const refill = items.slice(1).map((item, index) => ({ ...item, nextPosition: index + 1 }));
  const changed = (queue: typeof skipped) => (call: RecordedCall) => json(200, {
    applied: true,
    change: { seq: 3, decisionId: (call.body as { decisionId: string }).decisionId, change: { kind: "REVIEW_ITEM_MANAGED", queue } },
    message: null,
  });
  const fake = fakeFetch({
    "GET /api/web/profiles": json(200, { profiles: [{ id: "p1", nickname: "An", grade: 4 }] }),
    "GET /api/web/kids/p1/sessions": json(200, { sessions: [], nextBefore: null }),
    "GET /api/web/kids/p1/review-queue": [
      () => json(200, { items }),
      () => json(200, { items: [{ ...first, queue: skipped, nextPosition: null }, ...refill] }),
      () => json(200, { items: refill }),
    ],
    "POST /api/web/lessons/l1/review-items/i1": [changed(skipped), changed(retired)],
  });
  renderAt("/kids/p1");
  fireEvent.click(screen.getByRole("tab", { name: "Ôn hôm nay" }));

  const row = (number: number) => within(screen.getByRole("heading", { name: `Đề bài ${number}` }).closest("li")!);
  await screen.findByRole("heading", { name: "Đề bài 6" });
  expect(row(1).getByText("Câu 1 trên tablet")).toBeTruthy();
  expect(row(6).getByText("Chờ đến lượt")).toBeTruthy();
  fireEvent.click(row(1).getByRole("button", { name: SKIP_NEXT_LABEL }));

  expect(await row(6).findByText("Câu 5 trên tablet")).toBeTruthy();
  expect(row(1).getByRole("button", { name: SKIP_PENDING_LABEL })).toHaveProperty("disabled", true);
  fireEvent.click(row(1).getByRole("button", { name: "Xóa khỏi danh sách ôn" }));
  expect(fake.writes()).toHaveLength(1);
  fireEvent.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "Xóa khỏi danh sách ôn" }));

  expect(await screen.findByText("Đã xóa câu khỏi danh sách ôn.")).toBeTruthy();
  await waitFor(() => expect(screen.queryByRole("heading", { name: "Đề bài 1" })).toBeNull());
  expect(fake.writes().map(({ body }) => body)).toEqual([
    expect.objectContaining({ action: "SKIP_NEXT" }),
    expect.objectContaining({ action: "RETIRE" }),
  ]);
});
