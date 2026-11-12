// @vitest-environment jsdom
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { fakeFetch, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

function lessonDetail(status: "PENDING_REVIEW" | "READY" | "REJECTED" = "PENDING_REVIEW") {
  return {
    lesson: {
      id: "l1",
      profileId: "p1",
      nickname: "Bé lớp 2",
      subject: "TIENG_VIET",
      title: "Bài 5: Em có xinh tươi không?",
      status,
      extracted: true,
      submittedAt: "2026-11-12T02:00:00.000Z",
      pageCount: 1,
      itemCount: 2,
      sourceText: "Voi con thấy hươu có đôi sừng rất đẹp.",
      reviewedAt: status === "PENDING_REVIEW" ? null : "2026-11-12T03:00:00.000Z",
      decidedBy: status === "PENDING_REVIEW" ? null : "Tablet Tab S10 FE",
    },
    pages: [{ id: "pg1", url: "/api/web/photos/pg1" }],
    draft:
      status === "PENDING_REVIEW"
        ? {
            imageQuality: "CLEAR",
            items: [
              {
                id: "d-1",
                question: "Vì sao voi con muốn mình giống bạn hươu?",
                answer: "Vì hươu có sừng đẹp.",
                hint: "Đọc câu đầu.",
                criteria: "Nói được ý sừng đẹp.",
                sourceQuote: "Voi con thấy hươu có đôi sừng rất đẹp.",
                origin: "BOOK",
              },
              {
                id: "d-2",
                question: "Voi con gắn gì lên đầu?",
                answer: "Cành cây khô.",
                hint: "",
                criteria: "",
                sourceQuote: "hai cành cây khô",
                origin: "GENERATED",
              },
            ],
          }
        : null,
    items: [],
  };
}

function okAnswer(call: RecordedCall) {
  const body = call.body as { decisionId: string };
  return json(200, {
    applied: true,
    change: {
      seq: 5,
      decisionId: body.decisionId,
      change: { kind: "LESSON_DECIDED", lessonId: "l1", status: "READY", title: "x", subject: "TOAN", reviewedAt: 1_700_000_000_000, items: [] },
    },
    message: null,
  });
}

const WINNER = {
  seq: 4,
  decisionId: "0f8a2c1e-1b2c-4d3e-8f9a-0b1c2d3e4f5a",
  change: { kind: "LESSON_DECIDED", lessonId: "l1", status: "READY", title: "x", subject: "TIENG_VIET", reviewedAt: 1_700_000_000_000, items: [] },
};

function card(number: number) {
  return within(screen.getByRole("article", { name: `Câu ${number}` }));
}

describe("lesson approval page", () => {
  it("sends the edited items: AI items keep id and origin, added items are PARENT with no id", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "POST /api/web/lessons/l1/approve": okAnswer,
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });

    // Edit item 1, delete item 2, add a new item, change the title and subject.
    fireEvent.change(card(1).getByLabelText("Câu hỏi"), { target: { value: "  Vì sao voi con buồn?  " } });
    fireEvent.change(card(1).getByLabelText("Tiêu chí chấm"), { target: { value: "Nói được: muốn có sừng." } });
    fireEvent.click(card(2).getByRole("button", { name: "Xóa câu 2" }));
    fireEvent.click(screen.getByRole("button", { name: "+ Thêm câu" }));
    fireEvent.change(card(2).getByLabelText("Câu hỏi"), { target: { value: "Bạn nào có sừng?" } });
    fireEvent.change(card(2).getByLabelText("Đáp án"), { target: { value: "Hươu" } });
    // A third, empty item is dropped on approve.
    fireEvent.click(screen.getByRole("button", { name: "+ Thêm câu" }));
    fireEvent.change(screen.getByLabelText("Tên bài"), { target: { value: " Bài 5 " } });
    fireEvent.click(screen.getByLabelText("Toán"));

    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    expect(await screen.findByText(/Đã duyệt bài "Bài 5" \(2 câu hỏi\)/)).toBeTruthy();

    const [write] = fake.writes();
    expect(write?.path).toBe("/api/web/lessons/l1/approve");
    expect(write?.headers.get("X-HB")).toBe("1");
    const body = write?.body as { decisionId: string; title: string; subject: string; items: Record<string, unknown>[] };
    expect(body.decisionId).toMatch(UUID_RE);
    expect(body.title).toBe("Bài 5");
    expect(body.subject).toBe("TOAN");
    expect(body.items).toEqual([
      {
        id: "d-1",
        question: "Vì sao voi con buồn?",
        answer: "Vì hươu có sừng đẹp.",
        hint: "Đọc câu đầu.",
        criteria: "Nói được: muốn có sừng.",
        sourceQuote: "Voi con thấy hươu có đôi sừng rất đẹp.",
        origin: "BOOK",
      },
      { question: "Bạn nào có sừng?", answer: "Hươu", hint: "", criteria: "", sourceQuote: "", origin: "PARENT" },
    ]);
    expect("id" in (body.items[1] ?? {})).toBe(false);
  });

  it("shows the 409 message and reloads when the tablet decided first", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": [() => json(200, lessonDetail()), () => json(200, lessonDetail("READY"))],
      "POST /api/web/lessons/l1/approve": json(409, { code: "ALREADY_DECIDED", message: "decided", winner: WINNER }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));

    expect(await screen.findByText("Bài này đã được xử lý trên tablet")).toBeTruthy();
    expect(await screen.findByText("Đã duyệt")).toBeTruthy();
    expect(screen.getByText(/trên Tablet Tab S10 FE/)).toBeTruthy();
    expect(fake.calls.filter((call) => call.path === "/api/web/lessons/l1" && call.method === "GET")).toHaveLength(2);
    expect(screen.queryByRole("button", { name: "Duyệt" })).toBeNull();
  });

  it("keeps the same decisionId when the same approval is tried again after a network error", async () => {
    let attempt = 0;
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "GET /api/web/lessons": json(200, { lessons: [] }),
      "POST /api/web/lessons/l1/approve": (call) => {
        attempt += 1;
        if (attempt === 1) throw new TypeError("Failed to fetch");
        return okAnswer(call);
      },
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    expect(await screen.findByText("Chưa gửi được, kiểm tra mạng rồi thử lại.")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    await screen.findByText(/Đã duyệt bài/);

    const [first, second] = fake.writes();
    expect((first?.body as { decisionId: string }).decisionId).toBe((second?.body as { decisionId: string }).decisionId);
  });

  it("asks before rejecting, then sends reject", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "GET /api/web/lessons": json(200, { lessons: [] }),
      "POST /api/web/lessons/l1/reject": okAnswer,
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(screen.getByRole("button", { name: "Từ chối" }));
    const dialog = screen.getByRole("alertdialog", { name: "Từ chối bài này?" });
    expect(fake.writes()).toHaveLength(0);
    fireEvent.click(within(dialog).getByRole("button", { name: "Từ chối" }));
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
    expect(fake.writes()[0]?.path).toBe("/api/web/lessons/l1/reject");
    expect(await screen.findByText("Đã từ chối bài này.")).toBeTruthy();
  });

  it("does not send when no item has both a question and an answer", async () => {
    const detail = lessonDetail();
    detail.draft = null;
    detail.lesson.extracted = false;
    const fake = fakeFetch({ "GET /api/web/lessons/l1": json(200, detail) });
    renderAt("/lessons/l1");
    expect(await screen.findByText(/AI chưa đọc được các trang này/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    expect(await screen.findByText("Bài cần ít nhất 1 câu hỏi có đáp án.")).toBeTruthy();
    expect(fake.writes()).toHaveLength(0);
  });
});
