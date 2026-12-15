// The API contract (zod), shared by the Worker and the web dashboard. The Kotlin DTOs on the
// tablet must match these shapes exactly (field names, enum values, nullability).
// Read server/CONTRACT.md for the rules. Change this file only on purpose, with the integrator.

import { z } from "zod";

// ---------------------------------------------------------------------------------------------
// Errors
// ---------------------------------------------------------------------------------------------

export const ERROR_CODES = [
  "UNAUTHENTICATED",
  "DEVICE_REVOKED",
  "FORBIDDEN",
  "INVALID_BODY",
  "NOT_FOUND",
  "PHOTO_MISSING",
  "ALREADY_DECIDED",
  "TASK_RUNNING",
  "BUDGET_EXCEEDED",
  "AI_RATE_LIMITED",
  "AI_BUSY",
  "AI_REFUSED",
  "AI_TRUNCATED",
  "AI_BAD_RESPONSE",
  "INTERNAL",
  // Web only (Grok Bot, CONTRACT.md §21). The tablet never gets these, so the Kotlin list does not need them.
  "RATE_LIMITED",
  "TOO_MANY_EDITS",
  "ALREADY_FLAGGED",
  "NOT_PENDING",
] as const;
export const ErrorCode = z.enum(ERROR_CODES);
export type ErrorCode = z.infer<typeof ErrorCode>;

/** Every non-2xx answer. Extra fields are allowed (for example `winner` on ALREADY_DECIDED). */
export const ErrorBody = z.looseObject({ code: ErrorCode, message: z.string() });
export type ErrorBody = z.infer<typeof ErrorBody>;

// ---------------------------------------------------------------------------------------------
// Enums (same names and values as the Kotlin enums)
// ---------------------------------------------------------------------------------------------

export const ImageQuality = z.enum(["CLEAR", "BLURRY", "UNREADABLE"]);
export const QuestionType = z.enum(["ARITHMETIC", "FILL_BLANK", "COMPARE", "WORD_PROBLEM", "READING", "OTHER"]);
export const MathBlank = z.enum(["LEFT", "OP", "RIGHT", "RESULT", "NONE"]);
export const Verdict = z.enum(["CORRECT", "INCORRECT", "CANNOT_GRADE"]);
export const Subject = z.enum([
  "TIENG_VIET",
  "TOAN",
  "TU_NHIEN_XA_HOI",
  "KHOA_HOC",
  "LICH_SU_DIA_LI",
  "DAO_DUC",
  "TIENG_ANH",
  "KHAC",
]);
/** SIMILAR: made by the AI from another item on the web ("Tạo câu tương tự", CONTRACT.md §16). */
export const ReviewOrigin = z.enum(["BOOK", "GENERATED", "PARENT", "SIMILAR"]);
export const QuestionStatus = z.enum(["READ", "CONFIRMED", "CORRECT", "INCORRECT", "NEEDS_HELP"]);
export const Outcome = z.enum(["FIRST_TRY", "AFTER_HINT", "AFTER_GUIDANCE", "BY_PARENT"]);
/** REVIEW_EXPLAIN: the child tapped "Nhờ anh/chị giải thích" in a review session (CONTRACT.md §16). */
export const HelpReason = z.enum(["CANNOT_GRADE", "TOO_MANY_TRIES", "KID_ASKED", "UNREADABLE", "REVIEW_EXPLAIN"]);
export const HelpStatus = z.enum(["OPEN", "RESOLVED"]);
export const LessonStatus = z.enum(["DRAFT", "PENDING_REVIEW", "READY", "REJECTED"]);
export const PhotoKind = z.enum(["TASK", "ANSWER", "FIX"]);
export const AttemptSource = z.enum(["PHOTO", "KEYPAD"]);
/** CHOICE: the child tapped one option of a `{chon:...}` English card (CONTRACT.md §19). */
export const AnswerSource = z.enum(["VOICE", "TYPED", "DONT_KNOW", "CHOICE"]);
export const AppEventKind = z.enum(["CRASH", "NETWORK", "PHOTO_SAVE", "AI_CLIENT", "OTHER"]);
/** The child's friend: one of the 12 Vietnamese zodiac animals (CAT, not rabbit). CONTRACT.md §20. */
export const Animal = z.enum(["RAT", "OX", "TIGER", "CAT", "DRAGON", "SNAKE", "HORSE", "GOAT", "MONKEY", "ROOSTER", "DOG", "PIG"]);
export type Animal = z.infer<typeof Animal>;
/** The child's color (CONTRACT.md §20). */
export const KidColor = z.enum(["BLUE", "GREEN", "ORANGE", "PINK", "PURPLE", "YELLOW"]);
export type KidColor = z.infer<typeof KidColor>;
/** REVIEW_VARIANTS: made by the Worker cron, never by the tablet (CONTRACT.md §18). */
export const AiKind = z.enum([
  "READ",
  "READ_SINGLE",
  "GRADE",
  "EXTRACT_LESSON",
  "GRADE_REVIEW",
  "SIMILAR_ITEM",
  "GENERATE_REVIEW_ITEMS",
  "REVIEW_VARIANTS",
]);

