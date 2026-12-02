// OWNER: server-sync. SQL for the web Stats, Overview numbers, session list and AI usage (CONTRACT.md §12).
// - Vietnam time everywhere (AT TIME ZONE 'Asia/Ho_Chi_Minh'). Weeks start on Monday (date_trunc('week')).
// - Final result of a check question: the patch of its latest RESOLVED help request, else its own
//   status/outcome. firstTry = FIRST_TRY, afterHelp = AFTER_HINT/AFTER_GUIDANCE, byParent = BY_PARENT,
//   wrong = INCORRECT or NEEDS_HELP.
// - Review result per (session, item): first attempt CORRECT = firstTry, CORRECT later = afterHelp,
//   never CORRECT = wrong.
// - Postgres does the grouping. JS only merges a few hundred small rows at most (10 ms CPU).
// - Raw rows: counts are cast to int and sums to float8, times are formatted as ISO text in SQL,
//   because postgres.js returns bigint/numeric as strings and both drivers return timestamptz as text.
import { sql, type SQL } from "drizzle-orm";
import type { z } from "zod";
import type { QuestionType, Subject } from "../../shared/api";
import type { AiUsageReport, SessionSummary, Stats } from "../../shared/web-api";
import type { Db } from "../db/client";
import type { Env } from "../env";
import { currentStreak } from "./streak";

type SubjectName = z.infer<typeof Subject>;
type QuestionTypeName = z.infer<typeof QuestionType>;

/** The zone as an SQL literal (a constant, never user input). */
const VN = sql.raw("'Asia/Ho_Chi_Minh'");

const vnDayFormat = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Asia/Ho_Chi_Minh",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});

/** Vietnam date "YYYY-MM-DD" of [at]. */
export function vnDay(at: Date): string {
  return vnDayFormat.format(at);
}

/** Rows of a raw query. postgres.js answers an array; PGlite answers { rows }. */
export async function rowsOf<T>(db: Db, query: SQL): Promise<T[]> {
  const result = (await db.execute(query)) as unknown;
  if (Array.isArray(result)) return result as T[];
  return ((result as { rows?: T[] }).rows ?? []) as T[];
}

/** ISO 8601 text of a timestamptz, same format as Date.toISOString(). null stays null. */
export function iso(expr: SQL): SQL {
  return sql`to_char((${expr}) AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')`;
}

function ts(at: Date): SQL {
  return sql`${at.toISOString()}::timestamptz`;
}

/** Monday 00:00 Vietnam time of the week [weeks - 1] weeks before the week of [now]. */
function weeksStart(now: Date, weeks: number): SQL {
  return sql`((date_trunc('week', ${ts(now)} AT TIME ZONE ${VN}) - make_interval(weeks => ${weeks - 1}::int)) AT TIME ZONE ${VN})`;
}

/** 00:00 Vietnam time of the day [days - 1] days before the day of [now]. */
function daysStart(now: Date, days: number): SQL {
  return sql`((date_trunc('day', ${ts(now)} AT TIME ZONE ${VN}) - make_interval(days => ${days - 1}::int)) AT TIME ZONE ${VN})`;
}

/** 00:00 Vietnam time on the 1st of the month of [now]. */
function monthStart(now: Date): SQL {
  return sql`(date_trunc('month', ${ts(now)} AT TIME ZONE ${VN}) AT TIME ZONE ${VN})`;
}

// ---------------------------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------------------------

/**
 * Check questions with their final category ("firstTry" | "afterHelp" | "byParent" | "wrong" | null).
 * [where] can use q (questions) and s (check_sessions). null = not finished (READ, CONFIRMED).
 */
