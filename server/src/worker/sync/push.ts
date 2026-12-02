// OWNER: server-sync. POST /api/device/sync/push: writes the tablet's rows (CONTRACT.md §6).
// - One transaction. Tables in PUSH_ORDER, then deletes in the reverse order.
// - One multi-row statement per table (Hyperdrive query limit, 10 ms CPU): the newer-only rule runs
//   in SQL (ON CONFLICT ... WHERE), not in a JS loop over stored rows.
// - Newer-only: a row is written only when the stored src_install differs from installId, or the
//   stored src_seq < seq. Older rows are acked and ignored.
import { eq, getTableColumns, inArray, sql, type SQL } from "drizzle-orm";
import type { PgColumn, PgTable } from "drizzle-orm/pg-core";
import type { DraftItem, PushRequest, SyncTableName } from "../../shared/api";
import type { Db } from "../db/client";
import {
  appEvents,
  attempts,
  checkSessions,
  devices,
  helpRequests,
  lessonDrafts,
  lessonPages,
  lessons,
  photos,
  profiles,
  questions,
  reviewAttempts,
  reviewItems,
  reviewSessions,
} from "../db/schema";
import type { NotificationKind } from "../notify/telegram";
import {
  DELETABLE,
  type FullReviewItem,
  fullReviewItem,
  HAS_PROFILE_FK,
  PUSH_ORDER,
  questionValues,
  ROW_SCHEMAS,
  type RowOf,
} from "./tables";

type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];

/** A valid row of one table, with its outbox seq. */
interface Upsert<T extends SyncTableName> {
  seq: number;
  value: RowOf<T>;
}
interface Delete {
  id: string;
  seq: number;
}

export interface PushResult {
  acked: string[];
  /** New rows that need a Telegram message (sent after the commit). */
  notify: { kind: NotificationKind; targetId: string }[];
  /**
   * Profiles with a finished check or review session in this push (valid row, known profile,
   * completedAt not null). The route calls grantRewards for them after the commit (CONTRACT §15).
   */
  sessionProfiles: string[];
}

type Buckets = { [T in SyncTableName]: Upsert<T>[] };

/** Mirror tables with the src columns. */
type MirrorTable = PgTable & { id: PgColumn; srcInstall: PgColumn; srcSeq: PgColumn };

export async function applyPush(db: Db, deviceId: string, req: PushRequest, now: Date): Promise<PushResult> {
  const install = req.installId;
  const upserts = emptyBuckets();
  const deletes = new Map<SyncTableName, Delete[]>();
  /** Ack keys of rows that are valid. The rows with an unknown profile are removed below. */
  const ackByRow = new Map<string, string[]>();

  // 1. Validate and keep one entry per (table, id): the highest seq. The outbox has one entry per row,
  //    so a duplicate is unusual. Both keys are acked (the lower one counts as an older row).
  const latest = new Map<string, { row: PushRequest["rows"][number]; value: unknown }>();
  for (const row of req.rows) {
    const rowKey = `${row.table}:${row.id}`;
    let value: unknown = null;
    if (row.op === "U") {
      const parsed = row.row === null ? null : ROW_SCHEMAS[row.table].safeParse(row.row);
      if (!parsed?.success || parsed.data.id !== row.id) {
        // Not acked: the tablet keeps the row, and we can fix the server. Table + id only, no child text.
        console.warn("sync_bad_row", row.table, row.id);
        continue;
      }
      value = parsed.data;
    }
    ackByRow.set(rowKey, [...(ackByRow.get(rowKey) ?? []), `${rowKey}:${row.seq}`]);
    const before = latest.get(rowKey);
    if (!before || before.row.seq < row.seq) latest.set(rowKey, { row, value });
  }

  for (const { row, value } of latest.values()) {
    if (row.op === "D") {
      const list = deletes.get(row.table) ?? [];
      list.push({ id: row.id, seq: row.seq });
      deletes.set(row.table, list);
    } else {
      (upserts[row.table] as Upsert<SyncTableName>[]).push({ seq: row.seq, value } as Upsert<SyncTableName>);
    }
  }

  const notify: PushResult["notify"] = [];
  await db.transaction(async (tx) => {
    // profiles first: the other rows of this batch may point to a new profile.
    await insertProfiles(tx, install, upserts.profiles, now);
    await dropUnknownProfiles(tx, upserts, ackByRow);

    for (const table of PUSH_ORDER) {
      if (upserts[table].length === 0) continue;
      notify.push(...(await upsertTable(tx, table, upserts, install, now, deviceId)));
    }
    for (const table of [...PUSH_ORDER].reverse()) {
      const list = deletes.get(table);
      if (list && DELETABLE.has(table)) await deleteRows(tx, table, list, install);
    }
    await tx.update(devices).set({ lastSyncAt: now }).where(eq(devices.id, deviceId));
  });

  return { acked: [...ackByRow.values()].flat(), notify, sessionProfiles: finishedSessionProfiles(upserts) };
}

