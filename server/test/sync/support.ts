// Shared setup for the server-sync tests: one PGlite per test file, emptied before each test,
// Room-shaped row builders, and small request helpers.
import { sql } from "drizzle-orm";
import type { Hono } from "hono";
import type { PushRow } from "../../src/shared/api";
import type { Db } from "../../src/worker/db/client";
import { devices } from "../../src/worker/db/schema";
import type { AppEnv, Deps } from "../../src/worker/env";
import { createTestDb } from "../helpers/db";
import { fakeCtx, fakeEnv } from "../helpers/fakes";

export const DEVICE_ID = "11111111-1111-4111-8111-111111111111";
export const DEVICE = { id: DEVICE_ID, name: "Tab S10 FE" };
export const INSTALL = "22222222-2222-4222-8222-222222222222";
export const INSTALL_2 = "33333333-3333-4333-8333-333333333333";

/** 2026-11-12 10:00 Vietnam time (a Thursday). */
export const NOW = new Date("2026-11-12T03:00:00.000Z");

let shared: Promise<Db> | null = null;

/** The file's database, emptied, with one device row. */
export async function resetDb(): Promise<Db> {
  shared ??= createTestDb().then((r) => r.db);
  const db = await shared;
  await db.execute(sql`
    TRUNCATE profiles, check_sessions, photos, questions, attempts, help_requests, lessons, lesson_pages,
      review_items, review_sessions, review_attempts, app_events, devices, web_sessions, ai_calls,
      ai_budget_daily, notifications, lesson_drafts, change_feed, rewards, reward_grants, review_flags, bot_actions
      RESTART IDENTITY CASCADE`);
  await db.insert(devices).values({ id: DEVICE_ID, name: DEVICE.name, tokenHash: "hash-1" });
  return db;
}

export function testDeps(db: Db, env = fakeEnv(), now = () => NOW): Deps & { env: ReturnType<typeof fakeEnv> } {
  return { db, env, now, waitUntil: () => {} };
}

/** Rows of a raw query (PGlite answers { rows }). */
export async function q<T = Record<string, unknown>>(db: Db, query: ReturnType<typeof sql>): Promise<T[]> {
  const result = (await db.execute(query)) as unknown as { rows: T[] };
  return result.rows;
}

// ---------- Room rows (values as SQLite stores them) ----------

const math = (left = "27", op = "+", right = "18", result = "45", blank = "RESULT") =>
  JSON.stringify({ left, op, right, result, blank });

export const room = {
  profile: (id: string, over: Record<string, unknown> = {}) => ({ _rowid: 1, id, nickname: "Bin", grade: 2, ...over }),
  checkSession: (id: string, profileId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    profileId,
    startedAt: Date.parse("2026-11-12T02:00:00Z"),
    completedAt: null,
    ...over,
  }),
  photo: (id: string, sessionId: string, kind = "TASK") => ({ _rowid: 1, id, sessionId, kind, path: `photos/${sessionId}/${id}.jpg` }),
  question: (id: string, sessionId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    sessionId,
    questionIndex: 0,
    label: "Bài 1",
    type: "ARITHMETIC",
    taskText: "27 + 18 = ?",
    passageText: "",
    readAnswer: "27 + 18 = 44",
    mathJson: math("27", "+", "18", "44"),
    unsureJson: "[]",
    confirmedAnswer: null,
    confirmedMathJson: null,
    readFixedByKid: 0,
    status: "NEEDS_HELP",
    outcome: null,
    helpLevel: 1,
    hintsJson: JSON.stringify(["Cộng hàng đơn vị trước"]),
    messageForKid: "",
    wrongAttempts: 2,
    ...over,
  }),
  attempt: (id: string, questionId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    questionId,
    answer: "44",
    source: "KEYPAD",
    correct: 0,
    at: Date.parse("2026-11-12T02:05:00Z"),
    ...over,
  }),
  help: (id: string, profileId: string, sessionId: string | null, questionId: string | null, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    profileId,
    sessionId,
    questionId,
    reason: "TOO_MANY_TRIES",
    status: "OPEN",
    createdAt: Date.parse("2026-11-12T02:10:00Z"),
    notifyResult: null,
    notifiedAt: null,
    resolvedAt: null,
    parentNote: "",
    seenByKid: 0,
    ...over,
  }),
  lesson: (id: string, profileId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    profileId,
    subject: "TU_NHIEN_XA_HOI",
    title: "Cây xanh",
    sourceText: "Cây cần nước và ánh sáng.",
    status: "PENDING_REVIEW",
    extracted: 1,
    createdAt: Date.parse("2026-11-12T01:00:00Z"),
    submittedAt: Date.parse("2026-11-12T01:05:00Z"),
    reviewedAt: null,
    notifyResult: null,
    notifiedAt: null,
    ...over,
  }),
  page: (id: string, lessonId: string, rowid: number) => ({ _rowid: rowid, id, lessonId, path: `lessons/${lessonId}/${id}.jpg` }),
  /** The old schedule-only shape of a review_items row (an older app). */
  schedule: (id: string, over: Record<string, unknown> = {}) => ({ _rowid: 1, id, box: 2, dueDate: 20_405, lastResultCorrect: 1, ...over }),
  /** The whole review_items row, as the app sends it now. */
  item: (id: string, lessonId: string, profileId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    lessonId,
    profileId,
    position: 0,
    question: `Câu ${id}?`,
    answer: `Đáp án ${id}`,
    hint: "Đọc lại đoạn 2",
    criteria: "Có chữ nước",
    sourceQuote: "Cây cần nước",
    origin: "BOOK",
    box: 2,
    dueDate: 20_405,
    lastResultCorrect: 1,
    createdOrder: 1_762_000_000_000_000,
    ...over,
  }),
  reviewSession: (id: string, profileId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    profileId,
    startedAt: Date.parse("2026-11-12T02:00:00Z"),
    completedAt: null,
    ...over,
  }),
  reviewAttempt: (id: string, sessionId: string, itemId: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    sessionId,
    itemId,
    answer: "nước",
    source: "TYPED",
    verdict: "CORRECT",
    note: "",
    at: Date.parse("2026-11-12T02:01:00Z"),
    ...over,
  }),
  appEvent: (id: string, over: Record<string, unknown> = {}) => ({
    _rowid: 1,
    id,
    profileId: null,
    kind: "NETWORK",
    detail: "SocketTimeoutException",
    appVersion: "2.0.0",
    at: Date.parse("2026-11-12T02:00:00Z"),
    ...over,
  }),
};

export function U(table: PushRow["table"], row: Record<string, unknown>, seq: number): PushRow {
  return { table, id: String(row.id), op: "U", seq, row: row as PushRow["row"] };
}

export function D(table: PushRow["table"], id: string, seq: number): PushRow {
  return { table, id, op: "D", seq, row: null };
}

export function pushBody(rows: PushRow[], installId = INSTALL) {
  return { installId, appVersion: "2.0.0", rows };
}

/** A JSON request with Content-Length (like OkHttp sends it). */
export function jsonInit(method: string, body: unknown, headers: Record<string, string> = {}): RequestInit {
  const text = JSON.stringify(body);
  return {
    method,
    headers: { "content-type": "application/json", "content-length": String(Buffer.byteLength(text)), ...headers },
    body: text,
  };
}

export type TestApp = Hono<AppEnv>;

export function ctx() {
  return fakeCtx();
}
