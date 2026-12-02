// @vitest-environment jsdom
// The lesson page parts of CONTRACT.md §17: "Tạo câu" in the editor, and "Bỏ qua" / "Xóa khỏi danh
// sách ôn" on an approved lesson.
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { SKIP_NEXT_LABEL, SKIP_PENDING_LABEL } from "../../src/web/pages/ReviewItemActions";
import { fakeFetch, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

function draftItem(id: string, question: string, answer: string) {
  return { id, question, answer, hint: "", criteria: "", sourceQuote: `${question} ${answer}`, origin: "BOOK" };
}

function pendingDetail(items: ReturnType<typeof draftItem>[], pages = [{ id: "pg1", url: "/api/web/photos/pg1" }]) {
  return {
    lesson: {
      id: "l1",
      profileId: "p1",
      nickname: "Bé lớp 2",
      subject: "TOAN",
      title: "Phép cộng",
      status: "PENDING_REVIEW",
      extracted: true,
      submittedAt: "2026-11-12T02:00:00.000Z",
      pageCount: pages.length,
      itemCount: items.length,
      sourceText: "",
      reviewedAt: null,
      decidedBy: null,
    },
    pages,
    draft: { imageQuality: "CLEAR", items },
    items: [],
  };
}

type Queue = { itemId: string; retired: boolean; skipRevision: number; skippedRevision: number };

function readyDetail(queue: Queue) {
  const detail = pendingDetail([]);
  return {
    ...detail,
    lesson: { ...detail.lesson, status: "READY", reviewedAt: "2026-11-12T03:00:00.000Z", decidedBy: "web" },
    draft: null,
    items: [{
      id: "i-1",
      lessonId: "l1",
      profileId: "p1",
      position: 0,
      question: "24 + 17 bằng bao nhiêu?",
      answer: "41",
      hint: "",
      criteria: "",
      sourceQuote: "",
      origin: "GENERATED",
      box: 1,
      dueDate: null,
      lastResultCorrect: null,
      createdOrder: 0,
      similarOf: null,
      queue,
    }],
  };
}

const GENERATED = [
  { question: "24 + 17 bằng bao nhiêu?", answer: "41", hint: "Cộng hàng đơn vị trước.", criteria: "Nêu 41." },
  { question: "36 + 28 bằng bao nhiêu?", answer: "64", hint: "Cộng 6 với 8.", criteria: "Nêu 64." },
];

function generateButton() {
  return screen.getByRole("button", { name: /Tạo câu từ|Đang tạo câu hỏi…/ }) as HTMLButtonElement;
}

type GenerateBody = { taskId: string; subject: string; prompt: string; existingQuestions: string[]; limit: number };

describe("Tạo câu (CONTRACT.md §17)", () => {
  it("without questions: needs a prompt, then appends the items as GENERATED without a quote", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, pendingDetail([])),
      "POST /api/web/lessons/l1/generate-review": json(200, { items: GENERATED }),
      "POST /api/web/lessons/l1/approve": (call: RecordedCall) => json(200, {
        applied: true,
        change: {
          seq: 5,
          decisionId: (call.body as { decisionId: string }).decisionId,
          change: { kind: "LESSON_DECIDED", lessonId: "l1", status: "READY", title: "x", subject: "TOAN", reviewedAt: 1, items: [] },
        },
        message: null,
      }),
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/lessons/l1");
    await screen.findByText("Chưa có câu hỏi nào.");

    // No complete question: the photos are not sent, so a prompt is required.
    expect(generateButton().textContent).toBe("Tạo câu từ hướng dẫn");
    expect(generateButton().disabled).toBe(true);
    fireEvent.change(screen.getByLabelText("Hướng dẫn cho AI"), { target: { value: "  Tạo câu cộng có nhớ  " } });
    expect(generateButton().disabled).toBe(false);

    fireEvent.click(generateButton());
    expect(await screen.findByText("Đã thêm 2 câu vào cuối bản nháp.")).toBeTruthy();
    expect(screen.getAllByRole("article")).toHaveLength(2);
    const body = fake.writes()[0]?.body as GenerateBody;
    expect(body).toEqual({ taskId: expect.stringMatching(UUID_RE), subject: "TOAN", prompt: "Tạo câu cộng có nhớ", existingQuestions: [], limit: 8 });

    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    await screen.findByText(/Đã duyệt bài/);
    const approve = fake.writes().find((call) => call.path.endsWith("/approve"))?.body as { items: Record<string, unknown>[] };
    expect(approve.items).toEqual(GENERATED.map((item) => ({ ...item, sourceQuote: "", origin: "GENERATED" })));
  });

  it("with questions and photos: the prompt is optional; a retry after a network error keeps the taskId", async () => {
    let release: (response: Response) => void = () => undefined;
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, pendingDetail([draftItem("d-1", "5 + 6 bằng bao nhiêu?", "11")])),
      "POST /api/web/lessons/l1/generate-review": [
        () => {
          throw new TypeError("Failed to fetch");
        },
        () => new Promise<Response>((resolve) => {
          release = resolve;
        }),
        () => json(200, { items: [] }),
      ],
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    expect(screen.getByLabelText("Hướng dẫn cho AI (tùy chọn)")).toBeTruthy();
    expect(generateButton().textContent).toBe("Tạo câu từ ảnh");
    expect(generateButton().disabled).toBe(false);

    fireEvent.click(generateButton());
    expect(await screen.findByText("Chưa gửi được, kiểm tra mạng rồi thử lại.")).toBeTruthy();

    // Same inputs again: the same taskId, so the server can answer the saved result.
    fireEvent.click(generateButton());
    await screen.findByRole("button", { name: "Đang tạo câu hỏi…" });
    expect((screen.getByRole("button", { name: "Duyệt" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "+ Thêm câu" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByText("AI đang tạo câu hỏi. Anh/chị chờ xong rồi duyệt nhé.")).toBeTruthy();
    release(json(200, { items: [GENERATED[0]] }));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(2));

    // After a success, the next click is a new task. Zero items → a warning.
    fireEvent.click(generateButton());
    expect(await screen.findByText("AI chưa tạo thêm được câu nào. Anh/chị thử đổi hướng dẫn nhé.")).toBeTruthy();

    const [first, second, third] = fake.writes().map((call) => call.body as GenerateBody);
    expect(first?.existingQuestions).toEqual(["5 + 6 bằng bao nhiêu?"]);
    expect(first?.prompt).toBe("");
    expect(second?.taskId).toBe(first?.taskId);
    expect(third?.taskId).not.toBe(first?.taskId);
    expect(third?.existingQuestions).toEqual(["5 + 6 bằng bao nhiêu?", GENERATED[0]?.question]);
  });
});