// ---------------------------------------------------------------------------------------------
// AI results (identical to the Kotlin data classes in core/ai/Schemas.kt and LessonSchemas.kt)
// ---------------------------------------------------------------------------------------------

export const MathItem = z.object({
  left: z.string(),
  op: z.string(),
  right: z.string(),
  result: z.string(),
  blank: MathBlank,
});
export type MathItem = z.infer<typeof MathItem>;

export const ReadQuestion = z.object({
  label: z.string(),
  type: QuestionType,
  taskText: z.string(),
  answerLines: z.array(z.string()),
  math: MathItem,
  unsure: z.array(z.string()),
});

export const ReadResult = z.object({
  imageQuality: ImageQuality,
  passageText: z.string(),
  questions: z.array(ReadQuestion),
});
export type ReadResult = z.infer<typeof ReadResult>;

export const GradeResult = z.object({
  verdict: Verdict,
  messageForKid: z.string(),
  hints: z.array(z.string()),
  cannotGradeReason: z.string(),
});
export type GradeResult = z.infer<typeof GradeResult>;

/** What Claude returns for one lesson item (no id). */
export const ExtractedItem = z.object({
  question: z.string(),
  answer: z.string(),
  hint: z.string(),
  criteria: z.string(),
  sourceQuote: z.string(),
  origin: z.enum(["BOOK", "GENERATED"]),
});
export type ExtractedItem = z.infer<typeof ExtractedItem>;

/** Claude's raw lesson answer, before grounding. */
export const LessonExtractRaw = z.object({
  imageQuality: ImageQuality,
  subject: Subject,
  title: z.string(),
  sourceText: z.string(),
  items: z.array(ExtractedItem),
});
export type LessonExtractRaw = z.infer<typeof LessonExtractRaw>;

/** A grounded item with a server-made id (UUID). Stored in lesson_drafts and sent to the tablet. */
export const DraftItem = ExtractedItem.extend({ id: z.string() });
export type DraftItem = z.infer<typeof DraftItem>;

/** What /ai/extract-lesson answers: grounded (max 8 items), every item has an id. */
export const LessonExtract = LessonExtractRaw.extend({ items: z.array(DraftItem) });
export type LessonExtract = z.infer<typeof LessonExtract>;

export const ReviewGrade = z.object({
  verdict: Verdict,
  messageForKid: z.string(),
  cannotGradeReason: z.string(),
});
export type ReviewGrade = z.infer<typeof ReviewGrade>;

/**
 * What Claude returns for "Tạo câu tương tự" (prompt similar_item_v1, CONTRACT.md §16): one new item.
 * The web copies sourceQuote from the item it was made from.
 */
export const SimilarItem = z.object({
  question: z.string(),
  answer: z.string(),
  hint: z.string(),
  criteria: z.string(),
});
export type SimilarItem = z.infer<typeof SimilarItem>;

// ---------------------------------------------------------------------------------------------
// /api/device/ai/* requests and the answer envelope
// ---------------------------------------------------------------------------------------------

const TaskId = z.uuid();
const PhotoId = z.string().min(1).max(64);
const Grade = z.number().int().min(1).max(5);

