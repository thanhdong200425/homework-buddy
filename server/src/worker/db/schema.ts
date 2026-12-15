// Postgres tables. Owner: the contract (server/CONTRACT.md). Agents do not change this file;
// they ask for a change in their report, and the integrator adds it with a new migration.
//
// Two kinds of tables:
// 1. Mirrors of the tablet's Room tables (kid data). The id is the tablet's UUID (text).
//    Every mirror row has src_install + src_seq: the server writes a pushed row only when the
//    install id differs or the seq is newer (pushes can arrive out of order).
//    Only FKs to profiles. Other references are plain indexed columns, so kid history is never
//    rejected because a parent row is missing or arrived in a later batch.
// 2. Server-only tables (devices, sessions, AI calls, budget, notifications, drafts, change feed).
//
// Times are timestamptz. The tablet sends epoch millis; sync code converts them.

import { sql } from "drizzle-orm";
import {
  bigint,
  bigserial,
  boolean,
  date,
  index,
  integer,
  jsonb,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core";

const ts = (name: string) => timestamp(name, { withTimezone: true, mode: "date" });

/** Columns every mirror table has. */
const source = {
  srcInstall: text("src_install").notNull(),
  srcSeq: bigint("src_seq", { mode: "number" }).notNull(),
  syncedAt: ts("synced_at").notNull().defaultNow(),
};

// ---------------------------------------------------------------------------------------------
// Mirrors of tablet tables
// ---------------------------------------------------------------------------------------------

/**
 * Tablet table `profiles`. Row sync only inserts; edits go through the `profile.update` decision.
 * animal + color: the child's friend and color (CONTRACT.md §20). Both null (no friend yet) or both set.
 * Only the `profile.look` decision writes them; row sync never does.
 */
export const profiles = pgTable("profiles", {
  id: text("id").primaryKey(),
  nickname: text("nickname").notNull(),
  grade: integer("grade").notNull(),
  animal: text("animal"), // RAT | OX | TIGER | CAT | DRAGON | SNAKE | HORSE | GOAT | MONKEY | ROOSTER | DOG | PIG
  color: text("color"), // BLUE | GREEN | ORANGE | PINK | PURPLE | YELLOW
  updatedAt: ts("updated_at").notNull().defaultNow(),
  ...source,
});

/** Tablet table `check_sessions`. */
export const checkSessions = pgTable(
  "check_sessions",
  {
    id: text("id").primaryKey(),
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    startedAt: ts("started_at").notNull(),
    completedAt: ts("completed_at"),
    ...source,
  },
  (t) => [index("check_sessions_profile_idx").on(t.profileId, t.startedAt)],
);

/** Tablet table `photos` (no `path`: the R2 key is `photos/<id>.jpg`). */
export const photos = pgTable(
  "photos",
  {
    id: text("id").primaryKey(),
    sessionId: text("session_id").notNull(),
    kind: text("kind").notNull(), // TASK | ANSWER | FIX
    ...source,
  },
  (t) => [index("photos_session_idx").on(t.sessionId)],
);

/** Tablet table `questions`. Purely kid-owned: the parent's result lives in `help_requests`. */
export const questions = pgTable(
  "questions",
  {
    id: text("id").primaryKey(),
    sessionId: text("session_id").notNull(),
    questionIndex: integer("question_index").notNull(),
    label: text("label").notNull(),
    type: text("type").notNull(), // QuestionType
    taskText: text("task_text").notNull(),
    passageText: text("passage_text").notNull(),
    readAnswer: text("read_answer").notNull(),
    math: jsonb("math").notNull(), // MathItem
    unsure: jsonb("unsure").notNull(), // string[]
    confirmedAnswer: text("confirmed_answer"),
    confirmedMath: jsonb("confirmed_math"), // MathItem | null
    readFixedByKid: boolean("read_fixed_by_kid").notNull(),
    status: text("status").notNull(), // QuestionStatus
    outcome: text("outcome"), // Outcome | null
    helpLevel: integer("help_level").notNull(),
    hints: jsonb("hints").notNull(), // string[]
    messageForKid: text("message_for_kid").notNull(),
    wrongAttempts: integer("wrong_attempts").notNull(),
    ...source,
  },
  (t) => [index("questions_session_idx").on(t.sessionId)],
);

/** Tablet table `attempts`. */
export const attempts = pgTable(
  "attempts",
  {
    id: text("id").primaryKey(),
    questionId: text("question_id").notNull(),
    answer: text("answer").notNull(),
    source: text("source").notNull(), // AttemptSource
    correct: boolean("correct"),
    at: ts("at").notNull(),
    ...source,
  },
  (t) => [index("attempts_question_idx").on(t.questionId)],
);

/**
 * Tablet table `help_requests` plus the decision columns.
 * Row sync writes only the kid columns (profile, session, question, reason, created_at, seen_by_kid,
 * and status only while the server row is still OPEN). Decisions write the rest. Only exception: a v1
 * row inserted already RESOLVED gets its decision columns once from the tablet row (CONTRACT.md §6).
 */
export const helpRequests = pgTable(
  "help_requests",
  {
    id: text("id").primaryKey(),
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    sessionId: text("session_id"),
    questionId: text("question_id"),
    // REVIEW_EXPLAIN only (CONTRACT.md §16): the review item and the review session. No foreign key, like question_id.
    reviewItemId: text("review_item_id"),
    reviewSessionId: text("review_session_id"),
    // CONTRACT.md §18: the variant the child saw, when the card showed one. No foreign key.
    reviewVariantId: text("review_variant_id"),
    reason: text("reason").notNull(), // HelpReason
    status: text("status").notNull(), // OPEN | RESOLVED
    createdAt: ts("created_at").notNull(),
    seenByKid: boolean("seen_by_kid").notNull(),
    // Decision columns
    verdict: text("verdict"), // CORRECT | INCORRECT | null (page request resolved without a question)
    questionPatch: jsonb("question_patch"), // QuestionPatch (CONTRACT.md) | null
    note: text("note"), // parentNote on the tablet
    decisionId: uuid("decision_id"),
    decidedBy: text("decided_by"), // "web" | device id
    resolvedAt: ts("resolved_at"),
    ...source,
  },
  (t) => [
    index("help_requests_profile_idx").on(t.profileId, t.createdAt),
    index("help_requests_status_idx").on(t.status),
    index("help_requests_question_idx").on(t.questionId),
    index("help_requests_review_item_idx").on(t.reviewItemId),
  ],
);

/** Tablet table `lessons` (never DRAFT on the server). Decisions write status/reviewed_at/decision_*. */
export const lessons = pgTable(
  "lessons",
  {
    id: text("id").primaryKey(),
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    subject: text("subject").notNull(), // Subject
    title: text("title").notNull(),
    sourceText: text("source_text").notNull(),
    status: text("status").notNull(), // PENDING_REVIEW | READY | REJECTED
    extracted: boolean("extracted").notNull(),
    createdAt: ts("created_at").notNull(),
    submittedAt: ts("submitted_at"),
    reviewedAt: ts("reviewed_at"),
    decisionId: uuid("decision_id"),
    decidedBy: text("decided_by"),
    ...source,
  },
  (t) => [index("lessons_profile_idx").on(t.profileId), index("lessons_status_idx").on(t.status)],
);

/** Tablet table `lesson_pages`. Insert only. Page order = page_order (the tablet's SQLite rowid). */
export const lessonPages = pgTable(
  "lesson_pages",
  {
    id: text("id").primaryKey(),
    lessonId: text("lesson_id").notNull(),
    pageOrder: bigint("page_order", { mode: "number" }).notNull(),
    ...source,
  },
  (t) => [index("lesson_pages_lesson_idx").on(t.lessonId, t.pageOrder)],
);

/**
 * Final review items of READY lessons. Created by the server when a lesson is approved, or adopted
 * from a v1 tablet push for a lesson approved before v2 (CONTRACT.md §6 "Adopt v1 data").
 * After that, tablet pushes update the schedule, retirement and skip consumption.
 * AI proposals before approval live in `lesson_drafts.items`.
 */
export const reviewItems = pgTable(
  "review_items",
  {
    id: text("id").primaryKey(),
    lessonId: text("lesson_id").notNull(),
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    position: integer("position").notNull(),
    question: text("question").notNull(),
    answer: text("answer").notNull(),
    hint: text("hint").notNull(),
    criteria: text("criteria").notNull(),
    sourceQuote: text("source_quote").notNull(),
    origin: text("origin").notNull(), // BOOK | GENERATED | PARENT | SIMILAR
    // SIMILAR only: the id of the item it was made from (same lesson), else null (CONTRACT.md §16).
    similarOf: text("similar_of"),
    box: integer("box").notNull(),
    dueDate: date("due_date", { mode: "string" }), // "YYYY-MM-DD", Vietnam date
    lastResultCorrect: boolean("last_result_correct"),
    retired: boolean("retired").notNull().default(false),
    skipRevision: integer("skip_revision").notNull().default(0),
    skippedRevision: integer("skipped_revision").notNull().default(0),
    // CONTRACT.md §18. ever_wrong and bonus_date come from the tablet (merged in push.ts).
    everWrong: boolean("ever_wrong").notNull().default(false),
    bonusDate: date("bonus_date", { mode: "string" }), // "YYYY-MM-DD": the day of the bonus card answer
    // Only the server writes these: review.manage RETIRE, and the variant cron (review/variants.ts).
    retiredByParent: boolean("retired_by_parent").notNull().default(false),
    variantGenAt: ts("variant_gen_at"),
    variantGenFails: integer("variant_gen_fails").notNull().default(0),
    createdOrder: bigint("created_order", { mode: "number" }).notNull(),
    srcInstall: text("src_install"), // null until the tablet sends a schedule update
    srcSeq: bigint("src_seq", { mode: "number" }),
    updatedAt: ts("updated_at").notNull().defaultNow(),
  },
  (t) => [index("review_items_lesson_idx").on(t.lessonId), index("review_items_profile_idx").on(t.profileId)],
);

/**
 * Variants of a review item (CONTRACT.md §18). Server-only: the cron makes them, the parent approves
 * them on the web. The tablet gets only READY variants (change feed, pull restore and bootstrap).
 */
export const reviewVariants = pgTable(
  "review_variants",
  {
    id: text("id").primaryKey(),
    itemId: text("item_id").notNull(), // review_items.id (the root). No foreign key, like other references.
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    lessonId: text("lesson_id").notNull(),
    position: integer("position").notNull(), // 1, 2, 3, ... in creation order
    question: text("question").notNull(),
    answer: text("answer").notNull(),
    hint: text("hint").notNull(),
    criteria: text("criteria").notNull(),
    expression: text("expression").notNull().default(""), // math only; "" = not checked by code
    status: text("status").notNull(), // READY | PENDING | REJECTED
    createdAt: ts("created_at").notNull().defaultNow(),
    decidedAt: ts("decided_at"),
    decidedBy: text("decided_by"), // "web" (variant.decide)
  },
  (t) => [index("review_variants_item_idx").on(t.itemId)],
);

/** Tablet table `review_sessions`. */
export const reviewSessions = pgTable(
  "review_sessions",
  {
    id: text("id").primaryKey(),
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    startedAt: ts("started_at").notNull(),
    completedAt: ts("completed_at"),
    ...source,
  },
  (t) => [index("review_sessions_profile_idx").on(t.profileId, t.startedAt)],
);

/** Tablet table `review_attempts`. */
export const reviewAttempts = pgTable(
  "review_attempts",
  {
    id: text("id").primaryKey(),
    sessionId: text("session_id").notNull(),
    itemId: text("item_id").notNull(),
    answer: text("answer").notNull(),
    source: text("source").notNull(), // AnswerSource
    verdict: text("verdict"), // Verdict | null
    note: text("note").notNull(),
    at: ts("at").notNull(),
    // CONTRACT.md §18: the variant the card showed, null = the root question.
    variantId: text("variant_id"),
    ...source,
  },
  (t) => [index("review_attempts_session_idx").on(t.sessionId), index("review_attempts_item_idx").on(t.itemId)],
);

/** New tablet table `app_events`: crashes, network errors and other app errors. */
export const appEvents = pgTable(
  "app_events",
  {
    id: text("id").primaryKey(),
    profileId: text("profile_id"),
    kind: text("kind").notNull(), // CRASH | NETWORK | PHOTO_SAVE | AI_CLIENT | OTHER
    detail: text("detail").notNull(), // no child text, no secrets (CONTRACT.md)
    appVersion: text("app_version").notNull(),
    at: ts("at").notNull(),
    ...source,
  },
  (t) => [index("app_events_at_idx").on(t.at)],
);

// ---------------------------------------------------------------------------------------------
// Server-only tables
// ---------------------------------------------------------------------------------------------

/** One row per tablet build token. Only the SHA-256 of the token is stored. */
export const devices = pgTable("devices", {
  id: uuid("id").primaryKey().defaultRandom(),
  name: text("name").notNull(),
  tokenHash: text("token_hash").notNull().unique(), // hex SHA-256
  createdAt: ts("created_at").notNull().defaultNow(),
  lastSeenAt: ts("last_seen_at"),
  lastSyncAt: ts("last_sync_at"),
  revokedAt: ts("revoked_at"),
});

/** Web login sessions. The cookie holds a random id; the table holds only its SHA-256. */
export const webSessions = pgTable("web_sessions", {
  idHash: text("id_hash").primaryKey(),
  email: text("email").notNull(),
  createdAt: ts("created_at").notNull().defaultNow(),
  expiresAt: ts("expires_at").notNull(),
  lastSeenAt: ts("last_seen_at").notNull().defaultNow(),
  role: text("role").notNull().default("owner"), // "owner" (Google) | "bot" (Grok Bot, CONTRACT.md §21)
});

/**
 * Every Claude call, keyed by the tablet's taskId (or "web:<decisionId>" for a web regrade).
 * ok = null while the call runs. result keeps the parsed answer so a retry with the same taskId
 * gets it without a second (billed) call. error_code has only our code, never child text.
 */
export const aiCalls = pgTable(
  "ai_calls",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    taskId: text("task_id").notNull(),
    deviceId: uuid("device_id"),
    kind: text("kind").notNull(), // READ | READ_SINGLE | GRADE | EXTRACT_LESSON | GRADE_REVIEW | SIMILAR_ITEM
    promptVersion: text("prompt_version").notNull(), // for example "read_v1"
    model: text("model").notNull(),
    inputTokens: integer("input_tokens").notNull().default(0),
    outputTokens: integer("output_tokens").notNull().default(0),
    costMicroUsd: bigint("cost_micro_usd", { mode: "number" }).notNull().default(0),
    durationMs: integer("duration_ms"),
    ok: boolean("ok"),
    errorCode: text("error_code"),
    result: jsonb("result"),
    createdAt: ts("created_at").notNull().defaultNow(),
    finishedAt: ts("finished_at"),
  },
  (t) => [uniqueIndex("ai_calls_task_idx").on(t.taskId), index("ai_calls_created_idx").on(t.createdAt)],
);