/** Read after dropUnknownProfiles, so rows of an unknown profile are not in the buckets any more. */
function finishedSessionProfiles(upserts: Buckets): string[] {
  const ids = new Set<string>();
  for (const u of [...upserts.check_sessions, ...upserts.review_sessions]) {
    if (u.value.completedAt !== null) ids.add(u.value.profileId);
  }
  return [...ids];
}

function emptyBuckets(): Buckets {
  return Object.fromEntries(PUSH_ORDER.map((t) => [t, []])) as unknown as Buckets;
}

/**
 * Rows that point to a profile the server does not have would fail the transaction (FK).
 * They are not acked, so the tablet sends them again after the profile row arrived.
 */
async function dropUnknownProfiles(tx: Tx, upserts: Buckets, ackByRow: Map<string, string[]>) {
  const wanted = new Set<string>();
  for (const table of HAS_PROFILE_FK) {
    for (const u of upserts[table] as Upsert<"check_sessions">[]) wanted.add(u.value.profileId);
  }
  if (wanted.size === 0) return;
  const found = await tx.select({ id: profiles.id }).from(profiles).where(inArray(profiles.id, [...wanted]));
  const known = new Set(found.map((r) => r.id));
  if (known.size === wanted.size) return;
  for (const table of HAS_PROFILE_FK) {
    const list = upserts[table] as Upsert<"check_sessions">[];
    const kept = list.filter((u) => {
      if (known.has(u.value.profileId)) return true;
      console.warn("sync_unknown_profile", table, u.value.id);
      ackByRow.delete(`${table}:${u.value.id}`);
      return false;
    });
    (upserts as Record<string, unknown[]>)[table] = kept;
  }
}

// ---------------------------------------------------------------------------------------------
// Upserts
// ---------------------------------------------------------------------------------------------

/** `excluded.<column>`: the value from the INSERT row in ON CONFLICT DO UPDATE. */
function excluded(col: PgColumn): SQL {
  return sql.raw(`excluded."${col.name}"`);
}

/** The newer-only rule for ON CONFLICT DO UPDATE ... WHERE. */
function newerOnly(t: MirrorTable): SQL {
  return sql`(${t.srcInstall} <> excluded.src_install OR ${t.srcSeq} < excluded.src_seq)`;
}

/** SET every column except the primary key to the pushed value. */
function setAll(t: MirrorTable): Record<string, SQL> {
  const set: Record<string, SQL> = {};
  for (const [key, col] of Object.entries(getTableColumns(t))) {
    if (key !== "id") set[key] = excluded(col);
  }
  return set;
}

function src(install: string, seq: number, now: Date) {
  return { srcInstall: install, srcSeq: seq, syncedAt: now };
}

