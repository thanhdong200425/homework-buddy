// @vitest-environment jsdom
// "Tạo câu tương tự" on the lesson approval page (CONTRACT.md §16).
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { ApiError } from "../../src/web/api";
import { avoidList, insertSimilar, similarErrorText } from "../../src/web/pages/LessonDetailPage";
import type { EditItem } from "../../src/web/pages/LessonDetailPage";
import { fakeFetch, json, renderAt, UUID_RE } from "./helpers";
import type { RecordedCall } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

function draftItem(id: string, question: string, answer: string, sourceQuote: string, origin: "BOOK" | "GENERATED" = "BOOK") {
  return { id, question, answer, hint: `Gợi ý ${id}`, criteria: `Tiêu chí ${id}`, sourceQuote, origin };
}

function lessonDetail(items = [draftItem("d-1", "5 × 6 bằng bao nhiêu?", "30", "5 × 6 = 30"), draftItem("d-2", "7 × 8 bằng bao nhiêu?", "56", "7 × 8 = 56", "GENERATED")]) {
  return {
    lesson: {
      id: "l1",
      profileId: "p1",
      nickname: "Bé lớp 2",
      subject: "TOAN",
      title: "Bảng nhân",
      status: "PENDING_REVIEW",
      extracted: true,
      submittedAt: "2026-11-12T02:00:00.000Z",
      pageCount: 1,
      itemCount: items.length,
      sourceText: "5 × 6 = 30. 7 × 8 = 56.",
      reviewedAt: null,
      decidedBy: null,
    },
    pages: [{ id: "pg1", url: "/api/web/photos/pg1" }],
    draft: { imageQuality: "CLEAR", items },
    items: [],
  };
}

function readyDetail() {
  const item = (id: string, position: number, question: string, origin: string, similarOf: string | null) => ({
    id,
    lessonId: "l1",
    profileId: "p1",
    position,
    question,
    answer: "x",
    hint: "",
    criteria: "",
    sourceQuote: "",
    origin,
    box: 1,
    dueDate: null,
    lastResultCorrect: null,
    createdOrder: position,
    similarOf,
  });
  const detail = lessonDetail();
  return {
    ...detail,
    lesson: { ...detail.lesson, status: "READY", reviewedAt: "2026-11-12T03:00:00.000Z", decidedBy: "web" },
    draft: null,
    // Not in position order on purpose: the page sorts by position.
    items: [
      item("i-3", 2, "6 × 7 bằng bao nhiêu?", "SIMILAR", "i-2"),
      item("i-1", 0, "5 × 6 bằng bao nhiêu?", "BOOK", null),
      item("i-2", 1, "7 × 8 bằng bao nhiêu?", "BOOK", null),
      item("i-4", 3, "9 × 2 bằng bao nhiêu?", "SIMILAR", "gone"),
    ],
  };
}

const similar = (question: string, answer: string) => () =>
  json(200, { item: { question: ` ${question} `, answer, hint: "Gợi ý mới", criteria: "Tiêu chí mới" } });