/** Daily AI call counter for the budget guard. day = Vietnam date. */
export const aiBudgetDaily = pgTable("ai_budget_daily", {
  day: date("day", { mode: "string" }).primaryKey(),
  calls: integer("calls").notNull(),
});

/** Telegram messages. One row per (kind, target), so each event sends at most one message. */
export const notifications = pgTable(
  "notifications",
  {
    id: bigserial("id", { mode: "number" }).primaryKey(),
    // HELP | LESSON_REVIEW | LESSON_UNREAD | REWARD_USED (target = grant id) | VARIANT_REVIEW
    // | REVIEW_FLAG (target = flag id) | REVIEW_STALE (target = lesson id)
    kind: text("kind").notNull(),
    targetId: text("target_id").notNull(),
    text: text("text").notNull(),
    createdAt: ts("created_at").notNull().defaultNow(),
    sentAt: ts("sent_at"),
    attempts: integer("attempts").notNull().default(0),
    lastError: text("last_error"),
  },
  (t) => [uniqueIndex("notifications_target_idx").on(t.kind, t.targetId)],
);

/**
 * The latest AI extraction of a lesson (grounded, items with server ids). Written by the
 * extract-lesson task; a re-read replaces the row. Used as the proposal list when the lesson
 * arrives as PENDING_REVIEW, and shown on the web "Duyệt bài" page.
 */
