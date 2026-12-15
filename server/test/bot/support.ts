// Shared setup for the Grok Bot tests (CONTRACT.md §21): the full app (buildApp) with a test db,
// a bot env with a test password hash, sign-in helpers and lesson rows.
import { eq } from "drizzle-orm";
import { Hono } from "hono";
import { sha256Hex } from "../../src/worker/auth/crypto";
import { hashPassword } from "../../src/worker/auth/password";
import type { Db } from "../../src/worker/db/client";
import { devices, lessonDrafts, lessonPages, lessons, reviewItems, reviewVariants, webSessions } from "../../src/worker/db/schema";
import type { AppEnv, Env } from "../../src/worker/env";
import { buildApp } from "../../src/worker/index";
import { fakeCtx, fakeEnv } from "../helpers/fakes";
import { addLesson, addProfile } from "../core/rows";

/** 2026-11-12 10:00 Vietnam time. */
export const NOW = new Date("2026-11-12T03:00:00.000Z");
export const ORIGIN = "https://hb.example.workers.dev";
export const BOT_EMAIL = "grok-bot@example.com";
/** A test password made only for these tests. */
export const BOT_PASSWORD = "test-only-bot-password-42";
export const WEBHOOK_URL = "https://grok.example.com/routines/hook";
export const DEVICE = { id: "0c4f2b8e-2f6e-4a8b-9a51-6a1f1f8f3b11", name: "Tab S10 FE" };

let hash: Promise<string> | null = null;

/** The test password hash (PBKDF2 20 000 rounds, once per file). */
export function botHash(): Promise<string> {
  hash ??= hashPassword(BOT_PASSWORD);
  return hash;
}

export type TestEnv = ReturnType<typeof fakeEnv>;

/** An env with the bot on. */
export async function botEnv(over: Partial<Env> = {}): Promise<TestEnv> {
  return fakeEnv({ BOT_EMAIL, BOT_PASSWORD_HASH: await botHash(), ...over });
}

/** buildApp() as in production; only the db and the clock come from the test. */
export function fullApp(db: Db, now: () => Date = () => NOW) {
  const outer = new Hono<AppEnv>();
  outer.use("*", async (c, next) => {
    c.set("db", db);
    c.set("closeDb", async () => {});
    c.set("now", now);
    await next();
  });
  outer.route("/", buildApp());
  return outer;
}

export const WRITE = { "X-HB": "1", Origin: ORIGIN, "Content-Type": "application/json" };

/** One request. `drain` waits for the waitUntil work (Telegram, webhook). */
export async function call(
  app: Hono<AppEnv>,
  env: Env,
  path: string,
  o: { method?: string; body?: unknown; cookie?: string; headers?: Record<string, string> } = {},
) {
  const { ctx, drain } = fakeCtx();
  const method = o.method ?? "GET";
  const headers: Record<string, string> = { ...(method === "GET" ? {} : WRITE), ...(o.headers ?? {}) };
  if (o.cookie) headers.Cookie = `hb_session=${o.cookie}`;
  const res = await app.request(
    path,
    { method, headers, body: o.body === undefined ? undefined : JSON.stringify(o.body) },
    env,
    ctx,
  );
  await drain();
  return res;
}

export function cookieOf(res: Response): string {
  const match = /hb_session=([^;]+)/.exec(res.headers.get("Set-Cookie") ?? "");
  if (!match) throw new Error("no session cookie");
  return match[1]!;
}

/** Bot sign-in through POST /api/web/auth/password. Returns the session cookie value. */
export async function botLogin(app: Hono<AppEnv>, env: Env): Promise<string> {
  const res = await call(app, env, "/api/web/auth/password", { method: "POST", body: { email: BOT_EMAIL, password: BOT_PASSWORD } });
  if (res.status !== 200) throw new Error(`bot login failed: ${res.status}`);
  return cookieOf(res);
}

/** An owner session row (as after a Google sign-in). Returns the cookie value. */
export async function ownerCookie(db: Db): Promise<string> {
  const id = `owner-session-${crypto.randomUUID()}`;
  await db.insert(webSessions).values({
    idHash: await sha256Hex(id),
    email: "owner@example.com",
    role: "owner",
    createdAt: NOW,
    lastSeenAt: NOW,
    expiresAt: new Date(NOW.getTime() + 86_400_000),
  });
  return id;
}