function approveAnswer(call: RecordedCall) {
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

function card(number: number) {
  return within(screen.getByRole("article", { name: `Câu ${number}` }));
}

function questionOf(number: number): string {
  return (card(number).getByLabelText("Câu hỏi") as HTMLTextAreaElement).value;
}

function similarButton(number: number) {
  return card(number).getByRole("button", { name: /Tạo câu tương tự|Đang tạo câu tương tự…/ }) as HTMLButtonElement;
}

type SimilarBody = { taskId: string; item: Record<string, string>; avoid: string[] };
type ApproveBody = { items: Record<string, unknown>[] };

describe("Tạo câu tương tự", () => {
  it("adds the new item below the source and its earlier similar items, then approve sends similarOf", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "POST /api/web/lessons/l1/similar": [similar("6 × 7 bằng bao nhiêu?", "42"), similar("4 × 9 bằng bao nhiêu?", "36")],
      "POST /api/web/lessons/l1/approve": approveAnswer,
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.change(card(1).getByLabelText("Câu hỏi"), { target: { value: "  5 × 6 bằng bao nhiêu?  " } });

    fireEvent.click(similarButton(1));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    expect(questionOf(2)).toBe("6 × 7 bằng bao nhiêu?");
    expect((card(2).getByLabelText("Đáp án") as HTMLTextAreaElement).value).toBe("42");
    expect((card(2).getByLabelText("Gợi ý (không nói ra đáp án)") as HTMLInputElement).value).toBe("Gợi ý mới");
    expect(card(2).getByText("Câu tương tự")).toBeTruthy();
    expect(card(2).getByText("Tương tự câu 1")).toBeTruthy();
    expect(card(2).getByText("📕 Khi ôn, em sẽ được nhắc gấp sách lại.")).toBeTruthy();
    expect(card(2).getByText("Anh/chị kiểm tra lại đáp án trước khi duyệt nhé.")).toBeTruthy();
    // sourceQuote is copied from the source item. The label says it is the original question in the book.
    expect(card(2).getByText("Câu gốc trong sách: «5 × 6 = 30»")).toBeTruthy();
    expect(card(1).getByText("Trích trong bài: «5 × 6 = 30»")).toBeTruthy();
    expect(questionOf(3)).toBe("7 × 8 bằng bao nhiêu?");

    // Again from item 1: the new item goes after the first similar item, not before it.
    fireEvent.click(similarButton(1));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(4));
    expect([1, 2, 3, 4].map(questionOf)).toEqual([
      "  5 × 6 bằng bao nhiêu?  ",
      "6 × 7 bằng bao nhiêu?",
      "4 × 9 bằng bao nhiêu?",
      "7 × 8 bằng bao nhiêu?",
    ]);

    const [first, second] = fake.writes().map((call) => call.body as SimilarBody);
    expect(fake.writes()[0]?.path).toBe("/api/web/lessons/l1/similar");
    expect(fake.writes()[0]?.headers.get("X-HB")).toBe("1");
    expect(first?.taskId).toMatch(UUID_RE);
    expect(second?.taskId).toMatch(UUID_RE);
    expect(second?.taskId).not.toBe(first?.taskId);
    expect(first?.item).toEqual({
      question: "5 × 6 bằng bao nhiêu?",
      answer: "30",
      hint: "Gợi ý d-1",
      criteria: "Tiêu chí d-1",
      sourceQuote: "5 × 6 = 30",
      origin: "BOOK",
    });
    expect(first?.avoid).toEqual(["7 × 8 bằng bao nhiêu?"]);
    // The second call also avoids the similar item made before.
    expect(second?.avoid).toEqual(["6 × 7 bằng bao nhiêu?", "7 × 8 bằng bao nhiêu?"]);

    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    await screen.findByText(/Đã duyệt bài "Bảng nhân" \(4 câu hỏi\)/);
    const approve = fake.writes().find((call) => call.path.endsWith("/approve"))?.body as ApproveBody;
    expect(approve.items[0]).toMatchObject({ id: "d-1", origin: "BOOK" });
    expect("similarOf" in (approve.items[0] ?? {})).toBe(false);
    expect(approve.items[1]).toEqual({
      question: "6 × 7 bằng bao nhiêu?",
      answer: "42",
      hint: "Gợi ý mới",
      criteria: "Tiêu chí mới",
      sourceQuote: "5 × 6 = 30",
      origin: "SIMILAR",
      similarOf: "d-1",
    });
    expect(approve.items[2]).toMatchObject({ origin: "SIMILAR", similarOf: "d-1" });
    expect("id" in (approve.items[2] ?? {})).toBe(false);
    expect(approve.items[3]).toMatchObject({ id: "d-2", origin: "GENERATED" });
  });

  it("gives a PARENT root a browser id, and a similar item of a similar item points to the same root", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail([draftItem("d-1", "5 × 6 bằng bao nhiêu?", "30", "")])),
      "POST /api/web/lessons/l1/similar": [similar("3 × 4 bằng bao nhiêu?", "12"), similar("2 × 6 bằng bao nhiêu?", "12")],
      "POST /api/web/lessons/l1/approve": approveAnswer,
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(screen.getByRole("button", { name: "+ Thêm câu" }));
    fireEvent.change(card(2).getByLabelText("Câu hỏi"), { target: { value: "2 × 6 bằng bao nhiêu?" } });
    fireEvent.change(card(2).getByLabelText("Đáp án"), { target: { value: "12" } });

    fireEvent.click(similarButton(2));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    expect(card(3).getByText("Tương tự câu 2")).toBeTruthy();
    // From the SIMILAR item 3: it goes after item 3 and points to item 2 too.
    fireEvent.click(similarButton(3));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(4));
    expect(card(4).getByText("Tương tự câu 2")).toBeTruthy();

    const [first, second] = fake.writes().map((call) => call.body as SimilarBody);
    expect(first?.item.origin).toBe("PARENT");
    expect(second?.item.origin).toBe("SIMILAR");

    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    await screen.findByText(/Đã duyệt bài/);
    const approve = fake.writes().find((call) => call.path.endsWith("/approve"))?.body as ApproveBody;
    const parentId = approve.items[1]?.id;
    expect(parentId).toMatch(UUID_RE);
    expect(approve.items[1]).toMatchObject({ origin: "PARENT", question: "2 × 6 bằng bao nhiêu?" });
    expect(approve.items[2]).toMatchObject({ origin: "SIMILAR", similarOf: parentId });
    expect(approve.items[3]).toMatchObject({ origin: "SIMILAR", similarOf: parentId });
    expect("id" in (approve.items[2] ?? {})).toBe(false);
  });

  it("keeps the similar items when the root is deleted; approve still sends similarOf", async () => {
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "POST /api/web/lessons/l1/similar": similar("6 × 7 bằng bao nhiêu?", "42"),
      "POST /api/web/lessons/l1/approve": approveAnswer,
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(similarButton(1));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(3));
    fireEvent.click(card(1).getByRole("button", { name: "Xóa câu 1" }));

    expect(questionOf(1)).toBe("6 × 7 bằng bao nhiêu?");
    expect(card(1).getByText("Câu tương tự")).toBeTruthy();
    expect(card(1).queryByText(/Tương tự câu/)).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Duyệt" }));
    await screen.findByText(/Đã duyệt bài/);
    const approve = fake.writes().find((call) => call.path.endsWith("/approve"))?.body as ApproveBody;
    // The server finds no item with this id and stores no link (CONTRACT.md §16).
    expect(approve.items[0]).toMatchObject({ origin: "SIMILAR", similarOf: "d-1" });
  });

  it("turns buttons off while the AI works", async () => {
    let release: (response: Response) => void = () => undefined;
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "POST /api/web/lessons/l1/similar": () =>
        new Promise<Response>((resolve) => {
          release = resolve;
        }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    // An item without a question or an answer cannot be a source.
    fireEvent.click(screen.getByRole("button", { name: "+ Thêm câu" }));
    expect(similarButton(3).disabled).toBe(true);

    fireEvent.click(similarButton(1));
    const working = await card(1).findByRole("button", { name: "Đang tạo câu tương tự…" });
    expect((working as HTMLButtonElement).disabled).toBe(true);
    expect((card(1).getByRole("button", { name: "Xóa câu 1" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "Duyệt" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "Từ chối" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByText("AI đang tạo câu tương tự. Anh/chị chờ xong rồi duyệt nhé.")).toBeTruthy();
    // Another item can still ask the AI.
    expect(similarButton(2).disabled).toBe(false);
    // A second click on the same item sends nothing.
    fireEvent.click(working);
    expect(fake.writes()).toHaveLength(1);

    release(json(200, { item: { question: "6 × 7 bằng bao nhiêu?", answer: "42", hint: "", criteria: "" } }));
    await waitFor(() => expect(screen.getAllByRole("article")).toHaveLength(4));
    expect(similarButton(1).disabled).toBe(false);
    expect((screen.getByRole("button", { name: "Duyệt" }) as HTMLButtonElement).disabled).toBe(false);
    expect((screen.getByRole("button", { name: "Từ chối" }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("turns the button off when the lesson already has 30 items", async () => {
    const items = Array.from({ length: 30 }, (_, index) => draftItem(`d-${index}`, `Câu hỏi ${index}?`, "Đáp án", ""));
    fakeFetch({ "GET /api/web/lessons/l1": json(200, lessonDetail(items)) });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 30" });
    expect(similarButton(1).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "+ Thêm câu" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("shows an error banner on the item and adds nothing when the AI fails", async () => {
    fakeFetch({
      "GET /api/web/lessons/l1": json(200, lessonDetail()),
      "POST /api/web/lessons/l1/similar": [
        () => json(503, { code: "AI_BUSY", message: "busy" }),
        () => {
          throw new TypeError("Failed to fetch");
        },
        () => json(429, { code: "BUDGET_EXCEEDED", message: "budget" }),
        () => json(502, { code: "AI_BAD_RESPONSE", message: "bad" }),
      ],
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });

    const texts = [
      "AI đang bận, anh/chị thử lại sau ít phút nhé.",
      "Chưa gửi được, kiểm tra mạng rồi thử lại.",
      "Đã hết giới hạn gọi AI hôm nay hoặc tháng này.",
      "AI chưa tạo được câu hỏi. Anh/chị thử lại hoặc tự viết câu nhé.",
    ];
    for (const text of texts) {
      fireEvent.click(similarButton(1));
      expect(await card(1).findByText(text)).toBeTruthy();
    }
    expect(screen.getAllByRole("article")).toHaveLength(2);
    // The banner can be closed.
    fireEvent.click(card(1).getByRole("button", { name: "Đóng thông báo" }));
    expect(card(1).queryByText(texts[3] ?? "")).toBeNull();
  });

  it("409 ALREADY_DECIDED: shows the message and reloads the lesson", async () => {
    const ready = { ...lessonDetail(), lesson: { ...lessonDetail().lesson, status: "READY", reviewedAt: "2026-11-12T03:00:00.000Z", decidedBy: "Tablet Tab S10 FE" }, draft: null };
    const fake = fakeFetch({
      "GET /api/web/lessons/l1": [() => json(200, lessonDetail()), () => json(200, ready)],
      // No `winner` in this 409 (CONTRACT.md §16).
      "POST /api/web/lessons/l1/similar": json(409, { code: "ALREADY_DECIDED", message: "Lesson is not waiting for review" }),
    });
    renderAt("/lessons/l1");
    await screen.findByRole("article", { name: "Câu 1" });
    fireEvent.click(similarButton(1));
    expect(await screen.findByText("Bài này đã được xử lý trên tablet")).toBeTruthy();
    expect(await screen.findByText("Đã duyệt")).toBeTruthy();
    expect(fake.calls.filter((call) => call.method === "GET" && call.path === "/api/web/lessons/l1")).toHaveLength(2);
    expect(screen.queryByRole("button", { name: /Tạo câu tương tự/ })).toBeNull();
  });

  it("READY view: a SIMILAR item shows its chip and 'Tương tự câu N'", async () => {
    fakeFetch({ "GET /api/web/lessons/l1": json(200, readyDetail()) });
    renderAt("/lessons/l1");
    await screen.findByText("Câu hỏi ôn (4)");
    const items = screen.getAllByRole("listitem").filter((li) => li.classList.contains("item-card"));
    expect(items).toHaveLength(4);
    const [one, two, three, four] = items.map((li) => within(li));
    expect(one?.getByText("5 × 6 bằng bao nhiêu?")).toBeTruthy();
    expect(two?.queryByText(/Tương tự câu/)).toBeNull();
    expect(three?.getByText("6 × 7 bằng bao nhiêu?")).toBeTruthy();
    expect(three?.getByText("Câu tương tự")).toBeTruthy();
    expect(three?.getByText("Tương tự câu 2")).toBeTruthy();
    // The root is not in this lesson: no line, but still the chip.
    expect(four?.getByText("Câu tương tự")).toBeTruthy();
    expect(four?.queryByText(/Tương tự câu/)).toBeNull();
    expect(screen.queryByText("📕 Khi ôn, em sẽ được nhắc gấp sách lại.")).toBeNull();
  });
});

describe("similar item helpers", () => {
  const item = (key: number, question: string, origin: EditItem["origin"] = "BOOK", similarOf?: string): EditItem => ({
    key,
    id: origin === "SIMILAR" ? undefined : `id-${key}`,
    question,
    answer: "a",
    hint: "",
    criteria: "",
    sourceQuote: "",
    origin,
    similarOf,
  });

  it("insertSimilar: after the source and the SIMILAR items of the same root right after it", () => {
    const list = [item(0, "A"), item(1, "A1", "SIMILAR", "id-0"), item(2, "B1", "SIMILAR", "id-9"), item(3, "B")];
    const added = item(9, "A2", "SIMILAR", "id-0");
    expect(insertSimilar(list, 0, added).map((row) => row.question)).toEqual(["A", "A1", "A2", "B1", "B"]);
    expect(insertSimilar(list, 3, { ...added, similarOf: "id-3" }).map((row) => row.question)).toEqual(["A", "A1", "B1", "B", "A2"]);
    // The source was deleted while the AI worked: the item goes to the end.
    expect(insertSimilar(list, 42, added).map((row) => row.question)).toEqual(["A", "A1", "B1", "B", "A2"]);
  });

  it("avoidList: other questions, trimmed, not empty, at most 30 of at most 1000 characters", () => {
    const list = [item(0, "  A  "), item(1, "   "), item(2, "B"), item(3, "x".repeat(1200))];
    expect(avoidList(list, 2)).toEqual(["A", "x".repeat(1000)]);
    const many = Array.from({ length: 40 }, (_, index) => item(index, `Q${index}`));
    expect(avoidList(many, 0)).toHaveLength(30);
  });

  it("similarErrorText: a short text per error code", () => {
    const server = (code: "AI_RATE_LIMITED" | "AI_REFUSED" | "AI_TRUNCATED" | "BUDGET_EXCEEDED") => new ApiError("server", "x", { status: 500, code });
    expect(similarErrorText(server("AI_RATE_LIMITED"))).toBe("AI đang bận, anh/chị thử lại sau ít phút nhé.");
    expect(similarErrorText(server("AI_REFUSED"))).toBe("AI chưa tạo được câu hỏi. Anh/chị thử lại hoặc tự viết câu nhé.");
    expect(similarErrorText(server("AI_TRUNCATED"))).toBe("AI chưa tạo được câu hỏi. Anh/chị thử lại hoặc tự viết câu nhé.");
    expect(similarErrorText(server("BUDGET_EXCEEDED"))).toBe("Đã hết giới hạn gọi AI hôm nay hoặc tháng này.");
    expect(similarErrorText(new ApiError("network", "x"))).toBe("Chưa gửi được, kiểm tra mạng rồi thử lại.");
  });
});
