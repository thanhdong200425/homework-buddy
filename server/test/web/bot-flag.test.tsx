// @vitest-environment jsdom
// "Cần anh/chị xem" (Grok Bot, CONTRACT.md §21): the flag dialog on a lesson and on a variant,
// the open flag box, the "Bot đã sửa N câu" box, and the 422 TOO_MANY_EDITS message.
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { OpenFlag, WebReviewVariant } from "../../src/shared/web-api";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const FLAG: OpenFlag = {
  id: "f1",
  category: "ABSURD",
  note: "<b>Câu 2</b> không có trong ảnh",
  createdAt: "2026-12-15T02:00:00.000Z",
};

function draftItem(id: string, question: string, answer: string) {
  return { id, question, answer, hint: "", criteria: "", sourceQuote: "", origin: "BOOK" };
}

function pendingLesson(openFlag: OpenFlag | null = null) {
  return {
    lesson: {
      id: "l1", profileId: "p1", nickname: "Bé lớp 2", subject: "TOAN", title: "Phép cộng", status: "PENDING_REVIEW",
      extracted: true, submittedAt: "2026-12-15T01:00:00.000Z", pageCount: 0, itemCount: 2, sourceText: "",
      reviewedAt: null, decidedBy: null, openFlag,
    },
    pages: [],
    draft: { imageQuality: "CLEAR", items: [draftItem("d-1", "2 + 3?", "5"), draftItem("d-2", "4 + 4?", "8")] },
    items: [],
  };
}

