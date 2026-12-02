// OWNER: server-sync. One zod schema per pushed table (CONTRACT.md §6).
// - Input: the Room row as SQLite stores it. Keys are the Room column names (camelCase).
//   Values: epoch millis INTEGER, booleans 0/1, enums TEXT, `*Json` columns are JSON text,
//   `dueDate` = epoch day, plus `_rowid`.
// - Output: the values for the Postgres row, with the Drizzle property names of schema.ts
//   (Date for timestamptz, "YYYY-MM-DD" for date, boolean, parsed JSON for jsonb).
// - Columns the server does not keep (photos.path, help_requests.notifyResult, ...) are dropped:
//   z.object() strips unknown keys.
import { z } from "zod";
import {
  AnswerSource,
  AppEventKind,
  AttemptSource,
  HelpReason,
  HelpStatus,
  LessonStatus,
  MathItem,
  Outcome,
  PhotoKind,
  QuestionStatus,
  QuestionType,
  ReviewOrigin,
  type SyncTableName,
  Subject,
  Verdict,
} from "../../shared/api";

// ---------- Value helpers ----------

/** Postgres text and jsonb cannot hold the NUL character. Such a row would fail the whole push. */
const noNul = (s: string) => !s.includes("\u0000");
const text = z.string().refine(noNul, "NUL character");
const id = text.min(1).max(64);
/** Postgres `integer` range. */
const int32 = z.number().int().min(-2_147_483_648).max(2_147_483_647);
/** Epoch millis that make a valid Date. */
const millisNumber = z.number().int().min(0).max(8_640_000_000_000_000);
const millis = millisNumber.transform((ms) => new Date(ms));
const millisOrNull = millisNumber.nullable().transform((ms) => (ms === null ? null : new Date(ms)));
/** SQLite boolean. */
const bool01 = z.union([z.literal(0), z.literal(1)]).transform((v) => v === 1);
const bool01OrNull = z
  .union([z.literal(0), z.literal(1), z.null()])
  .transform((v) => (v === null ? null : v === 1));
/** LocalDate.toEpochDay() → "YYYY-MM-DD". Range: year 1970 to 9999. */
const epochDayOrNull = z
  .number()
  .int()
  .min(0)
  .max(2_932_896)
  .nullable()
  .transform((d) => (d === null ? null : new Date(d * 86_400_000).toISOString().slice(0, 10)));

/** A `*Json` column: JSON text that must parse and match [inner]. */
function jsonText<T extends z.ZodType>(inner: T) {
  return z
    .string()
    .transform((value, ctx) => {
      try {
        const parsed: unknown = JSON.parse(value);
        // jsonb cannot store \u0000 inside strings either.
        if (JSON.stringify(parsed).includes("\\u0000")) throw new Error("nul");
        return parsed;
      } catch {
        ctx.addIssue({ code: "custom", message: "bad JSON text" });
        return z.NEVER;
      }
    })
    .pipe(inner);
}
const stringList = z.array(z.string());

// ---------- One schema per table ----------

export const ROW_SCHEMAS = {
  // Room v9 also pushes animal + color (CONTRACT.md §20). They are dropped here: row sync only inserts
  // new profiles (look null), and only the profile.look decision sets the look.
  profiles: z.object({ id, nickname: text, grade: int32 }),

  check_sessions: z.object({ id, profileId: id, startedAt: millis, completedAt: millisOrNull }),

  review_sessions: z.object({ id, profileId: id, startedAt: millis, completedAt: millisOrNull }),

  lessons: z.object({
    id,
    profileId: id,
    subject: Subject,
    title: text,
    sourceText: text,
    status: LessonStatus,
    extracted: bool01,
    createdAt: millis,
    submittedAt: millisOrNull,
    reviewedAt: millisOrNull,
  }),

  app_events: z.object({
    id,
    profileId: id.nullable(),
    kind: AppEventKind,
    detail: text,
    appVersion: text,
    at: millis,
  }),

  photos: z.object({ id, sessionId: id, kind: PhotoKind }),

  questions: z.object({
    id,
    sessionId: id,
    questionIndex: int32,
    label: text,
    type: QuestionType,
    taskText: text,
    passageText: text,
    readAnswer: text,
    mathJson: jsonText(MathItem),
    unsureJson: jsonText(stringList),
    confirmedAnswer: text.nullable(),
    confirmedMathJson: jsonText(MathItem).nullable(),
    readFixedByKid: bool01,
    status: QuestionStatus,
    outcome: Outcome.nullable(),
    helpLevel: int32,
    hintsJson: jsonText(stringList),
    messageForKid: text,
    wrongAttempts: int32,
  }),

  lesson_pages: z.object({ id, lessonId: id, _rowid: z.number().int().min(0).max(Number.MAX_SAFE_INTEGER) }),

  // The schedule is always there. The app since the v1-adopt fix also sends the other columns (the
  // whole row). An older app sent only the schedule, so the other columns are optional.
  // fullReviewItem() tells the two shapes apart.
  review_items: z.object({
    id,
    box: int32,
    dueDate: epochDayOrNull,
    lastResultCorrect: bool01OrNull,
    retired: bool01.optional(),
    skippedRevision: z.number().int().min(0).max(2_147_483_647).optional(),
    lessonId: id.optional(),
    position: int32.optional(),
    question: text.optional(),
    answer: text.optional(),
    hint: text.optional(),
    criteria: text.optional(),
    sourceQuote: text.optional(),
    origin: ReviewOrigin.optional(),
    createdOrder: z.number().int().optional(),
    // Room v6 (CONTRACT.md §16). An app before v6 has no such column. fullReviewItem() does not need it.
    similarOf: id.nullable().optional(),
    // Room v8 (CONTRACT.md §18). Optional: an older app has no such columns. retiredByParent is read and
    // ignored: only the server writes retired_by_parent.
    everWrong: bool01.optional(),
    bonusDate: epochDayOrNull.optional(),
    retiredByParent: bool01.optional(),
  }),

  attempts: z.object({
    id,
    questionId: id,
    answer: text,
    source: AttemptSource,
    correct: bool01OrNull,
    at: millis,
  }),

  review_attempts: z.object({
    id,
    sessionId: id,
    itemId: id,
    answer: text,
    source: AnswerSource,
    verdict: Verdict.nullable(),
    note: text,
    at: millis,
    // Room v8 (CONTRACT.md §18): the variant the card showed. Optional: an older app has no such column.
    variantId: id.nullable().optional(),
  }),

  help_requests: z.object({
    id,
    profileId: id,
    sessionId: id.nullable(),
    questionId: id.nullable(),
    reason: HelpReason,
    status: HelpStatus,
    createdAt: millis,
    seenByKid: bool01,
    // Read only for a v1 row that arrives already RESOLVED (push.ts upsertHelp). The tablet always
    // sends them; optional so a row without them is still valid.
    resolvedAt: millisOrNull.optional(),
    parentNote: text.optional(),
    // REVIEW_EXPLAIN only (Room v6, CONTRACT.md §16). Optional: an app before v6 has no such columns.
    reviewItemId: id.nullable().optional(),
    reviewSessionId: id.nullable().optional(),
    // Room v8 (CONTRACT.md §18). Optional, like reviewItemId.
    reviewVariantId: id.nullable().optional(),
  }),
} satisfies Record<SyncTableName, z.ZodType>;