describe("Bỏ qua / Xóa khỏi danh sách ôn (CONTRACT.md §17)", () => {
  const fresh: Queue = { itemId: "i-1", retired: false, skipRevision: 0, skippedRevision: 0 };
  const managed = (queue: Queue) => (call: RecordedCall) => json(200, {
    applied: true,
    change: { seq: 9, decisionId: (call.body as { decisionId: string }).decisionId, change: { kind: "REVIEW_ITEM_MANAGED", queue } },
    message: null,
  });

  it("skip: sends SKIP_NEXT, then the button says the skip is pending", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, readyDetail(fresh)),
      "POST /api/web/lessons/l1/review-items/i-1": managed({ ...fresh, skipRevision: 1 }),
    });
    renderAt("/lessons/l1");
    fireEvent.click(await screen.findByRole("button", { name: SKIP_NEXT_LABEL }));

    const pending = await screen.findByRole("button", { name: SKIP_PENDING_LABEL });
    expect((pending as HTMLButtonElement).disabled).toBe(true);
    expect(fake.writes()[0]?.body).toEqual({ decisionId: expect.stringMatching(UUID_RE), action: "SKIP_NEXT" });
  });

  it("retire: asks first, then shows 'Đã ngừng ôn'", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, readyDetail(fresh)),
      "POST /api/web/lessons/l1/review-items/i-1": managed({ ...fresh, retired: true }),
    });
    renderAt("/lessons/l1");
    fireEvent.click(await screen.findByRole("button", { name: "Xóa khỏi danh sách ôn" }));
    expect(fake.writes()).toHaveLength(0);

    const dialog = within(screen.getByRole("alertdialog"));
    fireEvent.click(dialog.getByRole("button", { name: "Xóa khỏi danh sách ôn" }));
    expect(await screen.findByText("Đã ngừng ôn")).toBeTruthy();
    expect(fake.writes()[0]?.body).toMatchObject({ action: "RETIRE" });
  });

  it("applied = false (the page was old): loads the lesson again and shows the server state", async () => {
    const fake = fakeFetch({
      // The tablet retired the item after this page was loaded.
      "GET /api/web/lessons/l1": [() => json(200, readyDetail(fresh)), () => json(200, readyDetail({ ...fresh, retired: true }))],
      "POST /api/web/lessons/l1/review-items/i-1": json(200, { applied: false, change: null, message: null }),
    });
    renderAt("/lessons/l1");
    fireEvent.click(await screen.findByRole("button", { name: SKIP_NEXT_LABEL }));

    expect(await screen.findByText("Đã ngừng ôn")).toBeTruthy();
    expect(screen.queryByText("Chưa lưu được thay đổi. Anh/chị thử lại nhé.")).toBeNull();
    expect(fake.calls.filter((call) => call.method === "GET" && call.path === "/api/web/lessons/l1")).toHaveLength(2);
  });
});
