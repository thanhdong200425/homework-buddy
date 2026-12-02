// @vitest-environment jsdom
// The web parts of CONTRACT.md §18: bonus cards and the pending line in "Ôn hôm nay", and the
// variant list with "Duyệt" / "Bỏ" on an approved lesson.
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { KidReviewQueue, WebReviewVariant } from "../../src/shared/web-api";
import { BONUS_GROUP_TITLE } from "../../src/web/pages/KidReviewQueue";
import { SKIP_NEXT_LABEL } from "../../src/web/pages/ReviewItemActions";
import { fakeFetch, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("Ôn hôm nay", () => {
  const card = (id: string, nextPosition: number | null, bonus = false): KidReviewQueue["items"][number] => ({
    id,
    lessonId: "l1",
    lessonTitle: "Phép cộng",
    question: `Đề ${id}`,
    subject: "TOAN",
    nextPosition,
    queue: { itemId: id, retired: bonus, skipRevision: 0, skippedRevision: 0, retiredByParent: false },
    ...(bonus ? { bonus: true } : {}),
  });

  function openTab(queue: KidReviewQueue) {
    fakeFetch({
      "GET /api/web/profiles": json(200, { profiles: [{ id: "p1", nickname: "An", grade: 4 }] }),
      "GET /api/web/kids/p1/sessions": json(200, { sessions: [], nextBefore: null }),
      "GET /api/web/kids/p1/review-queue": json(200, queue),
    });
    renderAt("/kids/p1");
    fireEvent.click(screen.getByRole("tab", { name: "Ôn hôm nay" }));
  }

  it("lists bonus cards in their own group, without skip or retire buttons", async () => {
    openTab({ items: [card("d1", 1), card("b1", 2, true)], pendingVariants: [] });
    const bonus = await screen.findByRole("heading", { name: "Đề b1" });
    expect(screen.getByRole("heading", { name: BONUS_GROUP_TITLE })).toBeTruthy();
    const bonusRow = within(bonus.closest("li")!);
    expect(bonusRow.getByText("Câu 2 trên tablet")).toBeTruthy();
    expect(bonusRow.queryByRole("button", { name: SKIP_NEXT_LABEL })).toBeNull();
    const dueRow = within(screen.getByRole("heading", { name: "Đề d1" }).closest("li")!);
    expect(dueRow.getByRole("button", { name: SKIP_NEXT_LABEL })).toBeTruthy();
    expect(screen.queryByText(/câu ôn mới chờ duyệt/)).toBeNull();
  });

  it("shows how many variants wait for the parent, with a link to each lesson", async () => {
    openTab({
      items: [],
      pendingVariants: [
        { lessonId: "l1", lessonTitle: "Phép cộng", subject: "TOAN", count: 2 },
        { lessonId: "l2", lessonTitle: "", subject: "TIENG_VIET", count: 1 },
      ],
    });
    const line = within((await screen.findByText("3 câu ôn mới chờ duyệt")).closest(".review-queue-pending") as HTMLElement);
    expect(line.getByRole("link", { name: "Phép cộng" }).getAttribute("href")).toBe("/lessons/l1");
    expect(line.getByRole("link", { name: "Bài đã duyệt" }).getAttribute("href")).toBe("/lessons/l2");
    expect(screen.getByText("Hôm nay chưa có câu cần ôn.")).toBeTruthy();
    expect(screen.queryByRole("heading", { name: BONUS_GROUP_TITLE })).toBeNull();
  });

  it("an older server (no bonus, no pendingVariants) still works", async () => {
    openTab({ items: [card("d1", 1)] });
    expect(await screen.findByRole("heading", { name: "Đề d1" })).toBeTruthy();
    expect(screen.queryByRole("heading", { name: BONUS_GROUP_TITLE })).toBeNull();
  });
});

describe("variants on an approved lesson", () => {
  function variant(id: string, position: number, status: WebReviewVariant["status"]): WebReviewVariant {
    return {
      id, itemId: "i-1", position, question: `Câu cùng dạng ${id}`, answer: `Đáp án ${id}`, hint: id === "v1" ? "" : `Gợi ý ${id}`,
      criteria: "", status, createdAt: "2026-11-12T03:00:00.000Z", decidedAt: status === "PENDING" ? null : "2026-11-12T04:00:00.000Z",
    };
  }

  function detail(variants: WebReviewVariant[]) {
    return {
      lesson: {
        id: "l1", profileId: "p1", nickname: "Bé lớp 2", subject: "TOAN", title: "Phép cộng", status: "READY", extracted: true,
        submittedAt: "2026-11-12T02:00:00.000Z", pageCount: 0, itemCount: 1, sourceText: "", reviewedAt: "2026-11-12T03:00:00.000Z", decidedBy: "web",
      },
      pages: [],
      draft: null,
      items: [{
        id: "i-1", lessonId: "l1", profileId: "p1", position: 0, question: "24 + 17 bằng bao nhiêu?", answer: "41", hint: "", criteria: "",
        sourceQuote: "", origin: "GENERATED", box: 1, dueDate: null, lastResultCorrect: null, createdOrder: 0, similarOf: null,
      }],
      variants,
    };
  }

  const changed = (call: RecordedCall) => json(200, {
    applied: true,
    change: { seq: 9, decisionId: (call.body as { decisionId: string }).decisionId, change: { kind: "REVIEW_VARIANTS_CHANGED", itemId: "i-1", variants: [] } },
    message: null,
  });

  const rowOf = (id: string) => within(screen.getByText(`Câu cùng dạng ${id}`).closest("li")!);

  it("lists every variant with its status; Duyệt sends APPROVE and loads the lesson again", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": [
        () => json(200, detail([variant("v2", 2, "PENDING"), variant("v1", 1, "READY"), variant("v3", 3, "REJECTED")])),
        () => json(200, detail([variant("v1", 1, "READY"), variant("v2", 2, "READY"), variant("v3", 3, "REJECTED")])),
      ],
      "POST /api/web/review-variants/v2": changed,
    });
    renderAt("/lessons/l1");
    expect(await screen.findByRole("heading", { name: "Câu cùng dạng (3)" })).toBeTruthy();
    expect(screen.getAllByText(/^Câu cùng dạng v\d$/).map((el) => el.textContent)).toEqual(["Câu cùng dạng v1", "Câu cùng dạng v2", "Câu cùng dạng v3"]);
    expect(rowOf("v1").getByText("Dùng được")).toBeTruthy();
    expect(rowOf("v1").queryByText("Gợi ý")).toBeNull();
    expect(rowOf("v2").getByText("Chờ duyệt")).toBeTruthy();
    expect(rowOf("v2").getByText("Gợi ý v2")).toBeTruthy();
    expect(rowOf("v3").getByText("Đã bỏ")).toBeTruthy();
    // Only the PENDING one has buttons.
    expect(rowOf("v1").queryByRole("button")).toBeNull();
    expect(rowOf("v3").queryByRole("button")).toBeNull();

    fireEvent.click(rowOf("v2").getByRole("button", { name: "Duyệt" }));
    await waitFor(() => expect(rowOf("v2").getByText("Dùng được")).toBeTruthy());
    expect(fake.writes().map(({ path, body }) => [path, body])).toEqual([
      ["/api/web/review-variants/v2", { decisionId: expect.stringMatching(UUID_RE), action: "APPROVE" }],
    ]);
  });

  it("Bỏ sends REJECT; an answer with applied = false also loads the lesson again", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": [
        () => json(200, detail([variant("v2", 2, "PENDING")])),
        () => json(200, detail([variant("v2", 2, "REJECTED")])),
      ],
      "POST /api/web/review-variants/v2": json(200, { applied: false, change: null, message: null }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("heading", { name: "Câu cùng dạng (1)" });
    fireEvent.click(rowOf("v2").getByRole("button", { name: "Bỏ" }));
    await waitFor(() => expect(rowOf("v2").getByText("Đã bỏ")).toBeTruthy());
    expect(fake.writes()[0]?.body).toEqual({ decisionId: expect.stringMatching(UUID_RE), action: "REJECT" });
  });

  it("an error keeps the buttons and shows a message", async () => {
    fakeFetch({
      "GET /api/web/lessons/l1": json(200, detail([variant("v2", 2, "PENDING")])),
      "POST /api/web/review-variants/v2": json(404, { code: "NOT_FOUND", message: "Not found" }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("heading", { name: "Câu cùng dạng (1)" });
    fireEvent.click(rowOf("v2").getByRole("button", { name: "Duyệt" }));
    expect(await rowOf("v2").findByRole("alert")).toBeTruthy();
    expect(rowOf("v2").getByRole("button", { name: "Duyệt" })).toHaveProperty("disabled", false);
  });

  it("no variants (or an older server): no list", async () => {
    const { variants: _unused, ...old } = detail([]);
    fakeFetch({ "GET /api/web/lessons/l1": json(200, old) });
    renderAt("/lessons/l1");
    await screen.findByText("24 + 17 bằng bao nhiêu?");
    expect(screen.queryByRole("heading", { name: /Câu cùng dạng/ })).toBeNull();
  });
});