async function insertProfiles(tx: Tx, install: string, rows: Upsert<"profiles">[], now: Date) {
  if (rows.length === 0) return;
  // Insert only: edits go through the profile.update decision, so an existing row stays as it is.
  await tx
    .insert(profiles)
    .values(rows.map((r) => ({ ...r.value, updatedAt: now, ...src(install, r.seq, now) })))
    .onConflictDoNothing({ target: profiles.id });
}

/** Writes one table. Returns the new rows that need a notification. */
async function upsertTable(
  tx: Tx,
  table: SyncTableName,
  b: Buckets,
  install: string,
  now: Date,
  deviceId: string,
): Promise<PushResult["notify"]> {
  switch (table) {
    case "profiles":
      return []; // done before the profile check
    case "check_sessions":
      await upsertAll(tx, checkSessions, b.check_sessions.map((r) => ({ ...r.value, ...src(install, r.seq, now) })));
      return [];
    case "review_sessions":
      await upsertAll(tx, reviewSessions, b.review_sessions.map((r) => ({ ...r.value, ...src(install, r.seq, now) })));
      return [];
    case "app_events":
      await upsertAll(tx, appEvents, b.app_events.map((r) => ({ ...r.value, ...src(install, r.seq, now) })));
      return [];
    case "photos":
      await upsertAll(tx, photos, b.photos.map((r) => ({ ...r.value, ...src(install, r.seq, now) })));
      return [];
    case "questions":
      await upsertAll(tx, questions, b.questions.map((r) => ({ ...questionValues(r.value), ...src(install, r.seq, now) })));
      return [];
    case "attempts":
      await upsertAll(tx, attempts, b.attempts.map((r) => ({ ...r.value, ...src(install, r.seq, now) })));
      return [];
    case "review_attempts":
      await upsertAll(tx, reviewAttempts, b.review_attempts.map((r) => ({ ...r.value, ...src(install, r.seq, now) })));
      return [];
    case "lessons":
      return upsertLessons(tx, b.lessons, install, now);
    case "help_requests":
      return upsertHelp(tx, b.help_requests, install, now, deviceId);
    case "lesson_pages":
      await insertPages(tx, b.lesson_pages, install, now);
      return [];
    case "review_items":
      // Never a notification: adopted v1 items and drafts are old data.
      await upsertReviewItems(tx, b.review_items, install, now);
      return [];
  }
}

async function upsertAll(tx: Tx, t: MirrorTable, values: Record<string, unknown>[]) {
  if (values.length === 0) return;
  await tx
    .insert(t)
    .values(values as never)
    .onConflictDoUpdate({ target: t.id, set: setAll(t), setWhere: newerOnly(t) });
}

/**
 * lessons: kid columns only. status (and reviewed_at) only on insert: PENDING_REVIEW, or READY/REJECTED
 * from the backfill of v1 data. Decisions own status, reviewed_at and decision_*.
 * title and subject change only while the server row is PENDING_REVIEW. Why: the approval writes the
 * parent's title and subject; a late row from the tablet must not overwrite them.
 * DRAFT rows are acked and ignored (the server never keeps DRAFT; the trigger should not send them).
 */
async function upsertLessons(tx: Tx, rows: Upsert<"lessons">[], install: string, now: Date) {
  const values = rows
    .filter((r) => r.value.status !== "DRAFT")
    .map((r) => ({ ...r.value, ...src(install, r.seq, now) }));
  if (values.length === 0) return [];
  const pending = sql`${lessons.status} = 'PENDING_REVIEW'`;
  const written = await tx
    .insert(lessons)
    .values(values)
    .onConflictDoUpdate({
      target: lessons.id,
      set: {
        subject: sql`CASE WHEN ${pending} THEN excluded.subject ELSE ${lessons.subject} END`,
        title: sql`CASE WHEN ${pending} THEN excluded.title ELSE ${lessons.title} END`,
        sourceText: excluded(lessons.sourceText),
        extracted: excluded(lessons.extracted),
        createdAt: excluded(lessons.createdAt),
        submittedAt: excluded(lessons.submittedAt),
        srcInstall: excluded(lessons.srcInstall),
        srcSeq: excluded(lessons.srcSeq),
        syncedAt: excluded(lessons.syncedAt),
      },
      setWhere: newerOnly(lessons),
    })
    .returning({
      id: lessons.id,
      inserted: sql<boolean>`(${lessons}.xmax = 0)`,
      status: lessons.status,
      extracted: lessons.extracted,
    });
  return written
    .filter((r) => r.inserted && r.status === "PENDING_REVIEW")
    .map((r) => ({ kind: (r.extracted ? "LESSON_REVIEW" : "LESSON_UNREAD") as NotificationKind, targetId: r.id }));
}