export function finalQuestions(where: SQL): SQL {
  return sql`
    SELECT q.id, q.session_id, q.type, q.label, q.task_text, q.read_fixed_by_kid, q.wrong_attempts, s.started_at,
      CASE
        WHEN f.outcome = 'FIRST_TRY' THEN 'firstTry'
        WHEN f.outcome IN ('AFTER_HINT', 'AFTER_GUIDANCE') THEN 'afterHelp'
        WHEN f.outcome = 'BY_PARENT' THEN 'byParent'
        WHEN f.status IN ('INCORRECT', 'NEEDS_HELP') THEN 'wrong'
      END AS cat
    FROM questions q
    JOIN check_sessions s ON s.id = q.session_id
    LEFT JOIN LATERAL (
      SELECT h.question_patch AS patch FROM help_requests h
      WHERE h.question_id = q.id AND h.status = 'RESOLVED' AND h.question_patch IS NOT NULL
      ORDER BY h.resolved_at DESC NULLS LAST, h.created_at DESC
      LIMIT 1
    ) hp ON true
    CROSS JOIN LATERAL (
      SELECT
        COALESCE(hp.patch->>'status', q.status) AS status,
        CASE WHEN hp.patch IS NULL THEN q.outcome ELSE hp.patch->>'outcome' END AS outcome
    ) f
    WHERE ${where}`;
}

/**
 * Review (session, item) pairs: first_ok = the first attempt was CORRECT, any_ok = one attempt was.
 * [where] can use ra (review_attempts) and rs (review_sessions).
 */
export function reviewPairs(where: SQL): SQL {
  return sql`
    SELECT ra.session_id, ra.item_id, rs.started_at,
      COALESCE((array_agg(ra.verdict ORDER BY ra.at, ra.id))[1] = 'CORRECT', false) AS first_ok,
      COALESCE(bool_or(ra.verdict = 'CORRECT'), false) AS any_ok
    FROM review_attempts ra
    JOIN review_sessions rs ON rs.id = ra.session_id
    WHERE ${where}
    GROUP BY ra.session_id, ra.item_id, rs.started_at`;
}

/** Category of a review pair, same names as finalQuestions. */
const REVIEW_CAT = sql.raw(`CASE WHEN p.first_ok THEN 'firstTry' WHEN p.any_ok THEN 'afterHelp' ELSE 'wrong' END`);

/** Check subject from the question type (the check session has no subject). */
function checkSubject(type: string): SubjectName {
  if (type === "READING") return "TIENG_VIET";
  if (type === "OTHER") return "KHAC";
  return "TOAN";
}

// ---------------------------------------------------------------------------------------------
// Streak and Overview
// ---------------------------------------------------------------------------------------------

/** Vietnam dates of completed check and review sessions, per profile. */
export async function doneDaysByProfile(db: Db, profileId?: string): Promise<Map<string, Set<string>>> {
  const filter = profileId === undefined ? sql`` : sql`AND profile_id = ${profileId}`;
  const rows = await rowsOf<{ profile_id: string; day: string }>(
    db,
    sql`
      SELECT DISTINCT profile_id, to_char(completed_at AT TIME ZONE ${VN}, 'YYYY-MM-DD') AS day
      FROM (
        SELECT profile_id, completed_at FROM check_sessions WHERE completed_at IS NOT NULL ${filter}
        UNION ALL
        SELECT profile_id, completed_at FROM review_sessions WHERE completed_at IS NOT NULL ${filter}
      ) s`,
  );
  const map = new Map<string, Set<string>>();
  for (const r of rows) {
    const set = map.get(r.profile_id) ?? new Set<string>();
    set.add(r.day);
    map.set(r.profile_id, set);
  }
  return map;
}

export interface OverviewRow {
  id: string;
  nickname: string;
  grade: number;
  animal: string | null;
  color: string | null;
  last_session_at: string | null;
  pending_lessons: number;
  open_help: number;
}

/** One row per profile with the numbers of its Overview card (except the streak). */
export async function overviewRows(db: Db): Promise<OverviewRow[]> {
  return rowsOf<OverviewRow>(
    db,
    sql`
      SELECT p.id, p.nickname, p.grade, p.animal, p.color,
        ${iso(sql`GREATEST(
          (SELECT max(c.started_at) FROM check_sessions c WHERE c.profile_id = p.id),
          (SELECT max(r.started_at) FROM review_sessions r WHERE r.profile_id = p.id))`)} AS last_session_at,
        (SELECT count(*) FROM lessons l WHERE l.profile_id = p.id AND l.status = 'PENDING_REVIEW')::int AS pending_lessons,
        (SELECT count(*) FROM help_requests h WHERE h.profile_id = p.id AND h.status = 'OPEN')::int AS open_help
      FROM profiles p
      ORDER BY p.nickname, p.id`,
  );
}

