import { eq } from "drizzle-orm";
import type { Db } from "../../src/worker/db/client";
import { notifications, reviewItems, rewardGrants, rewards } from "../../src/worker/db/schema";
import type { Env } from "../../src/worker/env";
import {
  PENDING_FLAG,
  handleCron,
  messageFor,
  notifyRoutes,
  queueNotification,
  setNotifyDbForTest,
  type DbOpener,
} from "../../src/worker/notify/telegram";
import { lessonReviewMessage, lessonSubjectName, reviewExplainMessage, rewardUsedMessage, shortName } from "../../src/worker/notify/texts";
import { createTestDb } from "../helpers/db";
import { fakeCtx, fakeEnv } from "../helpers/fakes";
import { addHelp, addLesson, addProfile, addQuestion, depsFor, freshDb, throwingDb } from "./rows";

const LINK = "https://hb.example.workers.dev";
const SEND_URL = "https://api.telegram.org/bottest-bot/sendMessage";

let db: Db;
let fetchMock: ReturnType<typeof vi.fn>;
let telegramReply: () => Response | Promise<Response>;

beforeEach(async () => {
  db = await freshDb();
  setNotifyDbForTest(() => ({ db, close: async () => {} }));
  telegramReply = () => Response.json({ ok: true, result: { message_id: 1 } });
  fetchMock = vi.fn(async (url: string) => {
    if (url !== SEND_URL) throw new Error(`unexpected fetch: ${url}`);
    return telegramReply();
  });
  vi.stubGlobal("fetch", fetchMock);
});
afterEach(() => {
  setNotifyDbForTest(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

async function queue(env: Env, kind: "HELP" | "LESSON_REVIEW" | "LESSON_UNREAD" | "REWARD_USED", targetId: string, text = `text ${targetId}`) {
  const { deps, drain } = depsFor(db, env);
  await queueNotification(deps, { kind, targetId, text });
  await drain();
}

const rowsOf = () => db.select().from(notifications).orderBy(notifications.id);
const sentBodies = () => fetchMock.mock.calls.map((call) => JSON.parse((call[1] as RequestInit).body as string));

describe("queueNotification", () => {
  it("sends one message per (kind, target)", async () => {
    const env = fakeEnv();
    await queue(env, "HELP", "h1");
    await queue(env, "HELP", "h1");
    await queue(env, "LESSON_REVIEW", "h1");
    await queue(env, "HELP", "h2");

    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(fetchMock.mock.calls[0]![1]).toMatchObject({ method: "POST", headers: { "Content-Type": "application/json" } });
    expect(sentBodies()).toEqual([
      { chat_id: "123", text: "text h1" },
      { chat_id: "123", text: "text h1" },
      { chat_id: "123", text: "text h2" },
    ]);
    const rows = await rowsOf();
    expect(rows).toHaveLength(3);
    expect(rows.every((r) => r.sentAt !== null && r.attempts === 1 && r.lastError === null)).toBe(true);
    expect(env.HB_KV.data.has(PENDING_FLAG)).toBe(false);
  });

  it("a failed send keeps the row, stores the status only and sets the KV flag", async () => {
    const env = fakeEnv();
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    telegramReply = () => Response.json({ ok: false, error_code: 429, description: "Too Many Requests" }, { status: 429 });
    await queue(env, "HELP", "h1");

    const [row] = await rowsOf();
    expect(row).toMatchObject({ sentAt: null, attempts: 1, lastError: "429" });
    expect(env.HB_KV.data.get(PENDING_FLAG)).toBe("1");
    // Logs never hold the token or the text.
    expect(JSON.stringify(warn.mock.calls)).not.toMatch(/test-bot|text h1/);
  });

  it("a network error is stored as 'network'", async () => {
    const env = fakeEnv();
    vi.spyOn(console, "warn").mockImplementation(() => {});
    telegramReply = () => {
      throw new TypeError(`fetch failed for ${SEND_URL}`);
    };
    await queue(env, "HELP", "h1");
    expect((await rowsOf())[0]).toMatchObject({ sentAt: null, attempts: 1, lastError: "network" });
    expect(env.HB_KV.data.get(PENDING_FLAG)).toBe("1");
  });

  it("an ok HTTP status with ok:false in the body is a failure", async () => {
    const env = fakeEnv();
    vi.spyOn(console, "warn").mockImplementation(() => {});
    telegramReply = () => Response.json({ ok: false });
    await queue(env, "HELP", "h1");
    expect((await rowsOf())[0]).toMatchObject({ sentAt: null, lastError: "200" });
  });

  it("when the background client cannot see the row, it sets the flag and the cron sends it later", async () => {
    const env = fakeEnv();
    const { db: otherDb } = await createTestDb(); // a client that does not see the new row
    setNotifyDbForTest(() => ({ db: otherDb, close: async () => {} }));
    await queue(env, "HELP", "h1");
    expect(fetchMock).not.toHaveBeenCalled();
    expect(env.HB_KV.data.get(PENDING_FLAG)).toBe("1");

    setNotifyDbForTest(() => ({ db, close: async () => {} }));
    await handleCron(env, fakeCtx().ctx);
    expect(sentBodies()).toEqual([{ chat_id: "123", text: "text h1" }]);
    expect(env.HB_KV.data.has(PENDING_FLAG)).toBe(false);
  });

  it("without a bot token (local dev) it keeps the row and calls nothing", async () => {
    const env = fakeEnv({ TELEGRAM_BOT_TOKEN: "" });
    await queue(env, "HELP", "h1");
    expect(fetchMock).not.toHaveBeenCalled();
    expect((await rowsOf())[0]).toMatchObject({ sentAt: null, attempts: 0, lastError: "no_config" });
    expect(env.HB_KV.data.has(PENDING_FLAG)).toBe(false);
  });
});

describe("handleCron", () => {
  it("without the KV flag it returns without any Postgres query", async () => {
    const env = fakeEnv();
    const opener = vi.fn<DbOpener>(() => ({ db: throwingDb(), close: async () => {} }));
    setNotifyDbForTest(opener);
    await db.insert(notifications).values({ kind: "HELP", targetId: "h1", text: "t" }); // unsent, but no flag
    await expect(handleCron(env, fakeCtx().ctx)).resolves.toBeUndefined();
    await expect(handleCron(env, fakeCtx().ctx, opener)).resolves.toBeUndefined();
    expect(opener).not.toHaveBeenCalled();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("with the flag it resends unsent rows and deletes the flag when none are left", async () => {
    const env = fakeEnv();
    env.HB_KV.data.set(PENDING_FLAG, "1");
    await db.insert(notifications).values([
      { kind: "HELP", targetId: "h1", text: "again 1", attempts: 1, lastError: "500" },
      { kind: "HELP", targetId: "h2", text: "given up", attempts: 5, lastError: "500" },
      { kind: "HELP", targetId: "h3", text: "done", attempts: 1, sentAt: new Date() },
    ]);
    await handleCron(env, fakeCtx().ctx);

    expect(sentBodies()).toEqual([{ chat_id: "123", text: "again 1" }]);
    const rows = await rowsOf();
    expect(rows[0]).toMatchObject({ attempts: 2, lastError: null });
    expect(rows[0]!.sentAt).not.toBeNull();
    expect(rows[1]).toMatchObject({ attempts: 5, sentAt: null });
    expect(env.HB_KV.data.has(PENDING_FLAG)).toBe(false);
  });

  it("keeps the flag while a row still fails, and stops after 5 tries in total", async () => {
    const env = fakeEnv();
    vi.spyOn(console, "warn").mockImplementation(() => {});
    telegramReply = () => new Response("bad gateway", { status: 502 });
    await queue(env, "HELP", "h1"); // try 1
    for (let i = 0; i < 6; i++) await handleCron(env, fakeCtx().ctx);

    expect(fetchMock).toHaveBeenCalledTimes(5);
    expect((await rowsOf())[0]).toMatchObject({ attempts: 5, sentAt: null, lastError: "502" });
    expect(env.HB_KV.data.has(PENDING_FLAG)).toBe(false); // nothing left that can be sent
  });
});

describe("messageFor", () => {
  beforeEach(async () => {
    await addProfile(db, "kid2", "Bé lớp 2");
    await addProfile(db, "kid4", "Na", 4);
    await addQuestion(db, "q1", { type: "ARITHMETIC", label: "Bài 1a", taskText: "SECRET TASK TEXT", readAnswer: "SECRET ANSWER" });
    await addQuestion(db, "q2", { type: "READING", label: "Câu 2" });
    await addQuestion(db, "q3", { type: "OTHER", label: "Câu 3" });
  });

  const help = (id: string) => messageFor(depsFor(db, fakeEnv()).deps, { kind: "HELP", targetId: id });

  it("question help: nickname, subject, label, and the dashboard link last", async () => {
    await addHelp(db, "h1", { profileId: "kid2", questionId: "q1" });
    await addHelp(db, "h2", { profileId: "kid4", questionId: "q2" });
    await addHelp(db, "h3", { profileId: "kid4", questionId: "q3" });
    expect(await help("h1")).toBe(
      `🔔 Bé lớp 2 cần anh/chị xem 1 câu (Toán, Bài 1a). Mở tablet → Chế độ anh/chị.\nMở: ${LINK}/help/h1`,
    );
    expect(await help("h2")).toBe(`🔔 Bé Na cần anh/chị xem 1 câu (Tiếng Việt, Câu 2). Mở tablet → Chế độ anh/chị.\nMở: ${LINK}/help/h2`);
    expect(await help("h3")).toContain("(Bài tập, Câu 3)");
    // No child text: not the task text and not the answer.
    expect(await help("h1")).not.toMatch(/SECRET/);
  });

  it("page help (no question, or a question that is gone) names the reason", async () => {
    await addHelp(db, "h1", { profileId: "kid2", questionId: null, reason: "UNREADABLE" });
    await addHelp(db, "h2", { profileId: "kid4", questionId: "deleted-question", reason: "TOO_MANY_TRIES" });
    await addHelp(db, "h3", { profileId: "kid4", questionId: null, reason: "CANNOT_GRADE" });
    await addHelp(db, "h4", { profileId: "kid4", questionId: null, reason: "KID_ASKED" });
    expect(await help("h1")).toBe(`🔔 Bé lớp 2 cần anh/chị xem bài (mình chưa đọc được ảnh). Mở tablet → Chế độ anh/chị.\nMở: ${LINK}/help/h1`);
    expect(await help("h2")).toContain("(bé đã thử nhiều lần)");
    expect(await help("h3")).toContain("(mình chưa chấm được bài)");
    expect(await help("h4")).toContain("(bé nhờ anh/chị giúp)");
  });

  it("lessons: review text with the title, unread text without it", async () => {
    await addLesson(db, "L1", { profileId: "kid2", status: "PENDING_REVIEW", title: "  Bài 5:\n  Mùa   thu  " });
    await addLesson(db, "L2", { profileId: "kid4", status: "PENDING_REVIEW", extracted: false });
    await addLesson(db, "L3", { profileId: "kid4", status: "PENDING_REVIEW", title: "   " });
    const deps = depsFor(db, fakeEnv()).deps;
    expect(await messageFor(deps, { kind: "LESSON_REVIEW", targetId: "L1" })).toBe(
      `📚 Bé lớp 2 vừa thêm bài "Bài 5: Mùa thu". Mở tablet → Chế độ anh/chị để duyệt.\nMở: ${LINK}/lessons/L1`,
    );
    expect(await messageFor(deps, { kind: "LESSON_UNREAD", targetId: "L2" })).toBe(
      `📚 Bé Na vừa gửi ảnh một bài mới (mình chưa đọc được). Mở tablet → Chế độ anh/chị để xem.\nMở: ${LINK}/lessons/L2`,
    );
    expect(await messageFor(deps, { kind: "LESSON_REVIEW", targetId: "L3" })).toBe(
      `📚 Bé Na vừa thêm một bài mới. Mở tablet → Chế độ anh/chị để duyệt.\nMở: ${LINK}/lessons/L3`,
    );
  });

  it("answers null for unknown targets, resolved requests and decided lessons", async () => {
    await addHelp(db, "h1", { profileId: "kid2", questionId: "q1", status: "RESOLVED" });
    await addLesson(db, "L1", { profileId: "kid2", status: "READY" });
    const deps = depsFor(db, fakeEnv()).deps;
    expect(await help("nope")).toBeNull();
    expect(await help("h1")).toBeNull();
    expect(await messageFor(deps, { kind: "LESSON_REVIEW", targetId: "L1" })).toBeNull();
    expect(await messageFor(deps, { kind: "LESSON_UNREAD", targetId: "nope" })).toBeNull();
  });

  it("copies shortName and the 80-character title cut from Kotlin", () => {
    expect(shortName("  Bé An ")).toBe("An");
    expect(shortName("bé Na")).toBe("Na");
    expect(shortName("Bé bé Mi")).toBe("Mi");
    expect(shortName("Bin")).toBe("Bin");
    expect(lessonReviewMessage("An", "x".repeat(100))).toContain(`"${"x".repeat(80)}"`);
  });

  it("the full flow stores the text in notifications and sends it", async () => {
    await addHelp(db, "h1", { profileId: "kid2", questionId: "q1" });
    const { deps, drain } = depsFor(db, fakeEnv());
    const text = await messageFor(deps, { kind: "HELP", targetId: "h1" });
    await queueNotification(deps, { kind: "HELP", targetId: "h1", text: text! });
    await drain();
    expect((await db.select().from(notifications).where(eq(notifications.targetId, "h1")))[0]!.text).toBe(text);
    expect(sentBodies()[0].text.endsWith(`\nMở: ${LINK}/help/h1`)).toBe(true);
  });
});

describe("messageFor HELP, REVIEW_EXPLAIN (CONTRACT §16.3)", () => {
  async function addItem(id: string, lessonId: string) {
    await db.insert(reviewItems).values({
      id,
      lessonId,
      profileId: "kid4",
      position: 0,
      question: "SECRET QUESTION TEXT",
      answer: "SECRET ANSWER",
      hint: "",
      criteria: "",
      sourceQuote: "",
      origin: "SIMILAR",
      box: 1,
      createdOrder: 0,
    });
  }

  beforeEach(async () => {
    await addProfile(db, "kid4", "Bé Na", 4);
    await addLesson(db, "L1", { profileId: "kid4", status: "READY", subject: "KHOA_HOC", title: "  Bài 7:\n Nước  " });
    await addLesson(db, "L2", { profileId: "kid4", status: "READY", subject: "KHAC", title: "  " });
    await addItem("ri1", "L1");
    await addItem("ri2", "L2");
  });

  const help = (id: string) => messageFor(depsFor(db, fakeEnv()).deps, { kind: "HELP", targetId: id });

  it("nickname, lesson subject and title, then the link; no question text", async () => {
    await addHelp(db, "hx", { profileId: "kid4", questionId: null, reason: "REVIEW_EXPLAIN", reviewItemId: "ri1" });
    const text = await help("hx");
    expect(text).toBe(`🙋 Bé Na nhờ anh/chị giải thích 1 câu ôn bài (Khoa học, "Bài 7: Nước").\nMở: ${LINK}/help/hx`);
    expect(text).not.toMatch(/SECRET/);
  });

  it("no title → only the subject; an unknown item → no brackets; a resolved request → null", async () => {
    await addHelp(db, "h2", { profileId: "kid4", questionId: null, reason: "REVIEW_EXPLAIN", reviewItemId: "ri2" });
    await addHelp(db, "h3", { profileId: "kid4", questionId: null, reason: "REVIEW_EXPLAIN", reviewItemId: "ri-gone" });
    await addHelp(db, "h4", { profileId: "kid4", questionId: null, reason: "REVIEW_EXPLAIN", reviewItemId: "ri1", status: "RESOLVED" });
    expect(await help("h2")).toBe(`🙋 Bé Na nhờ anh/chị giải thích 1 câu ôn bài (Khác).\nMở: ${LINK}/help/h2`);
    expect(await help("h3")).toBe(`🙋 Bé Na nhờ anh/chị giải thích 1 câu ôn bài.\nMở: ${LINK}/help/h3`);
    expect(await help("h4")).toBeNull();
  });

  it("reviewExplainMessage cuts the title at 80 characters; every subject has a Vietnamese name", () => {
    expect(reviewExplainMessage("An", { subject: "TOAN", title: "x".repeat(100) })).toBe(
      `🙋 Bé An nhờ anh/chị giải thích 1 câu ôn bài (Toán, "${"x".repeat(80)}").`,
    );
    expect(
      ["TIENG_VIET", "TOAN", "TU_NHIEN_XA_HOI", "KHOA_HOC", "LICH_SU_DIA_LI", "DAO_DUC", "TIENG_ANH", "KHAC"].map(lessonSubjectName),
    ).toEqual(["Tiếng Việt", "Toán", "Tự nhiên và Xã hội", "Khoa học", "Lịch sử và Địa lí", "Đạo đức", "Tiếng Anh", "Khác"]);
  });
});

describe("messageFor REWARD_USED", () => {
  const GRANT = "00000000-0000-4000-8000-000000000011";
  const created = new Date("2026-11-01T00:00:00Z");

  beforeEach(async () => {
    await addProfile(db, "kid2", "Bé lớp 2");
    await db.insert(rewards).values({ id: "00000000-0000-4000-8000-000000000001", profileId: "kid2", emoji: "🍕", title: "Đi ăn pizza", streakDays: 5, createdAt: created, updatedAt: created });
  });

  async function addGrant(id: string, o: { usedAt: Date | null; emoji?: string; title?: string }) {
    await db.insert(rewardGrants).values({
      id,
      rewardId: "00000000-0000-4000-8000-000000000001",
      profileId: "kid2",
      runStart: id.endsWith("1") ? "2026-11-02" : "2026-11-09",
      earnedOn: "2026-11-06",
      emoji: o.emoji ?? "🍦",
      title: o.title ?? "  Ăn kem  ",
      streakDays: 3,
      earnedAt: created,
      usedAt: o.usedAt,
    });
  }

  const reward = (id: string) => messageFor(depsFor(db, fakeEnv()).deps, { kind: "REWARD_USED", targetId: id });

  it("nickname, the grant's own emoji + title (trimmed), and the link to the rewards tab last", async () => {
    await addGrant(GRANT, { usedAt: new Date("2026-11-12T03:00:00Z") });
    // The grant keeps the texts from when it was earned, not the reward's new texts.
    expect(await reward(GRANT)).toBe(`🎁 Bé lớp 2 vừa dùng phần thưởng: 🍦 Ăn kem\nMở: ${LINK}/kids/kid2?tab=rewards`);
  });

  it("answers null for a grant that is not used, an unknown grant, and an id that is not a UUID", async () => {
    await addGrant(GRANT, { usedAt: null });
    expect(await reward(GRANT)).toBeNull();
    expect(await reward("00000000-0000-4000-8000-000000000999")).toBeNull();
    expect(await reward("not-a-uuid")).toBeNull();
  });

  it("rewardUsedMessage: shortName, title cut at 80 characters", () => {
    expect(rewardUsedMessage(" Bé Na ", "📺", "  Xem hoạt hình  ")).toBe("🎁 Bé Na vừa dùng phần thưởng: 📺 Xem hoạt hình");
    expect(rewardUsedMessage("Bin", "🎁", "x".repeat(100))).toBe(`🎁 Bé Bin vừa dùng phần thưởng: 🎁 ${"x".repeat(80)}`);
  });

  it("one message per grant, even when it is queued twice", async () => {
    const env = fakeEnv();
    await queue(env, "REWARD_USED", GRANT);
    await queue(env, "REWARD_USED", GRANT);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect((await rowsOf())[0]).toMatchObject({ kind: "REWARD_USED", targetId: GRANT });
  });
});

describe("notifyRoutes", () => {
  it("is an empty router (POST /notify is not used)", () => {
    expect(notifyRoutes.routes).toHaveLength(0);
  });
});