/**
 * help_requests: kid columns only (also review_item_id and review_session_id, CONTRACT.md §16, and
 * review_variant_id, §18).
 * status is written on insert. On update it never changes: the contract allows it only while the
 * server row is OPEN and the tablet says OPEN, which changes nothing.
 * The decision columns are never written on update.
 * - Insert of a row that is not OPEN = v1 data (a v2 tablet always pushes a new request as OPEN).
 *   Then v1Decision() fills the decision columns once, from the tablet's row (CONTRACT §6).
 */
async function upsertHelp(tx: Tx, rows: Upsert<"help_requests">[], install: string, now: Date, deviceId: string) {
  const written = await tx
    .insert(helpRequests)
    .values(
      rows.map(({ value: v, seq }) => ({
        id: v.id,
        profileId: v.profileId,
        sessionId: v.sessionId,
        questionId: v.questionId,
        reviewItemId: v.reviewItemId ?? null,
        reviewSessionId: v.reviewSessionId ?? null,
        reviewVariantId: v.reviewVariantId ?? null,
        reason: v.reason,
        status: v.status,
        createdAt: v.createdAt,
        seenByKid: v.seenByKid,
        ...(v.status === "OPEN" ? {} : v1Decision(v, deviceId)),
        ...src(install, seq, now),
      })),
    )
    .onConflictDoUpdate({
      target: helpRequests.id,
      set: {
        profileId: excluded(helpRequests.profileId),
        sessionId: excluded(helpRequests.sessionId),
        questionId: excluded(helpRequests.questionId),
        // COALESCE: a row from an app before Room v6 has no such keys (null here). It must not clear
        // a value that a newer app sent. The tablet never changes these columns after the insert.
        reviewItemId: sql`COALESCE(excluded.review_item_id, ${helpRequests.reviewItemId})`,
        reviewSessionId: sql`COALESCE(excluded.review_session_id, ${helpRequests.reviewSessionId})`,
        reviewVariantId: sql`COALESCE(excluded.review_variant_id, ${helpRequests.reviewVariantId})`,
        reason: excluded(helpRequests.reason),
        createdAt: excluded(helpRequests.createdAt),
        seenByKid: excluded(helpRequests.seenByKid),
        srcInstall: excluded(helpRequests.srcInstall),
        srcSeq: excluded(helpRequests.srcSeq),
        syncedAt: excluded(helpRequests.syncedAt),
      },
      setWhere: newerOnly(helpRequests),
    })
    .returning({ id: helpRequests.id, inserted: sql<boolean>`(${helpRequests}.xmax = 0)`, status: helpRequests.status });
  return written
    .filter((r) => r.inserted && r.status === "OPEN")
    .map((r) => ({ kind: "HELP" as NotificationKind, targetId: r.id }));
}

/**
 * The decision columns of a help request that was resolved on a v1 tablet (insert only).
 * - verdict: from the question's final status. questions are pushed before help_requests (rank 2 < 4
 *   on the tablet, and PUSH_ORDER here), so the server has the question. CORRECT → CORRECT,
 *   INCORRECT → INCORRECT, anything else (or no question row) → null ("Đã xem" on the web).
 * - decided_by: the pushing device, so the web shows "trên <device name>".
 * - decision_id and question_patch stay null: no v2 decision was made, and the question row already
 *   has the final status (v1 changed the question itself).
 */