export const ReadRequest = z.object({
  taskId: TaskId,
  taskPhotoIds: z.array(PhotoId).max(8),
  answerPhotoIds: z.array(PhotoId).min(1).max(8),
  grade: Grade,
});
export const ReadSingleRequest = z.object({
  taskId: TaskId,
  photoId: PhotoId,
  label: z.string(),
  type: QuestionType,
  taskText: z.string(),
  grade: Grade,
});
export const GradeRequest = z.object({
  taskId: TaskId,
  grade: Grade,
  type: QuestionType,
  taskText: z.string(),
  passageText: z.string(),
  answer: z.string(),
});
export const ExtractLessonRequest = z.object({
  taskId: TaskId,
  lessonId: z.string().min(1).max(64),
  photoIds: z.array(PhotoId).min(1).max(4),
  grade: Grade,
});
export const GradeReviewRequest = z.object({
  taskId: TaskId,
  grade: Grade,
  subject: Subject,
  lessonTitle: z.string(),
  lessonText: z.string(),
  question: z.string(),
  expectedAnswer: z.string(),
  criteria: z.string(),
  sourceQuote: z.string(),
  answer: z.string(),
  /**
   * true for an item with origin SIMILAR: the server uses prompt grade_review_similar_v1 (the numbers or
   * the wording can differ from the lesson text). Missing = false (an older app).
   */
  similar: z.boolean().optional(),
  /**
   * How the child gave the answer. grade_review_en_v1 uses it: spelling counts only for TYPED.
   * Missing = an older app (the prompt then says "không rõ").
   */
  answerSource: z.enum(["VOICE", "TYPED"]).optional(),
});

export const AiUsage = z.object({
  inputTokens: z.number().int(),
  outputTokens: z.number().int(),
  costMicroUsd: z.number().int(),
  durationMs: z.number().int(),
  model: z.string(),
});
export type AiUsage = z.infer<typeof AiUsage>;

/**
 * Body of a 200 answer from /api/device/ai/*. It may start with spaces (keep-alive, one every
 * 20 s while Claude works). `{ ok: false }` carries an AI error code that happened after the 200.
 */
export const aiEnvelope = <T extends z.ZodType>(result: T) =>
  z.discriminatedUnion("ok", [
    z.object({ ok: z.literal(true), result, usage: AiUsage }),
    z.object({ ok: z.literal(false), code: ErrorCode, message: z.string() }),
  ]);

// ---------------------------------------------------------------------------------------------
// Decisions (POST /api/device/decisions, and the same functions behind the web routes)
// ---------------------------------------------------------------------------------------------

/**
 * The final item list of an approval. id = the DraftItem id when the item came from the AI, else omitted.
 * The web also sends a new id (UUID) for a PARENT item that a SIMILAR item points to.
 */
export const DecisionItem = z.object({
  id: z.string().optional(),
  question: z.string().min(1),
  answer: z.string().min(1),
  hint: z.string(),
  criteria: z.string(),
  sourceQuote: z.string(),
  origin: ReviewOrigin,
  /**
   * SIMILAR items only: the `id` of another item in the same list (the item it was made from).
   * The server stores the final id of that item (CONTRACT.md §16). Ignored for other origins.
   */
  similarOf: z.string().min(1).max(64).optional(),
});
export type DecisionItem = z.infer<typeof DecisionItem>;

const DecisionId = z.uuid();