export const lessonDrafts = pgTable("lesson_drafts", {
  lessonId: text("lesson_id").primaryKey(),
  imageQuality: text("image_quality").notNull(),
  subject: text("subject").notNull(),
  title: text("title").notNull(),
  sourceText: text("source_text").notNull(),
  items: jsonb("items").notNull(), // DraftItem[] (CONTRACT.md)
  taskId: text("task_id").notNull(),
  extractedAt: ts("extracted_at").notNull().defaultNow(),
});

/**
 * Every applied decision, in order. The tablet pulls rows with seq > its cursor.
 * decision_id is unique, so a retried decision is found and answered the same way.
 * source = "web" or the device id that made the decision; pull skips the caller's own rows.
 */
export const changeFeed = pgTable(
  "change_feed",
  {
    seq: bigserial("seq", { mode: "number" }).primaryKey(),
    decisionId: uuid("decision_id").notNull(),
    // LESSON_DECIDED | HELP_RESOLVED | PROFILE_UPDATED | PROFILE_LOOK_SET | PIN_SET | REWARD_EARNED | REWARD_USED
    // | REVIEW_ITEM_MANAGED | REVIEW_VARIANTS_CHANGED
    kind: text("kind").notNull(),
    targetId: text("target_id").notNull(),
    // "web", a device id, or "server" (REWARD_EARNED: made by the server after a push)
    source: text("source").notNull(),
    payload: jsonb("payload").notNull(),
    createdAt: ts("created_at").notNull().defaultNow(),
  },
  (t) => [uniqueIndex("change_feed_decision_idx").on(t.decisionId)],
);