function v1Decision(v: RowOf<"help_requests">, deviceId: string) {
  return {
    verdict:
      v.questionId === null
        ? null
        : sql<string | null>`(SELECT CASE ${questions.status} WHEN 'CORRECT' THEN 'CORRECT' WHEN 'INCORRECT' THEN 'INCORRECT' END
            FROM ${questions} WHERE ${questions.id} = ${v.questionId})`,
    note: v.parentNote ?? "",
    resolvedAt: v.resolvedAt ?? null,
    decidedBy: deviceId,
  };
}

/** lesson_pages: insert only. The page order is the tablet's SQLite rowid (the save order). */
async function insertPages(tx: Tx, rows: Upsert<"lesson_pages">[], install: string, now: Date) {
  await tx
    .insert(lessonPages)
    .values(
      rows.map((r) => ({ id: r.value.id, lessonId: r.value.lessonId, pageOrder: r.value._rowid, ...src(install, r.seq, now) })),
    )
    .onConflictDoNothing({ target: lessonPages.id });
}

/**
 * review_items (CONTRACT §6). The server creates the items (approval); the tablet sends the whole row.
 * 1. An id the server has: only the schedule (box, due_date, last_result_correct), newer-only.
 *    The other columns of the row are ignored, so a server-created item never changes.
 * 2. An unknown id with the whole row: maybe v1 data, see adoptV1Items.
 * 3. An unknown id in the old schedule-only shape: nothing changes (acked).
 */
async function upsertReviewItems(tx: Tx, rows: Upsert<"review_items">[], install: string, now: Date) {
  const found = await tx
    .select({ id: reviewItems.id })
    .from(reviewItems)
    .where(inArray(reviewItems.id, rows.map((r) => r.value.id)));
  const known = new Set(found.map((r) => r.id));
  const knownRows = rows.filter((r) => known.has(r.value.id));
  if (knownRows.length > 0) await updateSchedules(tx, knownRows, install, now);

  const unknown: Adoptable[] = [];
  for (const r of rows) {
    if (known.has(r.value.id)) continue;
    const item = fullReviewItem(r.value);
    if (item) unknown.push({ seq: r.seq, item });
  }
  if (unknown.length > 0) await adoptV1Items(tx, unknown, install, now);
}

/**
 * Marks a lesson_drafts row that adoptV1Items built from a v1 tablet's items (the AI task writes its
 * own task id, a UUID). Only such a row may get more items from a later push.
 */
export const V1_DRAFT_TASK = "v1-tablet";

type Adoptable = { seq: number; item: FullReviewItem };

/**
 * Unknown review items with the whole row: v1 data that the server never saw (CONTRACT §6 "Adopt v1 data").
 * - Lesson READY and decision_id null (decided on a v1 tablet): insert the items with all columns.
 *   Only lesson.approve creates items, and it always sets decision_id. So such a lesson has no
 *   server-created item, only items adopted here. ON CONFLICT DO NOTHING: never overwrite a row.
 * - Lesson PENDING_REVIEW with no lesson_drafts row, or a draft built here before: put the items in
 *   the draft (the web "Duyệt bài" page). Not in review_items: the approval creates them later.
 * - Anything else (REJECTED, decided by a v2 decision, an AI draft exists): ignored.
 * - Unknown lesson: ignored and logged (id only). The tablet pushes lessons (rank 1) before
 *   review_items (rank 2) and deletes only acked rows, so the lesson is already here, or it is in
 *   the same batch (PUSH_ORDER writes lessons first). It is missing only when the lesson row itself
 *   was not acked (bad row). Why not keep the items unacked: unacked rows stay first in the outbox
 *   order, so many of them would block every later push.
 * - The lesson rows are locked (FOR UPDATE) until the commit: a decision on the same lesson waits,
 *   so it never runs between our status check and our write.
 */
