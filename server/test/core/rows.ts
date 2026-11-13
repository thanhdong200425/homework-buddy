// Row builders for server-core tests. Only the columns a test cares about are parameters.
import { sql } from "drizzle-orm";
import type { Db } from "../../src/worker/db/client";
import { helpRequests, lessons, profiles, questions } from "../../src/worker/db/schema";
import type { Deps, Env } from "../../src/worker/env";
import { createTestDb } from "../helpers/db";

let shared: Promise<Db> | null = null;

/**
 * One migrated PGlite per test file (vitest loads this module once per file), emptied on every
 * call. Why: a new PGlite + migration takes about 3 s.
 */
export async function freshDb(): Promise<Db> {
  shared ??= createTestDb().then((t) => t.db);
  const db = await shared;
  const tables = await db.execute<{ name: string }>(
    sql`select tablename as name from pg_tables where schemaname = 'public'`,
  );
  const names = (tables as unknown as { rows: { name: string }[] }).rows.map((r) => `"${r.name}"`);
  if (names.length > 0) await db.execute(sql.raw(`truncate ${names.join(", ")} restart identity cascade`));
  return db;
}

const src = { srcInstall: "11111111-1111-4111-8111-111111111111", srcSeq: 1 };

export async function addProfile(db: Db, id: string, nickname: string, grade = 2) {
  await db.insert(profiles).values({ id, nickname, grade, ...src });
}

export async function addQuestion(db: Db, id: string, o: { type: string; label: string; taskText?: string; readAnswer?: string }) {
  await db.insert(questions).values({
    id,
    sessionId: "s1",
    questionIndex: 0,
    label: o.label,
    type: o.type,
    taskText: o.taskText ?? "3 + 4 = ?",
    passageText: "",
    readAnswer: o.readAnswer ?? "7",
    math: { left: "3", op: "+", right: "4", result: "7", blank: "RESULT" },
    unsure: [],
    confirmedAnswer: null,
    confirmedMath: null,
    readFixedByKid: false,
    status: "NEEDS_HELP",
    outcome: null,
    helpLevel: 0,
    hints: [],
    messageForKid: "",
    wrongAttempts: 0,
    ...src,
  });
}

export async function addHelp(
  db: Db,
  id: string,
  o: { profileId: string; questionId: string | null; reason?: string; status?: string; reviewItemId?: string | null },
) {
  await db.insert(helpRequests).values({
    id,
    profileId: o.profileId,
    // A REVIEW_EXPLAIN request has no check session (CONTRACT.md §16.2).
    sessionId: o.reviewItemId ? null : "s1",
    questionId: o.questionId,
    reviewItemId: o.reviewItemId ?? null,
    reason: o.reason ?? "KID_ASKED",
    status: o.status ?? "OPEN",
    createdAt: new Date("2026-11-12T03:00:00Z"),
    seenByKid: false,
    ...src,
  });
}

export async function addLesson(
  db: Db,
  id: string,
  o: { profileId: string; status: string; title?: string; extracted?: boolean; reviewedAt?: Date | null; subject?: string },
) {
  await db.insert(lessons).values({
    id,
    profileId: o.profileId,
    subject: o.subject ?? "TIENG_VIET",
    title: o.title ?? "Bài 5: Mùa thu",
    sourceText: "Text of the book page",
    status: o.status,
    extracted: o.extracted ?? true,
    createdAt: new Date("2026-11-10T02:00:00Z"),
    submittedAt: new Date("2026-11-10T02:05:00Z"),
    reviewedAt: o.reviewedAt ?? null,
    ...src,
  });
}

/** Deps for shared functions. waitUntil keeps the promises so the test can await them. */
export function depsFor(db: Db, env: Env, now: () => Date = () => new Date()) {
  const pending: Promise<unknown>[] = [];
  const deps: Deps = { db, env, now, waitUntil: (p) => void pending.push(p) };
  return { deps, drain: async () => void (await Promise.allSettled(pending.splice(0))) };
}

/** A db that throws on any use. Proves that a code path makes no Postgres query. */
export function throwingDb(): Db {
  return new Proxy({} as Db, {
    get() {
      throw new Error("db must not be used");
    },
  });
}