// ---------------------------------------------------------------------------------------------
// Session list
// ---------------------------------------------------------------------------------------------

/**
 * Check and review sessions of a child, newest first, with their result numbers.
 * Check: notRight = needs the parent (final NEEDS_HELP/INCORRECT, or BY_PARENT).
 * Review: notRight = never CORRECT (shown answer or not graded).
 */
export async function sessionSummaries(
  db: Db,
  profileId: string,
  before: Date | null,
  limit: number,
): Promise<z.infer<typeof SessionSummary>[]> {
  const older = before === null ? sql`` : sql`AND started_at < ${ts(before)}`;
  const rows = await rowsOf<{
    kind: "CHECK" | "REVIEW";
    id: string;
    started_at: string;
    completed_at: string | null;
    total: number;
    first_try: number;
    after_help: number;
    not_right: number;
  }>(
    db,
    sql`
      WITH page AS (
        SELECT * FROM (
          SELECT 'CHECK'::text AS kind, id, started_at, completed_at FROM check_sessions
          WHERE profile_id = ${profileId} ${older}
          UNION ALL
          SELECT 'REVIEW'::text AS kind, id, started_at, completed_at FROM review_sessions
          WHERE profile_id = ${profileId} ${older}
        ) s
        ORDER BY started_at DESC, id DESC
        LIMIT ${limit}::int
      ),
      cq AS (
        SELECT x.session_id, count(*)::int AS total,
          count(*) FILTER (WHERE x.cat = 'firstTry')::int AS first_try,
          count(*) FILTER (WHERE x.cat = 'afterHelp')::int AS after_help,
          count(*) FILTER (WHERE x.cat IN ('wrong', 'byParent'))::int AS not_right
        FROM (${finalQuestions(sql`q.session_id IN (SELECT id FROM page WHERE kind = 'CHECK')`)}) x
        GROUP BY x.session_id
      ),
      rq AS (
        SELECT p.session_id, count(*)::int AS total,
          count(*) FILTER (WHERE p.first_ok)::int AS first_try,
          count(*) FILTER (WHERE NOT p.first_ok AND p.any_ok)::int AS after_help,
          count(*) FILTER (WHERE NOT p.any_ok)::int AS not_right
        FROM (${reviewPairs(sql`ra.session_id IN (SELECT id FROM page WHERE kind = 'REVIEW')`)}) p
        GROUP BY p.session_id
      )
      SELECT pg.kind, pg.id, ${iso(sql`pg.started_at`)} AS started_at, ${iso(sql`pg.completed_at`)} AS completed_at,
        COALESCE(c.total, r.total, 0) AS total,
        COALESCE(c.first_try, r.first_try, 0) AS first_try,
        COALESCE(c.after_help, r.after_help, 0) AS after_help,
        COALESCE(c.not_right, r.not_right, 0) AS not_right
      FROM page pg
      LEFT JOIN cq c ON pg.kind = 'CHECK' AND c.session_id = pg.id
      LEFT JOIN rq r ON pg.kind = 'REVIEW' AND r.session_id = pg.id
      ORDER BY pg.started_at DESC, pg.id DESC`,
  );
  return rows.map((r) => ({
    kind: r.kind,
    id: r.id,
    startedAt: r.started_at,
    completedAt: r.completed_at,
    total: r.total,
    firstTry: r.first_try,
    afterHelp: r.after_help,
    notRight: r.not_right,
  }));
}

// ---------------------------------------------------------------------------------------------
// Stats
// ---------------------------------------------------------------------------------------------

type Counts = { firstTry: number; afterHelp: number; byParent: number; wrong: number };
type Cat = keyof Counts;

/**
 * Stats of one child for the last [weeks] weeks (this week included). Only finished sessions count,
 * like the plan's example SQL (`completed_at IS NOT NULL`). The streak uses all finished sessions.
 */
