// @vitest-environment jsdom
// "Nhờ anh/chị giải thích" requests (reason REVIEW_EXPLAIN, CONTRACT.md §16) on the help pages.
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { fakeFetch, helpAnswer, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

interface Options {
  status?: "OPEN" | "RESOLVED";
  note?: string;
  itemKnown?: boolean;
}

function reviewDetail(options: Options = {}) {
  const status = options.status ?? "OPEN";
  const known = options.itemKnown ?? true;
  return {
    request: {
      id: "h9",
      profileId: "p1",
      nickname: "Bé lớp 2",
      reason: "REVIEW_EXPLAIN",
      status,
      createdAt: "2026-11-12T02:05:00.000Z",
      questionLabel: null,
      questionType: null,
      review: { lessonTitle: "Bảng nhân", question: known ? "6 × 7 bằng bao nhiêu?" : null },
      sessionId: null,
      note: status === "RESOLVED" ? (options.note ?? "") : null,
      verdict: null,
      questionPatch: null,
      decidedBy: status === "RESOLVED" ? "web" : null,
      resolvedAt: status === "RESOLVED" ? "2026-11-12T03:00:00.000Z" : null,
    },
    grade: 2,
    question: null,
    photos: [],
    mathCheck: null,
    review: {
      reviewSessionId: "rs1",
      lessonId: "l4",
      lessonTitle: "Bảng nhân",
      subject: "TOAN",
      item: known
        ? { id: "i-3", question: "6 × 7 bằng bao nhiêu?", answer: "42", hint: "Em cộng 6 bảy lần.", criteria: "", sourceQuote: "", origin: "SIMILAR" }
        : null,
      attempts: [
        { answer: "36", source: "VOICE", verdict: "INCORRECT", note: "Chưa đúng rồi.", at: "2026-11-12T02:01:00.000Z" },
        { answer: "", source: "DONT_KNOW", verdict: null, note: "", at: "2026-11-12T02:02:00.000Z" },
      ],
    },
  };
}

const answerFor = (call: RecordedCall) => {
  const answer = helpAnswer("h9", (call.body as { decisionId: string }).decisionId);
  return json(200, { ...answer, change: { ...answer.change, change: { ...answer.change.change, questionId: null } } });
};

describe("REVIEW_EXPLAIN on the help list", () => {
  it("shows the reason, the lesson title and the review question instead of a question label", async () => {
    fakeFetch({
      "GET /api/web/help": json(200, {
        requests: [
          {
            id: "h1",
            profileId: "p1",
            nickname: "Bé lớp 2",
            reason: "TOO_MANY_TRIES",
            status: "OPEN",
            createdAt: "2026-11-12T02:00:00.000Z",
            questionLabel: "Bài 2",
            questionType: "ARITHMETIC",
            review: null,
          },
          reviewDetail().request,
          { ...reviewDetail({ itemKnown: false }).request, id: "h10", nickname: "Bé lớp 4", review: { lessonTitle: null, question: null } },
        ],
      }),
    });
    renderAt("/help");
    const row = await screen.findByRole("link", { name: /Bé lớp 2 · 6 × 7 bằng bao nhiêu\?/ });
    expect(within(row).getByText(/Em nhờ giải thích câu ôn bài · Bảng nhân ·/)).toBeTruthy();
    expect(row.getAttribute("href")).toBe("/help/h9");
    expect(screen.getByRole("link", { name: /Bé lớp 2 · Bài 2 \(phép tính\)/ })).toBeTruthy();
    // Unknown item and lesson: a placeholder, no empty " · ".
    const unknown = screen.getByRole("link", { name: /Bé lớp 4 · \(không còn câu này trên máy chủ\)/ });
    expect(within(unknown).getByText(/^Em nhờ giải thích câu ôn bài · (Hôm|\d)/)).toBeTruthy();
  });
});

describe("REVIEW_EXPLAIN help page", () => {
  it("shows the review question and the answers, without photo or Đúng/Sai", async () => {
    fakeFetch({ "GET /api/web/help/h9": json(200, reviewDetail()) });
    renderAt("/help/h9");
    expect(await screen.findByRole("heading", { name: "Bé lớp 2 · Câu ôn bài" })).toBeTruthy();
    expect(screen.getByText("Bé lớp 2 · Lớp 2")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Bảng nhân" }).getAttribute("href")).toBe("/lessons/l4");
    expect(screen.getByText("Toán")).toBeTruthy();
    expect(screen.getByText("6 × 7 bằng bao nhiêu?")).toBeTruthy();
    expect(screen.getByText("42")).toBeTruthy();
    expect(screen.getByText("Em cộng 6 bảy lần.")).toBeTruthy();
    expect(screen.getByText("Câu tương tự")).toBeTruthy();
    // The answers: verdict chip, answer, source and time.
    expect(screen.getByText("Chưa đúng")).toBeTruthy();
    expect(screen.getByText("36")).toBeTruthy();
    expect(screen.getByText("Chưa đúng rồi.")).toBeTruthy();
    expect(screen.getByText(/^Em nói · /)).toBeTruthy();
    // "Mình chưa nhớ" has no verdict: the chip says what the child did, never "Chưa chấm".
    expect(screen.getByText("Em chưa biết")).toBeTruthy();
    expect(screen.queryByText("Chưa chấm")).toBeNull();
    expect(screen.getByText("(em chưa biết)")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Xem cả buổi ôn" }).getAttribute("href")).toBe("/review-sessions/rs1");
    // Not the parts of a check-homework request.
    expect(screen.queryByRole("heading", { name: "Ảnh" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Đúng" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Sai" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Sửa chữ rồi chấm lại" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Đã xem" })).toBeNull();
  });

  it("a card that showed a variant: the variant question, answer and hint, then the root (CONTRACT.md §18)", async () => {
    const detail = reviewDetail();
    const variant = { id: "v1", question: "8 × 7 bằng bao nhiêu?", answer: "56", hint: "Em cộng 8 bảy lần.", criteria: "" };
    fakeFetch({ "GET /api/web/help/h9": json(200, { ...detail, review: { ...detail.review, variant } }) });
    renderAt("/help/h9");
    const question = await screen.findByText("8 × 7 bằng bao nhiêu?");
    expect(question.closest("div")?.textContent).toContain("Câu hỏi");
    expect(screen.getByText("56")).toBeTruthy();
    expect(screen.getByText("Em cộng 8 bảy lần.")).toBeTruthy();
    expect(screen.getByText("6 × 7 bằng bao nhiêu?").closest("div")?.textContent).toContain("Câu gốc");
    expect(screen.getByText("Câu cùng dạng")).toBeTruthy();
    expect(screen.queryByText("42")).toBeNull();
    expect(screen.queryByText("Câu tương tự")).toBeNull();
  });

  it("'Gửi giải thích' is off for empty text and sends WRITTEN with the trimmed text", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h9": json(200, reviewDetail()),
      "POST /api/web/help/h9/explain": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h9");
    const field = (await screen.findByLabelText("Viết giải thích cho em")) as HTMLTextAreaElement;
    const send = screen.getByRole("button", { name: "Gửi giải thích" }) as HTMLButtonElement;
    expect(field.maxLength).toBe(1000);
    expect(screen.getByText("0/1000")).toBeTruthy();
    expect(send.disabled).toBe(true);
    fireEvent.change(field, { target: { value: "   " } });
    expect(send.disabled).toBe(true);

    fireEvent.change(field, { target: { value: "  6 × 7 là 6 được lấy 7 lần.  " } });
    expect(screen.getByText("30/1000")).toBeTruthy();
    expect(send.disabled).toBe(false);
    fireEvent.click(send);

    expect(await screen.findByText("Đã gửi giải thích cho Bé lớp 2.")).toBeTruthy();
    const [write] = fake.writes();
    expect(write?.path).toBe("/api/web/help/h9/explain");
    expect(write?.headers.get("X-HB")).toBe("1");
    const body = write?.body as { decisionId: string; mode: string; note: string };
    expect(body.decisionId).toMatch(UUID_RE);
    expect(body).toMatchObject({ mode: "WRITTEN", note: "6 × 7 là 6 được lấy 7 lần." });
  });

  it("'Đã giải thích trực tiếp' asks first, then sends IN_PERSON with an empty note", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h9": json(200, reviewDetail()),
      "POST /api/web/help/h9/explain": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h9");
    fireEvent.change(await screen.findByLabelText("Viết giải thích cho em"), { target: { value: "Chưa xong" } });
    fireEvent.click(screen.getByRole("button", { name: "Đã giải thích trực tiếp" }));
    let dialog = screen.getByRole("alertdialog", { name: "Đã giải thích trực tiếp?" });
    expect(within(dialog).getByText("Em sẽ không thấy gì trên tablet.")).toBeTruthy();
    expect(within(dialog).getByText("Chữ anh/chị đã viết sẽ không được gửi.")).toBeTruthy();
    fireEvent.click(within(dialog).getByRole("button", { name: "Hủy" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(fake.writes()).toHaveLength(0);

    fireEvent.click(screen.getByRole("button", { name: "Đã giải thích trực tiếp" }));
    dialog = screen.getByRole("alertdialog");
    fireEvent.click(within(dialog).getByRole("button", { name: "Đã giải thích" }));
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
    expect(fake.writes()[0]?.body).toMatchObject({ mode: "IN_PERSON", note: "" });
    expect(await screen.findByText("Đã ghi: anh/chị đã giải thích trực tiếp cho Bé lớp 2.")).toBeTruthy();
  });

  it("409: shows the notice and reloads into the resolved view", async () => {
    fakeFetch({
      "GET /api/web/help/h9": [() => json(200, reviewDetail()), () => json(200, reviewDetail({ status: "RESOLVED", note: "Đã giảng." }))],
      "POST /api/web/help/h9/explain": json(409, {
        code: "ALREADY_DECIDED",
        message: "decided",
        winner: helpAnswer("h9", "0f8a2c1e-1b2c-4d3e-8f9a-0b1c2d3e4f5a").change,
      }),
    });
    renderAt("/help/h9");
    fireEvent.change(await screen.findByLabelText("Viết giải thích cho em"), { target: { value: "Giải thích" } });
    fireEvent.click(screen.getByRole("button", { name: "Gửi giải thích" }));
    expect(await screen.findByText("Yêu cầu này đã được xử lý rồi.")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "Anh/chị đã xử lý" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Gửi giải thích" })).toBeNull();
  });

  it("a network error shows the error and the request stays open", async () => {
    fakeFetch({
      "GET /api/web/help/h9": json(200, reviewDetail()),
      "POST /api/web/help/h9/explain": () => {
        throw new TypeError("Failed to fetch");
      },
    });
    renderAt("/help/h9");
    fireEvent.change(await screen.findByLabelText("Viết giải thích cho em"), { target: { value: "Giải thích" } });
    fireEvent.click(screen.getByRole("button", { name: "Gửi giải thích" }));
    expect(await screen.findByText("Chưa gửi được, kiểm tra mạng rồi thử lại.")).toBeTruthy();
    expect((screen.getByLabelText("Viết giải thích cho em") as HTMLTextAreaElement).value).toBe("Giải thích");
  });

  it("resolved WRITTEN: shows the explanation, who and when", async () => {
    fakeFetch({ "GET /api/web/help/h9": json(200, reviewDetail({ status: "RESOLVED", note: "6 × 7 = 42 vì 6 lấy 7 lần." })) });
    renderAt("/help/h9");
    expect(await screen.findByRole("heading", { name: "Anh/chị đã xử lý" })).toBeTruthy();
    expect(screen.getByText("Đã gửi giải thích")).toBeTruthy();
    expect(screen.getByText("6 × 7 = 42 vì 6 lấy 7 lần.")).toBeTruthy();
    expect(screen.getByText(/· trên web/)).toBeTruthy();
    expect(screen.queryByLabelText("Viết giải thích cho em")).toBeNull();
  });

  it("resolved IN_PERSON (empty note): shows 'Đã giải thích trực tiếp'; an unknown item shows a placeholder", async () => {
    fakeFetch({ "GET /api/web/help/h9": json(200, reviewDetail({ status: "RESOLVED", note: "", itemKnown: false })) });
    renderAt("/help/h9");
    expect(await screen.findByText("Đã giải thích trực tiếp")).toBeTruthy();
    expect(screen.queryByText("Giải thích cho em")).toBeNull();
    expect(screen.getByText("(không còn câu này trên máy chủ)")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Đã giải thích trực tiếp" })).toBeNull();
  });
});