async function adoptV1Items(tx: Tx, rows: Adoptable[], install: string, now: Date) {
  const lessonIds = [...new Set(rows.map((r) => r.item.lessonId))];
  const found = await tx
    .select({
      id: lessons.id,
      profileId: lessons.profileId,
      status: lessons.status,
      decisionId: lessons.decisionId,
      subject: lessons.subject,
      title: lessons.title,
      sourceText: lessons.sourceText,
      draftTask: lessonDrafts.taskId,
      draftItems: lessonDrafts.items,
    })
    .from(lessons)
    .leftJoin(lessonDrafts, eq(lessonDrafts.lessonId, lessons.id))
    .where(inArray(lessons.id, lessonIds))
    .for("update", { of: lessons });
  const byId = new Map(found.map((l) => [l.id, l]));

  const ready: (typeof reviewItems.$inferInsert)[] = [];
  const drafts = new Map<string, { lesson: (typeof found)[number]; items: FullReviewItem[] }>();
  for (const { seq, item } of rows) {
    const lesson = byId.get(item.lessonId);
    if (!lesson) {
      console.warn("sync_item_unknown_lesson", item.id);
      continue;
    }
    if (lesson.status === "READY" && lesson.decisionId === null) {
      ready.push({
        id: item.id,
        lessonId: lesson.id,
        // The lesson's child, like the tablet's ReviewItemDto.toEntity: the item follows its lesson.
        profileId: lesson.profileId,
        position: item.position,
        question: item.question,
        answer: item.answer,
        hint: item.hint,
        criteria: item.criteria,
        sourceQuote: item.sourceQuote,
        origin: item.origin,
        box: item.box,
        dueDate: item.dueDate,
        lastResultCorrect: item.lastResultCorrect,
        retired: item.retired ?? false,
        createdOrder: item.createdOrder,
        // A v1 tablet has no SIMILAR items. A newer app sends the column; keep it when it is there.
        similarOf: item.similarOf ?? null,
        everWrong: item.everWrong ?? false,
        bonusDate: item.bonusDate ?? null,
        srcInstall: install,
        srcSeq: seq,
        updatedAt: now,
      });
    } else if (lesson.status === "PENDING_REVIEW" && (lesson.draftTask === null || lesson.draftTask === V1_DRAFT_TASK)) {
      const entry = drafts.get(lesson.id) ?? { lesson, items: [] };
      entry.items.push(item);
      drafts.set(lesson.id, entry);
    }
  }

  if (ready.length > 0) await tx.insert(reviewItems).values(ready).onConflictDoNothing({ target: reviewItems.id });

  for (const { lesson, items } of drafts.values()) {
    const merged = mergeDraftItems(lesson.draftItems, items);
    const values = {
      lessonId: lesson.id,
      imageQuality: "CLEAR",
      subject: lesson.subject,
      title: lesson.title,
      sourceText: lesson.sourceText,
      items: merged,
      taskId: V1_DRAFT_TASK,
      extractedAt: now,
    };
    await tx
      .insert(lessonDrafts)
      .values(values)
      // An AI draft written meanwhile (a re-read) wins: then this changes nothing.
      .onConflictDoUpdate({ target: lessonDrafts.lessonId, set: values, setWhere: eq(lessonDrafts.taskId, V1_DRAFT_TASK) });
  }
}

/**
 * The draft items of a v1 lesson: the ones from earlier pushes plus [items], one per id (the newest
 * push wins), in the tablet's position order.
 * - The items of one lesson can come in several pushes and in any order (≤ 100 rows per push), so
 *   each stored item keeps `position`. The web route sends only the DraftItem fields.
 * - Same fields as the AI task writes (DraftItem in api.ts). The tablet item id stays, so an approval
 *   from this draft keeps the ids that the tablet already has.
 * - origin PARENT or SIMILAR cannot be in a v1 draft (v1 drafts come only from the AI, and SIMILAR is
 *   newer than v1). DraftItem allows only BOOK/GENERATED, so anything else becomes GENERATED and the
 *   web page still works.
 */