export async function kidStats(db: Db, profileId: string, weeks: number, now: Date): Promise<Stats> {
  const from = weeksStart(now, weeks);
  const checkWhere = sql`s.profile_id = ${profileId} AND s.completed_at IS NOT NULL AND s.started_at >= ${from}`;
  const reviewWhere = sql`rs.profile_id = ${profileId} AND rs.completed_at IS NOT NULL AND rs.started_at >= ${from}`;

  const [checkRows, reviewRows, topWrong, helpRow, minutes, doneDays] = await Promise.all([
    rowsOf<{ week: string; type: QuestionTypeName; cat: Cat | null; n: number; fixed: number }>(
      db,
      sql`
        SELECT to_char(date_trunc('week', x.started_at AT TIME ZONE ${VN}), 'YYYY-MM-DD') AS week, x.type, x.cat,
          count(*)::int AS n, count(*) FILTER (WHERE x.read_fixed_by_kid)::int AS fixed
        FROM (${finalQuestions(checkWhere)}) x
        GROUP BY 1, 2, 3`,
    ),
    rowsOf<{ week: string; lesson_id: string; title: string; subject: SubjectName; cat: Cat; n: number }>(
      db,
      sql`
        SELECT to_char(date_trunc('week', p.started_at AT TIME ZONE ${VN}), 'YYYY-MM-DD') AS week,
          l.id AS lesson_id, l.title, l.subject, ${REVIEW_CAT} AS cat, count(*)::int AS n
        FROM (${reviewPairs(reviewWhere)}) p
        JOIN review_items ri ON ri.id = p.item_id
        JOIN lessons l ON l.id = ri.lesson_id
        GROUP BY 1, 2, 3, 4, 5`,
    ),
    rowsOf<{ kind: "CHECK" | "REVIEW"; text: string; wrong_attempts: number; last_at: string }>(
      db,
      sql`
        SELECT kind, text, wrong_attempts, ${iso(sql`last_ts`)} AS last_at FROM (
          SELECT 'CHECK'::text AS kind, COALESCE(NULLIF(x.task_text, ''), x.label) AS text, x.wrong_attempts,
            COALESCE((SELECT max(a.at) FROM attempts a WHERE a.question_id = x.id), x.started_at) AS last_ts
          FROM (${finalQuestions(checkWhere)}) x
          WHERE x.wrong_attempts > 0
          UNION ALL
          SELECT 'REVIEW'::text, ri.question, count(*)::int, max(ra.at)
          FROM review_attempts ra
          JOIN review_sessions rs ON rs.id = ra.session_id
          JOIN review_items ri ON ri.id = ra.item_id
          WHERE ${reviewWhere} AND (ra.verdict = 'INCORRECT' OR ra.source = 'DONT_KNOW')
          GROUP BY ri.id, ri.question
        ) t
        ORDER BY wrong_attempts DESC, last_ts DESC
        LIMIT 5`,
    ),
    rowsOf<{ cannot_grade: number; unreadable: number }>(
      db,
      sql`
        SELECT count(*) FILTER (WHERE reason = 'CANNOT_GRADE')::int AS cannot_grade,
          count(*) FILTER (WHERE reason = 'UNREADABLE')::int AS unreadable
        FROM help_requests WHERE profile_id = ${profileId} AND created_at >= ${from}`,
    ),
    rowsOf<{ day: string; minutes: number }>(
      db,
      sql`
        SELECT to_char(started_at AT TIME ZONE ${VN}, 'YYYY-MM-DD') AS day,
          round(sum(LEAST(GREATEST(EXTRACT(EPOCH FROM (completed_at - started_at)) / 60.0, 0), 60)))::int AS minutes
        FROM (
          SELECT started_at, completed_at FROM check_sessions
          WHERE profile_id = ${profileId} AND completed_at IS NOT NULL AND started_at >= ${from}
          UNION ALL
          SELECT started_at, completed_at FROM review_sessions
          WHERE profile_id = ${profileId} AND completed_at IS NOT NULL AND started_at >= ${from}
        ) s
        GROUP BY 1
        ORDER BY 1`,
    ),
    doneDaysByProfile(db, profileId),
  ]);

  // Weekly rows per (week, subject), check and review together.
  const weekly = new Map<string, { week: string; subject: SubjectName } & Counts>();
  const add = (week: string, subject: SubjectName, cat: Cat | null, n: number) => {
    if (cat === null) return;
    const key = `${week}|${subject}`;
    const row = weekly.get(key) ?? { week, subject, firstTry: 0, afterHelp: 0, byParent: 0, wrong: 0 };
    row[cat] += n;
    weekly.set(key, row);
  };

  const types = new Map<QuestionTypeName, { type: QuestionTypeName; total: number; wrong: number }>();
  let questionCount = 0;
  let fixedCount = 0;
  for (const r of checkRows) {
    add(r.week, checkSubject(r.type), r.cat, r.n);
    questionCount += r.n;
    fixedCount += r.fixed;
    if (r.cat === null) continue; // not finished: no right or wrong yet
    const t = types.get(r.type) ?? { type: r.type, total: 0, wrong: 0 };
    t.total += r.n;
    if (r.cat === "wrong") t.wrong += r.n;
    types.set(r.type, t);
  }

  const lessonsMap = new Map<string, { lessonId: string; title: string; subject: SubjectName; total: number; wrong: number }>();
  for (const r of reviewRows) {
    add(r.week, r.subject, r.cat, r.n);
    const l = lessonsMap.get(r.lesson_id) ?? { lessonId: r.lesson_id, title: r.title, subject: r.subject, total: 0, wrong: 0 };
    l.total += r.n;
    if (r.cat === "wrong") l.wrong += r.n;
    lessonsMap.set(r.lesson_id, l);
  }

  const byWrong = <T extends { total: number; wrong: number }>(a: T, b: T) => b.wrong - a.wrong || b.total - a.total;
  const help = helpRow[0] ?? { cannot_grade: 0, unreadable: 0 };
  return {
    streakDays: currentStreak(doneDays.get(profileId) ?? new Set(), vnDay(now)),
    weekly: [...weekly.values()].sort((a, b) => a.week.localeCompare(b.week) || a.subject.localeCompare(b.subject)),
    weakTypes: [...types.values()].sort(byWrong),
    weakLessons: [...lessonsMap.values()].sort(byWrong),
    topWrong: topWrong.map((r) => ({ kind: r.kind, text: r.text, wrongAttempts: r.wrong_attempts, lastAt: r.last_at })),
    reliability: {
      questions: questionCount,
      readFixedByKid: fixedCount,
      cannotGrade: help.cannot_grade,
      unreadable: help.unreadable,
    },
    studyMinutesDaily: minutes.map((r) => ({ day: r.day, minutes: r.minutes })),
  };
}

