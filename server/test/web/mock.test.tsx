// @vitest-environment jsdom
// The mock API (dev only) must answer with data that passes the real zod schemas,
// and every page must render with it without crashing.
import { fireEvent, screen } from "@testing-library/react";
import { api } from "../../src/web/api";
import { createMockDb } from "../../src/web/mock/fixtures";
import { createMockHandler } from "../../src/web/mock/mockApi";
import { renderAt } from "./helpers";

function installMock() {
  const db = createMockDb();
  db.loggedIn = true;
  const original = globalThis.fetch;
  vi.stubGlobal("fetch", createMockHandler(db, { latencyMs: 0 })(original));
  return db;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("mock API", () => {
  it("answers every GET with data that matches the schemas", async () => {
    installMock();
    await api.me();
    await api.overview();
    await api.profiles();
    await api.devices();
    await api.aiUsage(30);
    await api.appEvents(100);
    for (const id of ["p1", "p2"]) {
      await api.stats(id);
      await api.kidRewards(id);
      const page = await api.sessions(id, null);
      if (page.nextBefore !== null) await api.sessions(id, page.nextBefore);
    }
    await api.checkSession("p1-cs-1");
    await api.reviewSession("p1-rs-1");
    for (const status of ["PENDING_REVIEW", "READY", "REJECTED"] as const) {
      const list = await api.lessons(status);
      for (const lesson of list.lessons) await api.lesson(lesson.id);
    }
    for (const status of ["OPEN", "RESOLVED"] as const) {
      const list = await api.helpList(status);
      for (const request of list.requests) await api.help(request.id);
    }
  });

  it("answers decisions with valid DecisionAnswers, 409 for lesson l3, applied:false once for h2", async () => {
    installMock();
    const decisionId = crypto.randomUUID();
    const first = await api.helpCorrect("h1", decisionId);
    expect(first.applied).toBe(true);
    // Same decisionId again: same answer (idempotent).
    expect((await api.helpCorrect("h1", decisionId)).change?.seq).toBe(first.change?.seq);
    await expect(api.helpCorrect("h1", crypto.randomUUID())).rejects.toMatchObject({ kind: "already_decided" });

    expect((await api.helpRegrade("h2", crypto.randomUUID(), "Vì rùa chăm chỉ")).applied).toBe(false);
    expect((await api.helpRegrade("h2", crypto.randomUUID(), "Vì rùa chăm chỉ")).applied).toBe(true);

    await expect(api.rejectLesson("l3", crypto.randomUUID())).rejects.toMatchObject({ kind: "already_decided" });
    const draft = await api.lesson("l1");
    const items = (draft.draft?.items ?? []).map(({ id, question, answer, hint, criteria, sourceQuote, origin }) => ({
      id,
      question,
      answer,
      hint,
      criteria,
      sourceQuote,
      origin,
    }));
    expect((await api.approveLesson("l1", { decisionId: crypto.randomUUID(), title: "Bài 5", subject: "TIENG_VIET", items })).applied).toBe(true);
    expect((await api.lesson("l1")).lesson.status).toBe("READY");
  });

  it("rewards: POST is idempotent by id, PATCH and DELETE work, an archived reward is not listed", async () => {
    installMock();
    const id = crypto.randomUUID();
    const body = { id, profileId: "p1", emoji: " 🧸 ", title: " Gấu bông ", streakDays: 2 };
    const first = await api.createReward(body);
    expect(first).toMatchObject({ emoji: "🧸", title: "Gấu bông" });
    expect(await api.createReward({ ...body, title: "Khác" })).toEqual(first);
    expect((await api.updateReward(id, { emoji: "🍕", title: "Pizza", streakDays: 4 })).title).toBe("Pizza");
    expect((await api.kidRewards("p1")).rewards.filter((r) => r.id === id)).toHaveLength(1);
    await api.deleteReward(id);
    await api.deleteReward(id);
    expect((await api.kidRewards("p1")).rewards.some((r) => r.id === id)).toBe(false);
    await expect(api.updateReward(id, { emoji: "🍕", title: "Pizza", streakDays: 4 })).rejects.toMatchObject({ kind: "not_found" });
    await expect(api.kidRewards("nope")).rejects.toMatchObject({ kind: "not_found" });
  });

  it("similar items: canned answers for l1, same taskId = same answer, AI_BUSY once for l3, 409 for a READY lesson", async () => {
    installMock();
    const body = (taskId: string) => ({
      taskId,
      item: { question: "Câu hỏi?", answer: "Đáp án", hint: "", criteria: "", sourceQuote: "", origin: "BOOK" as const },
      avoid: [],
    });
    const taskId = crypto.randomUUID();
    const first = await api.similarItem("l1", body(taskId));
    expect(first.item.question).toBe("Vì sao voi con muốn có đôi sừng như hươu?");
    expect(await api.similarItem("l1", body(taskId))).toEqual(first);
    expect((await api.similarItem("l1", body(crypto.randomUUID()))).item.question).toBe("Voi con lấy gì để làm sừng cho mình?");
    await expect(api.similarItem("l3", body(crypto.randomUUID()))).rejects.toMatchObject({ kind: "server", code: "AI_BUSY" });
    expect((await api.similarItem("l3", body(crypto.randomUUID()))).item.answer).toBe("Đáp án");
    await expect(api.similarItem("l4", body(crypto.randomUUID()))).rejects.toMatchObject({ kind: "already_decided", winner: null });
    await expect(api.similarItem("nope", body(crypto.randomUUID()))).rejects.toMatchObject({ kind: "not_found" });
  });

  it("approve stores similarOf as the final id of the root item", async () => {
    installMock();
    const parentId = crypto.randomUUID();
    const base = { hint: "", criteria: "", sourceQuote: "" };
    await api.approveLesson("l1", {
      decisionId: crypto.randomUUID(),
      title: "Bài 5",
      subject: "TIENG_VIET",
      items: [
        { ...base, id: "d-1", question: "A?", answer: "a", origin: "BOOK" },
        { ...base, question: "A2?", answer: "a", origin: "SIMILAR", similarOf: "d-1" },
        { ...base, id: parentId, question: "B?", answer: "b", origin: "PARENT" },
        { ...base, question: "B2?", answer: "b", origin: "SIMILAR", similarOf: parentId },
        { ...base, question: "C2?", answer: "c", origin: "SIMILAR", similarOf: "gone" },
      ],
    });
    const items = (await api.lesson("l1")).items;
    expect(items.map((item) => item.similarOf)).toEqual([null, "d-1", null, parentId, null]);
  });

  it("explain: works on an OPEN REVIEW_EXPLAIN request only", async () => {
    installMock();
    const decisionId = crypto.randomUUID();
    const answer = await api.explainHelp("h5", { decisionId, mode: "WRITTEN", note: " Em đếm thêm 6 nhé. " });
    expect(answer.change?.change).toMatchObject({ kind: "HELP_RESOLVED", helpId: "h5", questionId: null, note: "Em đếm thêm 6 nhé." });
    expect((await api.help("h5")).request.status).toBe("RESOLVED");
    await expect(api.explainHelp("h6", { decisionId: crypto.randomUUID(), mode: "IN_PERSON", note: "" })).rejects.toMatchObject({
      kind: "already_decided",
    });
    await expect(api.explainHelp("h1", { decisionId: crypto.randomUUID(), mode: "IN_PERSON", note: "" })).rejects.toMatchObject({
      kind: "not_found",
    });
    // The check-homework actions are not for REVIEW_EXPLAIN requests.
    await expect(api.helpCorrect("h6", crypto.randomUUID())).rejects.toMatchObject({ kind: "not_found" });
  });

  it("variants (CONTRACT.md §18): Duyệt once, then applied = false; the queue has a bonus card and the pending line", async () => {
    installMock();
    const queue = await api.kidReviewQueue("p1");
    expect(queue.items.filter((item) => item.bonus).map((item) => item.id)).toEqual(["l4-i3"]);
    expect(queue.pendingVariants).toEqual([{ lessonId: "l4", lessonTitle: expect.any(String), subject: "TOAN", count: 1 }]);

    const decisionId = crypto.randomUUID();
    const answer = await api.decideVariant("l4-i0-v2", { decisionId, action: "APPROVE" });
    expect(answer.change?.change).toMatchObject({ kind: "REVIEW_VARIANTS_CHANGED", itemId: "l4-i0" });
    if (answer.change?.change.kind !== "REVIEW_VARIANTS_CHANGED") throw new Error("expected REVIEW_VARIANTS_CHANGED");
    expect(answer.change.change.variants.map((v) => v.id)).toEqual(["l4-i0-v1", "l4-i0-v2"]);
    expect(await api.decideVariant("l4-i0-v2", { decisionId, action: "APPROVE" })).toEqual(answer);
    expect(await api.decideVariant("l4-i0-v2", { decisionId: crypto.randomUUID(), action: "REJECT" })).toEqual({ applied: false, change: null, message: null });
    await expect(api.decideVariant("nope", { decisionId: crypto.randomUUID(), action: "APPROVE" })).rejects.toMatchObject({ kind: "not_found" });
    expect((await api.kidReviewQueue("p1")).pendingVariants).toEqual([]);
  });

  it("rejects a write without X-HB, like the Worker", async () => {
    installMock();
    const response = await fetch("/api/web/help/h1/correct", { method: "POST", body: "{}" });
    expect(response.status).toBe(403);
  });
});

describe("every page renders with the mock data", () => {
  const pages: [string, RegExp | string][] = [
    ["/", "Bé lớp 2"],
    ["/kids/p1", "Lịch sử"],
    ["/kids/p1?tab=stats", "Tỉ lệ làm đúng mỗi tuần"],
    ["/kids/p1?tab=rewards", /Chơi game 30 phút/],
    ["/check-sessions/p1-cs-1", "Bài 1a (phép tính)"],
    ["/review-sessions/p1-rs-1", "Các lần trả lời"],
    ["/lessons", "Bài 5: Em có xinh tươi không?"],
    ["/lessons/l1", "Câu 1"],
    ["/lessons/l4", "Câu hỏi ôn (4)"],
    ["/lessons/l4#variants", "Câu cùng dạng (2)"],
    ["/lessons/l6", "Bot cần anh/chị xem: Phi lý"],
    ["/lessons/l7", "Bot đã sửa 1 câu"],
    ["/lessons?status=READY", "Bot sửa"],
    ["/help", /Bé lớp 2 · Bài 2/],
    ["/help/h1", "Anh/chị chấm"],
    ["/help/h3", "Anh/chị xem"],
    ["/help/h4", "Anh/chị đã xử lý"],
    ["/help/h5", "Anh/chị giải thích"],
    ["/help/h6", "Đã gửi giải thích"],
    ["/help?status=RESOLVED", /Bé lớp 2 · 7 × 8 bằng bao nhiêu\?/],
    ["/settings", "Hồ sơ các em"],
    ["/nope", "Không tìm thấy trang"],
  ];

  it.each(pages)("%s", async (path, text) => {
    installMock();
    renderAt(path);
    expect((await screen.findAllByText(text)).length).toBeGreaterThan(0);
  });

  it("the mock shows one child with a friend (CONTRACT.md §20) on the overview and on the kid page", async () => {
    installMock();
    renderAt("/");
    const card = await screen.findByRole("heading", { name: "Bé lớp 2" });
    expect(card.textContent).toBe("🐯 Bé lớp 2");
    expect(screen.getByRole("heading", { name: "Bé lớp 4" }).textContent).toBe("Bé lớp 4");
  });

  it("the kid page title shows the friend next to the nickname", async () => {
    installMock();
    renderAt("/kids/p1");
    const title = await screen.findByRole("heading", { level: 1, name: "Bé lớp 2" });
    expect(title.textContent).toBe("🐯 Bé lớp 2");
  });

  it("history pages with 'Xem thêm'", async () => {
    installMock();
    renderAt("/kids/p1");
    await screen.findByRole("button", { name: "Xem thêm" });
    expect(screen.getAllByRole("link", { name: /câu ·/ })).toHaveLength(20);
    fireEvent.click(screen.getByRole("button", { name: "Xem thêm" }));
    await screen.findByText((_, element) => element?.tagName === "UL" && element.querySelectorAll("li").length === 26);
    expect(screen.queryByRole("button", { name: "Xem thêm" })).toBeNull();
  });
});

describe("mock API: Grok Bot (CONTRACT.md §21)", () => {
  it("owner mock: l6 has an open flag, l7 was approved by the bot with 1 edit", async () => {
    installMock();
    expect((await api.me()).role).toBe("owner");
    const pending = await api.lessons("PENDING_REVIEW");
    expect(pending.lessons.find((l) => l.id === "l6")?.openFlag?.category).toBe("ABSURD");
    const ready = await api.lessons("READY");
    expect(ready.lessons.find((l) => l.id === "l7")).toMatchObject({ decidedBy: "Grok Bot", botEditCount: 1 });
    expect((await api.lesson("l7")).botChanges).toHaveLength(1);
  });

  it("bot login, 401/429, the allow list, flags, and the edit limit", async () => {
    const db = installMock();
    db.loggedIn = false;
    await expect(api.passwordLogin("bot@example.com", "sai")).rejects.toMatchObject({ kind: "unauthorized" });
    await expect(api.passwordLogin("bot@example.com", "khoa")).rejects.toMatchObject({ status: 429 });
    expect((await api.passwordLogin("bot@example.com", "ok")).role).toBe("bot");
    expect((await api.me()).role).toBe("bot");
    await expect(api.overview()).rejects.toMatchObject({ kind: "forbidden" });

    const flag = await api.flagLesson("l1", { category: "UNSURE", note: "Không chắc" });
    expect(flag.category).toBe("UNSURE");
    await expect(api.flagLesson("l1", { category: "UNSURE", note: "x" })).rejects.toMatchObject({ kind: "conflict", rawCode: "ALREADY_FLAGGED" });
    await expect(api.flagLesson("l4", { category: "UNSURE", note: "x" })).rejects.toMatchObject({ rawCode: "NOT_PENDING" });
    expect((await api.flagVariant("l4-i0-v2", { category: "ABSURD", note: "Lạ" })).category).toBe("ABSURD");
    expect((await api.lessons("READY")).lessons.find((l) => l.id === "l4")?.openFlag?.note).toBe("Lạ");

    // l1 has 3 draft items: the bot may change at most 1.
    const draft = (await api.lesson("l1")).draft?.items ?? [];
    const base = draft.map(({ id, question, answer, hint, criteria, sourceQuote, origin }) => ({ id, question, answer, hint, criteria, sourceQuote, origin }));
    const twoEdits = base.map((item, i) => (i < 2 ? { ...item, answer: `${item.answer} (sửa)` } : item));
    await expect(api.approveLesson("l1", { decisionId: crypto.randomUUID(), title: "Bài 5", subject: "TIENG_VIET", items: twoEdits })).rejects.toMatchObject({
      kind: "server",
      status: 422,
      rawCode: "TOO_MANY_EDITS",
    });
    const oneEdit = base.map((item, i) => (i === 0 ? { ...item, answer: `${item.answer} (sửa)` } : item));
    expect((await api.approveLesson("l1", { decisionId: crypto.randomUUID(), title: "Bài 5", subject: "TIENG_VIET", items: oneEdit })).applied).toBe(true);
    const done = await api.lesson("l1");
    expect(done.lesson).toMatchObject({ status: "READY", decidedBy: "Grok Bot", openFlag: null });
    expect(done.botChanges).toHaveLength(1);
  });
});