describe("flag a lesson", () => {
  it("the dialog sends the category and the trimmed note, then goes to the list", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, pendingLesson()),
      "POST /api/web/lessons/l1/flag": json(201, FLAG),
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/lessons/l1");
    fireEvent.click(await screen.findByTestId("flag-open"));
    const dialog = within(screen.getByRole("dialog", { name: "Nhờ anh/chị xem bài này" }));
    // Every category is in the radio list, with the shared words.
    for (const label of ["Xúc phạm", "Phi lý", "Sai đạo đức", "Phạm luật", "Bot không chắc", "Phải sửa nhiều"]) {
      expect(dialog.getByLabelText(label)).toBeTruthy();
    }
    const send = dialog.getByRole("button", { name: "Gửi" });
    expect(send).toHaveProperty("disabled", true);
    fireEvent.click(dialog.getByLabelText("Phi lý"));
    expect(send).toHaveProperty("disabled", true); // the note is required
    fireEvent.change(dialog.getByTestId("flag-note"), { target: { value: "  Câu 2 lạ  " } });
    expect(dialog.getByTestId("flag-note").getAttribute("maxlength")).toBe("500");
    fireEvent.click(send);

    expect(await screen.findByText("Đã gửi bài này cho anh/chị xem.")).toBeTruthy();
    expect(fake.writes().map(({ path, body }) => [path, body])).toEqual([
      ["/api/web/lessons/l1/flag", { category: "ABSURD", note: "Câu 2 lạ" }],
    ]);
  });

  it("Huỷ closes the dialog without sending", async () => {
    const fake = fakeFetch({ "GET /api/web/lessons/l1": json(200, pendingLesson()) });
    renderAt("/lessons/l1");
    fireEvent.click(await screen.findByTestId("flag-open"));
    fireEvent.click(screen.getByRole("button", { name: "Huỷ" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(fake.writes()).toHaveLength(0);
  });

  it("409 ALREADY_FLAGGED closes the dialog, shows a message and loads the lesson again", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": [() => json(200, pendingLesson()), () => json(200, pendingLesson(FLAG))],
      "POST /api/web/lessons/l1/flag": json(409, { code: "ALREADY_FLAGGED", message: "x" }),
    });
    renderAt("/lessons/l1");
    fireEvent.click(await screen.findByTestId("flag-open"));
    fireEvent.click(screen.getByTestId("flag-category-UNSURE"));
    fireEvent.change(screen.getByTestId("flag-note"), { target: { value: "?" } });
    fireEvent.click(screen.getByTestId("flag-submit"));
    expect(await screen.findByText("Mục này đã được gửi cho anh/chị xem rồi.")).toBeTruthy();
    await screen.findByTestId("open-flag");
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(fake.calls.filter((call) => call.path === "/api/web/lessons/l1")).toHaveLength(2);
  });

  it("an open flag shows a yellow box with the note as plain text, and hides the flag button", async () => {
    fakeFetch({ "GET /api/web/lessons/l1": json(200, pendingLesson(FLAG)) });
    renderAt("/lessons/l1");
    const box = await screen.findByTestId("open-flag");
    expect(within(box).getByText("Bot cần anh/chị xem: Phi lý")).toBeTruthy();
    expect(screen.getByTestId("open-flag-note").textContent).toBe("<b>Câu 2</b> không có trong ảnh");
    expect(box.querySelector("b")).toBeNull();
    expect(screen.queryByTestId("flag-open")).toBeNull();
    // The owner can still decide.
    expect(screen.getByRole("button", { name: "Duyệt" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Từ chối" })).toBeTruthy();
  });

  it("approve 422 TOO_MANY_EDITS shows the message to flag instead", async () => {
    fakeFetch({
      "GET /api/web/lessons/l1": json(200, pendingLesson()),
      "POST /api/web/lessons/l1/approve": json(422, { code: "TOO_MANY_EDITS", message: "Flag this lesson instead" }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    expect(await screen.findByText("Sửa quá nhiều câu, hãy bấm Cần anh/chị xem")).toBeTruthy();
    expect(screen.getByTestId("flag-open")).toBeTruthy();
  });
});

describe("bot changes on a READY lesson", () => {
  function readyLesson(botChanges: unknown[] | undefined) {
    return {
      lesson: {
        id: "l1", profileId: "p1", nickname: "Bé lớp 2", subject: "TOAN", title: "Phép cộng", status: "READY", extracted: true,
        submittedAt: "2026-12-15T01:00:00.000Z", pageCount: 0, itemCount: 1, sourceText: "", reviewedAt: "2026-12-15T02:00:00.000Z",
        decidedBy: "Grok Bot", botEditCount: botChanges?.length ?? 0,
      },
      pages: [],
      draft: null,
      items: [{
        id: "d-1", lessonId: "l1", profileId: "p1", position: 0, question: "2 + 3?", answer: "5", hint: "", criteria: "",
        sourceQuote: "", origin: "BOOK", box: 1, dueDate: null, lastResultCorrect: null, createdOrder: 0, similarOf: null,
      }],
      ...(botChanges === undefined ? {} : { botChanges }),
    };
  }

  it("lists each change before → after; added and removed items show —", async () => {
    const changed = { ...draftItem("d-1", "2 + 3?", "6"), id: "d-1" };
    fakeFetch({
      "GET /api/web/lessons/l1": json(200, readyLesson([
        { before: changed, after: { ...changed, answer: "5" } },
        { before: null, after: { question: "Câu mới?", answer: "Có", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" } },
        { before: draftItem("d-9", "Câu bỏ?", "Không"), after: null },
      ])),
    });
    renderAt("/lessons/l1");
    const box = within(await screen.findByTestId("bot-changes"));
    expect(box.getByRole("heading", { name: "Bot đã sửa 3 câu" })).toBeTruthy();
    const rows = box.getAllByRole("listitem");
    expect(rows).toHaveLength(3);
    expect(within(rows[0]!).getByText("6")).toBeTruthy();
    expect(within(rows[0]!).getByText("5")).toBeTruthy();
    expect(within(rows[1]!).getByText("—")).toBeTruthy();
    expect(within(rows[1]!).getByText("Câu mới?")).toBeTruthy();
    expect(within(rows[2]!).getByText("Câu bỏ?")).toBeTruthy();
    expect(within(rows[2]!).getByText("—")).toBeTruthy();
    expect(screen.getByText(/bởi Grok Bot/)).toBeTruthy();
  });

  it("no box when botChanges is empty or missing", async () => {
    fakeFetch({ "GET /api/web/lessons/l1": json(200, readyLesson(undefined)) });
    renderAt("/lessons/l1");
    await screen.findByText("2 + 3?");
    expect(screen.queryByTestId("bot-changes")).toBeNull();
  });
});

describe("flag a variant", () => {
  function variant(openFlag: OpenFlag | null): WebReviewVariant {
    return {
      id: "v2", itemId: "i-1", position: 1, question: "Câu cùng dạng v2", answer: "9", hint: "", criteria: "", status: "PENDING",
      createdAt: "2026-12-15T03:00:00.000Z", decidedAt: null, openFlag,
    };
  }
  function detail(openFlag: OpenFlag | null) {
    return {
      lesson: {
        id: "l1", profileId: "p1", nickname: "Bé lớp 2", subject: "TOAN", title: "Phép cộng", status: "READY", extracted: true,
        submittedAt: "2026-12-15T01:00:00.000Z", pageCount: 0, itemCount: 1, sourceText: "", reviewedAt: "2026-12-15T02:00:00.000Z", decidedBy: "web",
      },
      pages: [],
      draft: null,
      items: [{
        id: "i-1", lessonId: "l1", profileId: "p1", position: 0, question: "4 + 5?", answer: "9", hint: "", criteria: "",
        sourceQuote: "", origin: "BOOK", box: 1, dueDate: null, lastResultCorrect: null, createdOrder: 0, similarOf: null,
      }],
      variants: [variant(openFlag)],
    };
  }
  const row = () => within(screen.getByText("Câu cùng dạng v2").closest("li")!);

  it("sends the flag for the variant and then shows it; Duyệt and Bỏ stay", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": [() => json(200, detail(null)), () => json(200, detail({ ...FLAG, category: "OFFENSIVE", note: "Từ không hay" }))],
      "POST /api/web/review-variants/v2/flag": json(201, FLAG),
    });
    renderAt("/lessons/l1");
    await screen.findByText("Câu cùng dạng v2");
    fireEvent.click(row().getByRole("button", { name: "Cần anh/chị xem" }));
    const dialog = within(screen.getByRole("dialog", { name: "Nhờ anh/chị xem câu này" }));
    fireEvent.click(dialog.getByLabelText("Xúc phạm"));
    fireEvent.change(dialog.getByTestId("flag-note"), { target: { value: "Từ không hay" } });
    fireEvent.click(dialog.getByRole("button", { name: "Gửi" }));

    await waitFor(() => expect(row().getByText("Bot cần anh/chị xem: Xúc phạm")).toBeTruthy());
    expect(row().getByText("Từ không hay")).toBeTruthy();
    expect(row().queryByRole("button", { name: "Cần anh/chị xem" })).toBeNull();
    expect(row().getByRole("button", { name: "Duyệt" })).toBeTruthy();
    expect(row().getByRole("button", { name: "Bỏ" })).toBeTruthy();
    expect(fake.writes().map(({ path, body }) => [path, body])).toEqual([
      ["/api/web/review-variants/v2/flag", { category: "OFFENSIVE", note: "Từ không hay" }],
    ]);
  });
});