function mergeDraftItems(stored: unknown, items: FullReviewItem[]) {
  type Stored = DraftItem & { position: number };
  const byId = new Map<string, Stored>();
  if (Array.isArray(stored)) {
    for (const old of stored as Stored[]) byId.set(old.id, old);
  }
  for (const it of items) {
    byId.set(it.id, {
      id: it.id,
      question: it.question,
      answer: it.answer,
      hint: it.hint,
      criteria: it.criteria,
      sourceQuote: it.sourceQuote,
      origin: it.origin === "BOOK" ? "BOOK" : "GENERATED",
      position: it.position,
    });
  }
  return [...byId.values()].sort((a, b) => a.position - b.position || a.id.localeCompare(b.id));
}

/**
 * Schedule of items the server already has. src_install is null until the first update, so null counts as "differs".
 * Merged columns (they only grow, so an older row never undoes a newer one):
 * - retired = r OR v, skipped_revision = the larger one (at most skip_revision) (§17).
 * - ever_wrong = r OR v, bonus_date = greatest(r, v), null counts as smaller (§18). An older app sends
 *   neither: false and null change nothing.
 * - retired_by_parent is never written here (server only).
 */
async function updateSchedules(tx: Tx, rows: Upsert<"review_items">[], install: string, now: Date) {
  const values = sql.join(
    rows.map(
      (r) =>
        sql`(${r.value.id}::text, ${r.value.box}::int, ${r.value.dueDate}::date, ${r.value.lastResultCorrect}::boolean,
              ${r.value.retired ?? false}::boolean, ${r.value.skippedRevision ?? 0}::int,
              ${r.value.everWrong ?? false}::boolean, ${r.value.bonusDate ?? null}::date, ${r.seq}::bigint)`,
    ),
    sql`, `,
  );
  await tx.execute(sql`
    UPDATE ${reviewItems} AS r
    SET box = v.box, due_date = v.due_date, last_result_correct = v.lrc,
        retired = r.retired OR v.retired,
        skipped_revision = greatest(r.skipped_revision, least(r.skip_revision, v.skipped_revision)),
        ever_wrong = r.ever_wrong OR v.ever_wrong,
        bonus_date = greatest(r.bonus_date, v.bonus_date),
        src_install = ${install}, src_seq = v.seq, updated_at = ${now.toISOString()}::timestamptz
    FROM (VALUES ${values}) AS v(id, box, due_date, lrc, retired, skipped_revision, ever_wrong, bonus_date, seq)
    WHERE r.id = v.id AND (r.src_install IS DISTINCT FROM ${install} OR r.src_seq IS NULL OR r.src_seq < v.seq)`);
}

// ---------------------------------------------------------------------------------------------
// Deletes
// ---------------------------------------------------------------------------------------------

const TABLES: Record<SyncTableName, MirrorTable> = {
  profiles,
  check_sessions: checkSessions,
  review_sessions: reviewSessions,
  lessons,
  app_events: appEvents,
  photos,
  questions,
  lesson_pages: lessonPages,
  review_items: reviewItems as unknown as MirrorTable,
  attempts,
  review_attempts: reviewAttempts,
  help_requests: helpRequests,
};

/** Same newer-only rule: an old delete does not remove a row that was written again later. */
async function deleteRows(tx: Tx, table: SyncTableName, rows: Delete[], install: string) {
  const values = sql.join(
    rows.map((r) => sql`(${r.id}::text, ${r.seq}::bigint)`),
    sql`, `,
  );
  await tx.execute(sql`
    DELETE FROM ${TABLES[table]} AS t
    USING (VALUES ${values}) AS d(id, seq)
    WHERE t.id = d.id AND (t.src_install <> ${install} OR t.src_seq < d.seq)`);
}