export type RowOf<T extends SyncTableName> = z.output<(typeof ROW_SCHEMAS)[T]>;

/** Upsert order (CONTRACT.md §6). Deletes run after all upserts, in the reverse order. */
export const PUSH_ORDER: readonly SyncTableName[] = [
  "profiles",
  "check_sessions",
  "review_sessions",
  "lessons",
  "app_events",
  "photos",
  "questions",
  "lesson_pages",
  "review_items",
  "attempts",
  "review_attempts",
  "help_requests",
];

/** Tables where a delete from the tablet is applied. Deletes of the other tables are acked and ignored. */
export const DELETABLE: ReadonlySet<SyncTableName> = new Set([
  "check_sessions",
  "review_sessions",
  "photos",
  "questions",
  "attempts",
  "review_attempts",
  "app_events",
]);

/** Tables with a foreign key to profiles (a row for an unknown profile would fail the transaction). */
export const HAS_PROFILE_FK: ReadonlySet<SyncTableName> = new Set([
  "check_sessions",
  "review_sessions",
  "lessons",
  "help_requests",
]);

// ---------- Room row → Postgres values ----------

/** questions: the `*Json` columns go to the jsonb columns with the schema.ts names. */
export function questionValues(r: RowOf<"questions">) {
  return {
    id: r.id,
    sessionId: r.sessionId,
    questionIndex: r.questionIndex,
    label: r.label,
    type: r.type,
    taskText: r.taskText,
    passageText: r.passageText,
    readAnswer: r.readAnswer,
    math: r.mathJson,
    unsure: r.unsureJson,
    confirmedAnswer: r.confirmedAnswer,
    confirmedMath: r.confirmedMathJson,
    readFixedByKid: r.readFixedByKid,
    status: r.status,
    outcome: r.outcome,
    helpLevel: r.helpLevel,
    hints: r.hintsJson,
    messageForKid: r.messageForKid,
    wrongAttempts: r.wrongAttempts,
  };
}

type ReviewItemRow = RowOf<"review_items">;

/**
 * A review_items row with every column (the whole Room row).
 * New columns stay optional for whole rows from older tablets.
 */
type OptionalReviewFields = "similarOf" | "retired" | "skippedRevision" | "everWrong" | "bonusDate" | "retiredByParent";
export type FullReviewItem = Required<Omit<ReviewItemRow, OptionalReviewFields>> &
  Pick<ReviewItemRow, OptionalReviewFields>;

/**
 * review_items: the whole row, or null for the old schedule-only shape (an older app, or a row
 * with a missing column). Only a whole row can be adopted as v1 data (push.ts adoptV1Items).
 */
export function fullReviewItem(r: RowOf<"review_items">): FullReviewItem | null {
  const { lessonId, position, question, answer, hint, criteria, sourceQuote, origin, createdOrder } = r;
  if (
    lessonId === undefined ||
    position === undefined ||
    question === undefined ||
    answer === undefined ||
    hint === undefined ||
    criteria === undefined ||
    sourceQuote === undefined ||
    origin === undefined ||
    createdOrder === undefined
  ) {
    return null;
  }
  return { ...r, lessonId, position, question, answer, hint, criteria, sourceQuote, origin, createdOrder };
}