// ---------------------------------------------------------------------------------------------
// Rewards (CONTRACT.md §15). Server-only: the parent edits rewards on the web, the server makes
// the grants, and the tablet gets a copy of the grants through change_feed and bootstrap.
// ---------------------------------------------------------------------------------------------

/** A reward the parent made on the web for one child. Never deleted: archived_at hides it. */
export const rewards = pgTable(
  "rewards",
  {
    id: uuid("id").primaryKey(), // made by the browser, so a retried create is safe
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    emoji: text("emoji").notNull(),
    title: text("title").notNull(),
    streakDays: integer("streak_days").notNull(),
    createdAt: ts("created_at").notNull(),
    updatedAt: ts("updated_at").notNull(),
    archivedAt: ts("archived_at"),
  },
  (t) => [index("rewards_profile_idx").on(t.profileId)],
);

/**
 * One earned reward. At most one per (reward, streak run): the unique index makes a second grant
 * for the same run impossible, even when two pushes run at the same time.
 * emoji/title/streak_days are a copy from the moment the child earned it.
 */
export const rewardGrants = pgTable(
  "reward_grants",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    rewardId: uuid("reward_id").notNull().references(() => rewards.id, { onDelete: "cascade" }),
    profileId: text("profile_id").notNull().references(() => profiles.id, { onDelete: "cascade" }),
    runStart: date("run_start", { mode: "string" }).notNull(), // first done day of the streak run (Vietnam date)
    earnedOn: date("earned_on", { mode: "string" }).notNull(), // the day the run reached streak_days
    emoji: text("emoji").notNull(),
    title: text("title").notNull(),
    streakDays: integer("streak_days").notNull(),
    earnedAt: ts("earned_at").notNull(),
    usedAt: ts("used_at"),
    usedBy: text("used_by"), // device id of the reward.use decision
    decisionId: uuid("decision_id"), // the reward.use decision
  },
  (t) => [
    uniqueIndex("reward_grants_run_idx").on(t.rewardId, t.runStart),
    index("reward_grants_profile_idx").on(t.profileId, t.earnedAt),
  ],
);

