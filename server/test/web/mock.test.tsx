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
    ["/lessons/l4", "Câu hỏi ôn (2)"],
    ["/help", /Bé lớp 2 · Bài 2/],
    ["/help/h1", "Anh/chị chấm"],
    ["/help/h3", "Anh/chị xem"],
    ["/help/h4", "Anh/chị đã xử lý"],
    ["/settings", "Hồ sơ các em"],
    ["/nope", "Không tìm thấy trang"],
  ];

  it.each(pages)("%s", async (path, text) => {
    installMock();
    renderAt(path);
    expect((await screen.findAllByText(text)).length).toBeGreaterThan(0);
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