export const Decision = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("lesson.approve"),
    decisionId: DecisionId,
    lessonId: z.string(),
    title: z.string(),
    subject: Subject,
    items: z.array(DecisionItem).min(1).max(30),
  }),
  z.object({ kind: z.literal("lesson.reject"), decisionId: DecisionId, lessonId: z.string() }),
  z.object({ kind: z.literal("help.correct"), decisionId: DecisionId, helpId: z.string() }),
  z.object({ kind: z.literal("help.wrong"), decisionId: DecisionId, helpId: z.string(), note: z.string().max(500) }),
  z.object({
    kind: z.literal("help.regrade"),
    decisionId: DecisionId,
    helpId: z.string(),
    answer: z.string().min(1).max(500),
  }),
  /** A request with no question (page-level): close it with a note. */
  z.object({ kind: z.literal("help.resolve_page"), decisionId: DecisionId, helpId: z.string(), note: z.string().max(500) }),
  /**
   * Web only: close a REVIEW_EXPLAIN request (CONTRACT.md §16). WRITTEN = the note is the explanation
   * for the child (not empty after trim). IN_PERSON = the parent explained face to face; the note is ignored
   * and stored as "".
   */
  z.object({
    kind: z.literal("help.explain"),
    decisionId: DecisionId,
    helpId: z.string(),
    mode: z.enum(["WRITTEN", "IN_PERSON"]),
    note: z.string().max(1000),
  }),
  z.object({
    kind: z.literal("profile.update"),
    decisionId: DecisionId,
    profileId: z.string(),
    nickname: z.string().min(1).max(20),
    grade: Grade,
  }),
  /**
   * Tablet only (CONTRACT.md §20): the child picks a friend and a color. Last one wins.
   * A separate kind, so a nickname edit on the web and the child's choice never reset each other.
   */
  z.object({
    kind: z.literal("profile.look"),
    decisionId: DecisionId,
    profileId: z.string(),
    animal: Animal,
    color: KidColor,
  }),
  /** Web only. Same algorithm as PinHasher.kt: PBKDF2WithHmacSHA256, 16-byte salt, 32-byte key. */
  z.object({
    kind: z.literal("pin.set"),
    decisionId: DecisionId,
    salt: z.base64(),
    hash: z.base64(),
    iterations: z.number().int().min(100_000).max(1_000_000),
  }),
  /** Tablet only: the child uses an earned reward (CONTRACT.md §15). First use wins. */
  z.object({ kind: z.literal("reward.use"), decisionId: DecisionId, grantId: z.uuid() }),
  z.object({
    kind: z.literal("review.manage"),
    decisionId: DecisionId,
    lessonId: z.string(),
    itemId: z.string(),
    action: z.enum(["SKIP_NEXT", "RETIRE"]),
  }),
  /**
   * Web only (CONTRACT.md §18): approve or reject a PENDING variant. A variant that is not PENDING
   * any more changes nothing (applied = false).
   */
  z.object({
    kind: z.literal("variant.decide"),
    decisionId: DecisionId,
    variantId: z.string(),
    action: z.enum(["APPROVE", "REJECT"]),
  }),
]);
export type Decision = z.infer<typeof Decision>;

/**
 * The fields of a tablet question that a help decision changes (port of ParentViewModel.graded /
 * markCorrect / onMarkWrong). Missing confirmedAnswer/confirmedMath = keep the tablet's value.
 */
export const QuestionPatch = z.object({
  status: z.enum(["CORRECT", "INCORRECT"]),
  outcome: Outcome.nullable(),
  confirmedAnswer: z.string().optional(),
  confirmedMath: MathItem.optional(),
  messageForKid: z.string(),
  hints: z.array(z.string()),
});
export type QuestionPatch = z.infer<typeof QuestionPatch>;

export const ReviewQueueState = z.object({
  itemId: z.string(),
  retired: z.boolean(),
  skipRevision: z.number().int().nonnegative(),
  skippedRevision: z.number().int().nonnegative(),
  /** true = retired from the web (review.manage RETIRE): never a bonus card (CONTRACT.md §18). Missing = false. */
  retiredByParent: z.boolean().optional(),
});
export type ReviewQueueState = z.infer<typeof ReviewQueueState>;

/** A review item as the tablet stores it after approval (ids from the server). */
export const ReviewItemDto = z.object({
  id: z.string(),
  lessonId: z.string(),
  profileId: z.string(),
  position: z.number().int(),
  question: z.string(),
  answer: z.string(),
  hint: z.string(),
  criteria: z.string(),
  sourceQuote: z.string(),
  origin: ReviewOrigin,
  box: z.number().int(),
  /** Vietnam date as epoch day (same as the Room column), null = not scheduled. */
  dueDate: z.number().int().nullable(),
  lastResultCorrect: z.boolean().nullable(),
  createdOrder: z.number().int(),
  /**
   * SIMILAR items: the id of the item it was made from (an item of the same lesson), else null.
   * Missing in change_feed rows written before §16: read it as null.
   */
  similarOf: z.string().nullable().optional(),
  queue: ReviewQueueState.optional(),
  /** CONTRACT.md §18: the child got this item wrong at least once. Missing = false. */
  everWrong: z.boolean().optional(),
  /** CONTRACT.md §18: the Vietnam date (epoch day) of the bonus card answer, null = never a bonus card. */
  bonusDate: z.number().int().nullable().optional(),
});
export type ReviewItemDto = z.infer<typeof ReviewItemDto>;

/**
 * A READY variant of a review item (CONTRACT.md §18). Only READY variants reach the tablet.
 * position = 1, 2, 3, ... in creation order.
 */