const SRC = { srcInstall: "11111111-1111-4111-8111-111111111111", srcSeq: 1 };

/** Draft item i of a lesson (ids "d1", "d2", ...). */
export function draftItem(i: number) {
  return {
    id: `d${i}`,
    question: `Câu hỏi số ${i}?`,
    answer: `Đáp án ${i}`,
    hint: "",
    criteria: "",
    sourceQuote: `Trích ${i}`,
    origin: "BOOK" as const,
  };
}

/** The approve items that change nothing (same ids and texts as the draft). */
export function sameItems(count: number) {
  return Array.from({ length: count }, (_, k) => draftItem(k + 1));
}

/**
 * Profile p1 (once), one lesson with a draft of [items] items and one page photo "<id>-page1".
 * The device row is added too (sync tests need it).
 */
export async function seedLesson(
  db: Db,
  id: string,
  o: { items?: number; status?: string; extracted?: boolean; submittedAt?: Date; title?: string; subject?: string } = {},
) {
  const existing = await db.select().from(devices);
  if (existing.length === 0) {
    await db.insert(devices).values({ id: DEVICE.id, name: DEVICE.name, tokenHash: "hash-1" });
    await addProfile(db, "p1", "Bin", 2);
  }
  await addLesson(db, id, {
    profileId: "p1",
    status: o.status ?? "PENDING_REVIEW",
    extracted: o.extracted ?? true,
    title: o.title ?? "Bài 12: Phép cộng",
    subject: o.subject ?? "TOAN",
  });
  if (o.submittedAt) {
    await db.update(lessons).set({ submittedAt: o.submittedAt, createdAt: o.submittedAt }).where(eq(lessons.id, id));
  }
  const count = o.items ?? 3;
  await db.insert(lessonDrafts).values({
    lessonId: id,
    imageQuality: "CLEAR",
    subject: o.subject ?? "TOAN",
    title: o.title ?? "Bài 12: Phép cộng",
    sourceText: "Text of the book page",
    items: Array.from({ length: count }, (_, k) => draftItem(k + 1)),
    taskId: `task-${id}`,
  });
  await db.insert(lessonPages).values({ id: `${id}-page1`, lessonId: id, pageOrder: 0, ...SRC });
}

/** A READY lesson with one item "i1" and one PENDING variant "v1". */
export async function seedVariant(db: Db, lessonId = "lr") {
  await seedLesson(db, lessonId, { status: "READY" });
  await db.insert(reviewItems).values({
    id: "i1",
    lessonId,
    profileId: "p1",
    position: 0,
    question: "Câu gốc?",
    answer: "Đáp án gốc",
    hint: "",
    criteria: "",
    sourceQuote: "",
    origin: "BOOK",
    box: 1,
    dueDate: null,
    lastResultCorrect: null,
    createdOrder: 1,
    updatedAt: NOW,
    ...SRC,
  });
  await db.insert(reviewVariants).values({
    id: "v1",
    itemId: "i1",
    profileId: "p1",
    lessonId,
    position: 1,
    question: "Câu biến thể bí mật?",
    answer: "Đáp án biến thể",
    hint: "",
    criteria: "",
    status: "PENDING",
    createdAt: NOW,
  });
}

/** A fetch stub: Telegram answers ok, the webhook answers [webhookStatus]. Records every call. */
export function stubFetch(webhookStatus: () => number = () => 200) {
  const calls: { url: string; init: RequestInit }[] = [];
  const mock = vi.fn(async (url: string | URL, init: RequestInit = {}) => {
    const u = String(url);
    calls.push({ url: u, init });
    if (u.startsWith("https://api.telegram.org/")) return Response.json({ ok: true, result: { message_id: 1 } });
    if (u === WEBHOOK_URL) return new Response("{}", { status: webhookStatus() });
    throw new Error(`unexpected fetch: ${u}`);
  });
  vi.stubGlobal("fetch", mock);
  return {
    calls,
    telegramTexts: () =>
      calls.filter((c) => c.url.startsWith("https://api.telegram.org/")).map((c) => (JSON.parse(c.init.body as string) as { text: string }).text),
    webhookCalls: () => calls.filter((c) => c.url === WEBHOOK_URL),
  };
}