// ---------------------------------------------------------------------------------------------
// Grok Bot (CONTRACT.md §21). Server-only.
// ---------------------------------------------------------------------------------------------

/** One item that the bot changed before its approve. null = added (before) or removed (after). */
export type BotItemChangeRow = { before: Record<string, unknown> | null; after: Record<string, unknown> | null };

/**
 * What Grok Bot did. One row per decision (unique decision_id), so a replayed decision adds no second row.
 * FLAG rows use the flag id as decision_id.
 */
export const botActions = pgTable(
  "bot_actions",
  {
    id: text("id").primaryKey(),
    kind: text("kind").notNull(), // LESSON_APPROVE | LESSON_REJECT | VARIANT_APPROVE | VARIANT_REJECT | FLAG
    lessonId: text("lesson_id").notNull(),
    targetId: text("target_id").notNull(), // lesson id or variant id
    decisionId: text("decision_id").notNull(),
    editedCount: integer("edited_count").notNull().default(0),
    changes: jsonb("changes").$type<BotItemChangeRow[]>(), // edited items only (LESSON_APPROVE)
    createdAt: ts("created_at").notNull().defaultNow(),
  },
  (t) => [index("bot_actions_lesson_idx").on(t.lessonId), uniqueIndex("bot_actions_decision_idx").on(t.decisionId)],
);

/**
 * "Cần anh/chị xem" flags on a lesson or a review variant. At most one open flag per target.
 * The note is shown on the web only, never in Telegram (it may quote a question).
 */
export const reviewFlags = pgTable(
  "review_flags",
  {
    id: text("id").primaryKey(),
    targetKind: text("target_kind").notNull(), // LESSON | VARIANT
    targetId: text("target_id").notNull(),
    lessonId: text("lesson_id").notNull(),
    category: text("category").notNull(), // FlagCategory (web-api.ts)
    note: text("note").notNull(),
    createdBy: text("created_by").notNull(), // "web" | "web-bot"
    createdAt: ts("created_at").notNull().defaultNow(),
    resolvedAt: ts("resolved_at"),
    resolvedBy: text("resolved_by"), // the source of the decision that closed it
  },
  (t) => [
    uniqueIndex("review_flags_open_idx").on(t.targetKind, t.targetId).where(sql`resolved_at IS NULL`),
    index("review_flags_lesson_idx").on(t.lessonId),
  ],
);