export const ReviewVariantDto = z.object({
  id: z.string(),
  itemId: z.string(),
  position: z.number().int(),
  question: z.string(),
  answer: z.string(),
  hint: z.string(),
  criteria: z.string(),
});
export type ReviewVariantDto = z.infer<typeof ReviewVariantDto>;

/**
 * An earned reward as the tablet stores it (CONTRACT.md §15). emoji/title/streakDays are a copy
 * from the moment the child earned it: a later edit on the web does not change them.
 */
export const RewardGrantDto = z.object({
  grantId: z.string(),
  profileId: z.string(),
  emoji: z.string(),
  title: z.string(),
  streakDays: z.number().int(),
  /** Vietnam date as epoch day: the day the streak run reached streakDays. */
  earnedOn: z.number().int(),
  /** epoch millis: when the server made the grant. */
  earnedAt: z.number().int(),
  /** epoch millis, null = not used yet. */
  usedAt: z.number().int().nullable(),
});
export type RewardGrantDto = z.infer<typeof RewardGrantDto>;

/** One applied decision, as stored in change_feed.payload and sent in pull / decision answers. */
export const Change = z.discriminatedUnion("kind", [
  z.object({
    kind: z.literal("LESSON_DECIDED"),
    lessonId: z.string(),
    status: z.enum(["READY", "REJECTED"]),
    title: z.string(),
    subject: Subject,
    /** epoch millis */
    reviewedAt: z.number().int(),
    /** Empty when REJECTED. */
    items: z.array(ReviewItemDto),
  }),
  z.object({
    kind: z.literal("HELP_RESOLVED"),
    helpId: z.string(),
    questionId: z.string().nullable(),
    note: z.string(),
    /** epoch millis */
    resolvedAt: z.number().int(),
    /** null for a page-level request (no question) and for a REVIEW_EXPLAIN request. */
    questionPatch: QuestionPatch.nullable(),
  }),
  z.object({ kind: z.literal("PROFILE_UPDATED"), profileId: z.string(), nickname: z.string(), grade: Grade }),
  /** The child picked a friend and a color (the profile.look decision, CONTRACT.md §20). */
  z.object({ kind: z.literal("PROFILE_LOOK_SET"), profileId: z.string(), animal: Animal, color: KidColor }),
  /** salt/hash are removed from the feed after the tablet pulled past it (they become null). */
  z.object({
    kind: z.literal("PIN_SET"),
    salt: z.string().nullable(),
    hash: z.string().nullable(),
    iterations: z.number().int(),
  }),
  /** The server made a grant after a push (source "server"). Same fields as RewardGrantDto, no usedAt. */
  RewardGrantDto.omit({ usedAt: true }).extend({ kind: z.literal("REWARD_EARNED") }),
  /** The child used a reward (the reward.use decision). */
  z.object({
    kind: z.literal("REWARD_USED"),
    grantId: z.string(),
    /** epoch millis */
    usedAt: z.number().int(),
  }),
  z.object({ kind: z.literal("REVIEW_ITEM_MANAGED"), queue: ReviewQueueState }),
  /**
   * The READY variants of one item changed (CONTRACT.md §18). variants = all READY variants of the item,
   * by position: the tablet replaces its list. Pull sends it only with `variants=1|restore`.
   */
  z.object({ kind: z.literal("REVIEW_VARIANTS_CHANGED"), itemId: z.string(), variants: z.array(ReviewVariantDto) }),
]);
export type Change = z.infer<typeof Change>;

export const ChangeEntry = z.object({
  seq: z.number().int(),
  decisionId: z.uuid(),
  change: Change,
});
export type ChangeEntry = z.infer<typeof ChangeEntry>;

/** 200 answer of POST /api/device/decisions (and web decision routes). */
export const DecisionAnswer = z.object({
  /**
   * false = nothing changed, no change_feed row. Only for:
   * - help.regrade when the AI still cannot grade: the request stays OPEN.
   * - review.manage when the item is already retired, or a skip is already pending (CONTRACT.md §17).
   * - variant.decide when the variant is not PENDING any more (CONTRACT.md §18).
   */
  applied: z.boolean(),
  /** The applied change (null when applied = false). */
  change: ChangeEntry.nullable(),
  /** For help.regrade with applied = false: the text to show (cannotGradeReason or a fixed message). */
  message: z.string().nullable(),
});
export type DecisionAnswer = z.infer<typeof DecisionAnswer>;