// ---------------------------------------------------------------------------------------------
// AI usage
// ---------------------------------------------------------------------------------------------

/** AI calls of the whole app for the last [days] Vietnam days, plus the cost of this Vietnam month. */
export async function aiUsage(db: Db, env: Env, days: number, now: Date): Promise<z.infer<typeof AiUsageReport>> {
  const from = daysStart(now, days);
  const [daily, month, errors] = await Promise.all([
    rowsOf<{ day: string; calls: number; errors: number; cost: number }>(
      db,
      sql`
        SELECT to_char(created_at AT TIME ZONE ${VN}, 'YYYY-MM-DD') AS day, count(*)::int AS calls,
          count(*) FILTER (WHERE ok = false)::int AS errors, COALESCE(sum(cost_micro_usd), 0)::float8 AS cost
        FROM ai_calls WHERE created_at >= ${from}
        GROUP BY 1 ORDER BY 1`,
    ),
    rowsOf<{ cost: number }>(
      db,
      sql`SELECT COALESCE(sum(cost_micro_usd), 0)::float8 AS cost FROM ai_calls WHERE created_at >= ${monthStart(now)}`,
    ),
    rowsOf<{ code: string; count: number }>(
      db,
      sql`
        SELECT error_code AS code, count(*)::int AS count FROM ai_calls
        WHERE created_at >= ${from} AND ok = false AND error_code IS NOT NULL
        GROUP BY 1 ORDER BY 2 DESC, 1`,
    ),
  ]);
  return {
    daily: daily.map((r) => ({ day: r.day, calls: r.calls, errors: r.errors, costMicroUsd: Math.round(r.cost) })),
    monthCostMicroUsd: Math.round(month[0]?.cost ?? 0),
    limits: {
      dailyCalls: Math.trunc(Number(env.AI_DAILY_CALL_LIMIT)) || 0,
      monthlyUsd: Number(env.AI_MONTHLY_USD_LIMIT) || 0,
    },
    errorsByCode: errors.map((r) => ({ code: r.code, count: r.count })),
  };
}
