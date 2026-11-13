// @vitest-environment jsdom
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { fakeFetch, helpAnswer, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

type Kind = "CORRECT" | "INCORRECT" | "CANNOT_PARSE";

function question(type: "ARITHMETIC" | "READING") {
  const math =
    type === "ARITHMETIC"
      ? { left: "36", op: "+", right: "27", result: "53", blank: "RESULT" }
      : { left: "", op: "", right: "", result: "", blank: "NONE" };
  return {
    id: "q1",
    index: 0,
    label: "Bài 2",
    type,
    taskText: type === "ARITHMETIC" ? "Tính: 36 + 27" : "Vì sao rùa thắng?",
    passageText: "",
    readAnswer: type === "ARITHMETIC" ? "53" : "Vì rùa chăm chĩ",
    confirmedAnswer: type === "ARITHMETIC" ? "53" : "Vì rùa chăm chĩ",
    math,
    confirmedMath: null,
    readFixedByKid: false,
    status: "NEEDS_HELP",
    outcome: null,
    helpLevel: 1,
    hints: ["Cộng hàng đơn vị trước."],
    messageForKid: "",
    wrongAttempts: 2,
    attempts: [{ id: "a1", answer: "53", source: "PHOTO", correct: false, at: "2026-11-12T02:00:00.000Z" }],
    help: null,
  };
}

function helpDetail(options: { type?: "ARITHMETIC" | "READING"; mathKind?: Kind | null; pageLevel?: boolean } = {}) {
  const type = options.type ?? "ARITHMETIC";
  const mathKind = options.mathKind === undefined ? "INCORRECT" : options.mathKind;
  return {
    request: {
      id: "h1",
      profileId: "p1",
      nickname: "Bé lớp 2",
      reason: options.pageLevel ? "UNREADABLE" : "TOO_MANY_TRIES",
      status: "OPEN",
      createdAt: "2026-11-12T02:05:00.000Z",
      questionLabel: options.pageLevel ? null : "Bài 2",
      questionType: options.pageLevel ? null : type,
      sessionId: "s1",
      note: null,
      verdict: null,
      questionPatch: null,
      decidedBy: null,
      resolvedAt: null,
      review: null,
    },
    grade: 2,
    question: options.pageLevel ? null : question(type),
    photos: [{ id: "ph1", kind: "ANSWER", url: "/api/web/photos/ph1" }],
    mathCheck: mathKind === null || options.pageLevel ? null : { kind: mathKind, expected: mathKind === "INCORRECT" ? "63" : null, line: "36 + 27 = 53" },
    review: null,
  };
}

const answerFor = (call: RecordedCall) => json(200, helpAnswer("h1", (call.body as { decisionId: string }).decisionId));

describe("help request page", () => {
  it("asks before 'Đúng' when the calculation is wrong, and sends only after 'Vẫn chấm Đúng'", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail()),
      "POST /api/web/help/h1/correct": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h1");
    fireEvent.click(await screen.findByRole("button", { name: "Đúng" }));

    const dialog = screen.getByRole("alertdialog", { name: "Phép tính này sai" });
    expect(within(dialog).getByText("Phép tính này sai (đúng là 63). Vẫn chấm Đúng?")).toBeTruthy();
    expect(within(dialog).getByText("Em viết: 36 + 27 = 53")).toBeTruthy();
    expect(fake.writes()).toHaveLength(0);

    // "Hủy" closes it and sends nothing.
    fireEvent.click(within(dialog).getByRole("button", { name: "Hủy" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(fake.writes()).toHaveLength(0);

    fireEvent.click(screen.getByRole("button", { name: "Đúng" }));
    fireEvent.click(within(screen.getByRole("alertdialog")).getByRole("button", { name: "Vẫn chấm Đúng" }));
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
    const [write] = fake.writes();
    expect(write?.path).toBe("/api/web/help/h1/correct");
    expect(write?.headers.get("X-HB")).toBe("1");
    expect((write?.body as { decisionId: string }).decisionId).toMatch(UUID_RE);
    expect(await screen.findByText("Đã chấm Đúng: Bài 2.")).toBeTruthy();
  });

  it("sends 'Đúng' at once when the calculation is right", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail({ mathKind: "CORRECT" })),
      "POST /api/web/help/h1/correct": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h1");
    fireEvent.click(await screen.findByRole("button", { name: "Đúng" }));
    expect(screen.queryByRole("alertdialog")).toBeNull();
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
  });

  it("sends 'Sai' with the trimmed note", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail()),
      "POST /api/web/help/h1/wrong": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h1");
    fireEvent.change(await screen.findByLabelText("Ghi chú cho em (khi bấm Sai)"), { target: { value: "  Em cộng lại nhé.  " } });
    fireEvent.click(screen.getByRole("button", { name: "Sai" }));
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
    expect(fake.writes()[0]?.body).toMatchObject({ note: "Em cộng lại nhé." });
  });

  it("regrade with applied: false shows the message and the request stays open", async () => {
    const message = "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.";
    const fake = fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail({ type: "READING", mathKind: null })),
      "POST /api/web/help/h1/regrade": json(200, { applied: false, change: null, message }),
    });
    renderAt("/help/h1");
    fireEvent.click(await screen.findByRole("button", { name: "Sửa chữ rồi chấm lại" }));
    const field = screen.getByLabelText("Chữ em viết thật") as HTMLTextAreaElement;
    expect(field.value).toBe("Vì rùa chăm chĩ");
    fireEvent.change(field, { target: { value: " Vì rùa chăm chỉ " } });
    fireEvent.click(screen.getByRole("button", { name: "Chấm lại" }));

    expect(await screen.findByText(message)).toBeTruthy();
    const [write] = fake.writes();
    expect(write?.path).toBe("/api/web/help/h1/regrade");
    expect(write?.body).toMatchObject({ answer: "Vì rùa chăm chỉ" });
    // Still on the request: the 3 buttons are there.
    expect(screen.getByRole("button", { name: "Đúng" })).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Anh/chị chấm" })).toBeTruthy();
  });

  it("regrade of a math question puts the typed number in the blank", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail()),
      "POST /api/web/help/h1/regrade": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h1");
    fireEvent.click(await screen.findByRole("button", { name: "Sửa chữ rồi chấm lại" }));
    const field = screen.getByLabelText("Số em viết") as HTMLInputElement;
    expect(field.value).toBe("53");
    fireEvent.change(field, { target: { value: "63" } });
    fireEvent.click(screen.getByRole("button", { name: "Chấm lại" }));
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
    expect(fake.writes()[0]?.body).toMatchObject({ answer: "63" });
    expect(await screen.findByText("Đã chấm lại: Bài 2.")).toBeTruthy();
  });

  it("shows the 409 message when the tablet decided first", async () => {
    fakeFetch({
      "GET /api/web/help/h1": [
        () => json(200, helpDetail({ mathKind: "CORRECT" })),
        () => {
          const resolved = helpDetail({ mathKind: "CORRECT" });
          return json(200, {
            ...resolved,
            request: { ...resolved.request, status: "RESOLVED", verdict: "CORRECT", note: "", decidedBy: "Tablet Tab S10 FE", resolvedAt: "2026-11-12T02:10:00.000Z" },
          });
        },
      ],
      "POST /api/web/help/h1/correct": json(409, {
        code: "ALREADY_DECIDED",
        message: "decided",
        winner: helpAnswer("h1", "0f8a2c1e-1b2c-4d3e-8f9a-0b1c2d3e4f5a").change,
      }),
    });
    renderAt("/help/h1");
    fireEvent.click(await screen.findByRole("button", { name: "Đúng" }));
    expect(await screen.findByText("Câu này đã được xử lý trên tablet")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "Anh/chị đã xử lý" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Đúng" })).toBeNull();
  });

  it("closes a page-level request with a note", async () => {
    const fake = fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail({ pageLevel: true })),
      "POST /api/web/help/h1/resolve-page": answerFor,
      "GET /api/web/help": json(200, { requests: [] }),
    });
    renderAt("/help/h1");
    expect(await screen.findByText("Yêu cầu cho cả trang, không có câu cụ thể.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Đúng" })).toBeNull();
    fireEvent.change(screen.getByLabelText("Ghi chú cho em (không bắt buộc)"), { target: { value: "Em chụp lại gần hơn nhé." } });
    fireEvent.click(screen.getByRole("button", { name: "Đã xem" }));
    await waitFor(() => expect(fake.writes()).toHaveLength(1));
    expect(fake.writes()[0]?.path).toBe("/api/web/help/h1/resolve-page");
    expect(fake.writes()[0]?.body).toMatchObject({ note: "Em chụp lại gần hơn nhé." });
  });

  it("shows 'Ảnh đã hết hạn' when a photo answers 404", async () => {
    fakeFetch({
      "GET /api/web/help/h1": json(200, helpDetail()),
      "GET /api/web/photos/ph1": new Response(null, { status: 404 }),
    });
    renderAt("/help/h1");
    const img = await screen.findByAltText("Ảnh bài làm");
    fireEvent.error(img);
    expect(await screen.findByText("Ảnh đã hết hạn")).toBeTruthy();
  });
});