/** 409 ALREADY_DECIDED body: the error envelope plus the decision that won. */
export const AlreadyDecidedBody = z.object({
  code: z.literal("ALREADY_DECIDED"),
  message: z.string(),
  winner: ChangeEntry,
});

// ---------------------------------------------------------------------------------------------
// Sync: push, pull, bootstrap
// ---------------------------------------------------------------------------------------------

/** Tablet tables that are pushed. Column names in `row` are the Room column names (camelCase). */
export const SyncTableName = z.enum([
  "profiles",
  "check_sessions",
  "photos",
  "questions",
  "attempts",
  "help_requests",
  "lessons",
  "lesson_pages",
  "review_items",
  "review_sessions",
  "review_attempts",
  "app_events",
]);
export type SyncTableName = z.infer<typeof SyncTableName>;

/**
 * One outbox entry. op "U" = upsert (row is the full SQLite row: values exactly as stored,
 * INTEGER/TEXT/null, plus `_rowid`), op "D" = delete (row = null).
 * review_items rows are the whole row too. An older app sent only id + box + dueDate + lastResultCorrect
 * (+ `_rowid`); the server still accepts that shape (CONTRACT.md §6).
 */
export const PushRow = z.object({
  table: SyncTableName,
  id: z.string().min(1).max(64),
  op: z.enum(["U", "D"]),
  seq: z.number().int().nonnegative(),
  row: z.record(z.string(), z.union([z.string(), z.number(), z.null()])).nullable(),
});
export type PushRow = z.infer<typeof PushRow>;

export const PushRequest = z.object({
  installId: z.uuid(),
  appVersion: z.string().max(40),
  rows: z.array(PushRow).max(100),
});
export type PushRequest = z.infer<typeof PushRequest>;

/** Rows the server stored or safely ignored (same as "do not send again"). Keys: `${table}:${id}:${seq}`. */
export const PushAnswer = z.object({ acked: z.array(z.string()) });
export type PushAnswer = z.infer<typeof PushAnswer>;

export const PullAnswer = z.object({
  changes: z.array(ChangeEntry),
  /** Save this as the new cursor (the highest seq the server looked at). */
  cursor: z.number().int(),
  /** One-time snapshot for tablets upgrading from a version that did not receive queue changes. */
  reviewQueue: z.array(ReviewQueueState).optional(),
  /** `variants=restore` only: all READY variants of READY lessons (CONTRACT.md §18). */
  reviewVariants: z.array(ReviewVariantDto).optional(),
});
export type PullAnswer = z.infer<typeof PullAnswer>;

/**
 * A profile in the bootstrap answer. animal and color are both null (no friend yet) or both set
 * (CONTRACT.md §20).
 */
export const BootstrapProfile = z.object({
  id: z.string(),
  nickname: z.string(),
  grade: Grade,
  /** Missing from an older server: read it as null. */
  animal: Animal.nullable().default(null),
  color: KidColor.nullable().default(null),
});
export type BootstrapProfile = z.infer<typeof BootstrapProfile>;

export const BootstrapAnswer = z.object({
  profiles: z.array(BootstrapProfile),
  /** READY lessons only. */
  lessons: z.array(
    z.object({
      id: z.string(),
      profileId: z.string(),
      subject: Subject,
      title: z.string(),
      sourceText: z.string(),
      extracted: z.boolean(),
      createdAt: z.number().int(),
      submittedAt: z.number().int().nullable(),
      reviewedAt: z.number().int().nullable(),
    }),
  ),
  items: z.array(ReviewItemDto),
  /** Every reward grant (used and not used), so a new install keeps them. */
  grants: z.array(RewardGrantDto),
  /** The latest change_feed seq. The tablet saves it as its pull cursor. */
  cursor: z.number().int(),
  /** All READY variants of READY lessons (CONTRACT.md §18). Missing from an older server. */
  reviewVariants: z.array(ReviewVariantDto).optional(),
});
export type BootstrapAnswer = z.infer<typeof BootstrapAnswer>;

/** P1 only, removed in P2: the tablet asks the Worker to send a Telegram message. */
export const NotifyRequest = z.object({
  kind: z.enum(["HELP", "LESSON_REVIEW", "LESSON_UNREAD"]),
  targetId: z.string(),
  text: z.string().max(1000),
});
