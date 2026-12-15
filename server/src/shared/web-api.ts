// The web dashboard API (/api/web/*), shared by the Worker (server-core, server-sync) and the
// React app (web). Times are ISO 8601 strings; days are Vietnam dates "YYYY-MM-DD".
// Change this file only on purpose, with the integrator.

import { z } from "zod";
import {
  Animal,
  AnswerSource,
  AppEventKind,
  AttemptSource,
  DecisionItem,
  DraftItem,
  HelpReason,
  HelpStatus,
  ImageQuality,
  KidColor,
  LessonStatus,
  MathItem,
  Outcome,
  PhotoKind,
  QuestionPatch,
  QuestionStatus,
  QuestionType,
  ReviewItemDto,
  ReviewOrigin,
  SimilarItem,
  Subject,
  Verdict,
} from "./api";

const Iso = z.string(); // ISO 8601 time
const Day = z.string(); // "YYYY-MM-DD", Vietnam date
const DecisionId = z.uuid();

// ---------- Auth (server-core): /api/web/auth/* (no session needed) ----------

/** GET /api/web/auth/config — public, for the Google button. */
export const AuthConfig = z.object({ googleClientId: z.string() });
/** POST /api/web/auth/google — body: the Google ID token from Google Identity Services. */
export const GoogleLoginRequest = z.object({ credential: z.string().min(10) });
/** "owner" = the Google login. "bot" = Grok Bot (email + password, CONTRACT.md §21). */
export const WebRole = z.enum(["owner", "bot"]);
export type WebRole = z.infer<typeof WebRole>;
/**
 * GET /api/web/auth/me (200 when logged in, 401 otherwise) and the answer of POST /google and POST /password.
 * role is missing from an older server: read it as "owner".
 */
export const Me = z.object({ email: z.string(), role: WebRole.optional() });
/**
 * POST /api/web/auth/password — Grok Bot sign-in (CONTRACT.md §21). → Me.
 * 401 UNAUTHENTICATED (wrong email or password) · 429 RATE_LIMITED (locked 15 min) · 404 when the bot is off.
 */
export const PasswordLoginRequest = z.object({ email: z.string().trim().min(3).max(200), password: z.string().min(1).max(200) });
// POST /api/web/auth/logout → 204

// ---------- Overview (server-sync): GET /api/web/overview ----------

export const KidCard = z.object({
  profileId: z.string(),
  nickname: z.string(),
  grade: z.number().int(),
  /**
   * The child's friend and color, picked on the tablet (CONTRACT.md §20). Both null = no friend yet.
   * Missing (an older answer) = null.
   */
  animal: Animal.nullable().default(null),
  color: KidColor.nullable().default(null),
  streakDays: z.number().int(),
  doneToday: z.boolean(),
  lastSessionAt: Iso.nullable(),
  pendingLessons: z.number().int(),
  openHelp: z.number().int(),
});
export const DeviceInfo = z.object({
  id: z.string(),
  name: z.string(),
  createdAt: Iso,
  lastSeenAt: Iso.nullable(),
  lastSyncAt: Iso.nullable(),
  revokedAt: Iso.nullable(),
});
export const Overview = z.object({ kids: z.array(KidCard), devices: z.array(DeviceInfo) });
export type Overview = z.infer<typeof Overview>;

// ---------- History (server-sync) ----------

/** GET /api/web/kids/:profileId/sessions?before=<iso>&limit=20 — newest first, both kinds mixed. */
export const SessionSummary = z.object({
  kind: z.enum(["CHECK", "REVIEW"]),
  id: z.string(),
  startedAt: Iso,
  completedAt: Iso.nullable(),
  total: z.number().int(),
  firstTry: z.number().int(),
  afterHelp: z.number().int(),
  /** Check: needs parent (NEEDS_HELP or BY_PARENT). Review: shown answer or not graded. */
  notRight: z.number().int(),
});
export const SessionList = z.object({ sessions: z.array(SessionSummary), nextBefore: Iso.nullable() });

/** GET /api/web/kids/:profileId/review-queue — all active new or due items in tablet order. */
export const KidReviewQueueItem = ReviewItemDto.pick({
  id: true,
  lessonId: true,
  question: true,
  queue: true,
}).extend({
  lessonTitle: z.string(),
  subject: Subject,
  /** Position in the next session, or null when waiting or skipped. */
  nextPosition: z.number().int().positive().nullable(),
  /** true = a bonus card ("Câu ôn thêm", CONTRACT.md §18): a retired item that the child once got wrong. Missing = false. */
  bonus: z.boolean().optional(),
});
/** Lessons of the child with variants that wait for the parent ("Chờ duyệt", CONTRACT.md §18). */
export const PendingVariantLesson = z.object({
  lessonId: z.string(),
  lessonTitle: z.string(),
  subject: Subject,
  count: z.number().int().positive(),
});
export const KidReviewQueue = z.object({
  items: z.array(KidReviewQueueItem),
  /** Missing from an older server: read it as []. */
  pendingVariants: z.array(PendingVariantLesson).optional(),
});
export type KidReviewQueue = z.infer<typeof KidReviewQueue>;

export const PhotoRef = z.object({
  id: z.string(),
  kind: PhotoKind,
  /** /api/web/photos/:id (same origin, cookie). 404 after 90 days: show "Ảnh đã hết hạn". */
  url: z.string(),
});

export const AttemptView = z.object({
  id: z.string(),
  answer: z.string(),
  source: AttemptSource,
  correct: z.boolean().nullable(),
  at: Iso,
});

export const HelpResult = z.object({
  helpId: z.string(),
  reason: HelpReason,
  status: HelpStatus,
  verdict: z.enum(["CORRECT", "INCORRECT"]).nullable(),
  note: z.string().nullable(),
  decidedBy: z.string().nullable(), // "web" or a device name
  resolvedAt: Iso.nullable(),
});

export const QuestionView = z.object({
  id: z.string(),
  index: z.number().int(),
  label: z.string(),
  type: QuestionType,
  taskText: z.string(),
  passageText: z.string(),
  readAnswer: z.string(),
  confirmedAnswer: z.string().nullable(),
  math: MathItem,
  confirmedMath: MathItem.nullable(),
  readFixedByKid: z.boolean(),
  status: QuestionStatus,
  outcome: Outcome.nullable(),
  helpLevel: z.number().int(),
  hints: z.array(z.string()),
  messageForKid: z.string(),
  wrongAttempts: z.number().int(),
  attempts: z.array(AttemptView),
  help: HelpResult.nullable(),
});

/** GET /api/web/check-sessions/:id */
export const CheckSessionDetail = z.object({
  id: z.string(),
  profileId: z.string(),
  nickname: z.string(),
  startedAt: Iso,
  completedAt: Iso.nullable(),
  photos: z.array(PhotoRef),
  questions: z.array(QuestionView),
  /** Help requests of this session that have no question (page-level, for example UNREADABLE). */
  pageHelp: z.array(HelpResult),
});

/** GET /api/web/review-sessions/:id */
export const ReviewSessionDetail = z.object({
  id: z.string(),
  profileId: z.string(),
  nickname: z.string(),
  startedAt: Iso,
  completedAt: Iso.nullable(),
  attempts: z.array(
    z.object({
      id: z.string(),
      itemId: z.string(),
      lessonTitle: z.string().nullable(),
      question: z.string().nullable(), // null when the item is unknown on the server
      expectedAnswer: z.string().nullable(),
      answer: z.string(),
      source: AnswerSource,
      verdict: Verdict.nullable(),
      note: z.string(),
      at: Iso,
    }),
  ),
});

// ---------- Stats (server-sync): GET /api/web/kids/:profileId/stats?weeks=8 ----------

export const Stats = z.object({
  streakDays: z.number().int(),
  /** One row per (week, subject). week = Monday "YYYY-MM-DD". Final result: help decision first. */
  weekly: z.array(
    z.object({
      week: Day,
      subject: Subject,
      firstTry: z.number().int(),
      afterHelp: z.number().int(),
      byParent: z.number().int(),
      wrong: z.number().int(),
    }),
  ),
  /** Check homework: wrong rate per question type. */
  weakTypes: z.array(z.object({ type: QuestionType, total: z.number().int(), wrong: z.number().int() })),
  /** Review: wrong rate per lesson. */
  weakLessons: z.array(
    z.object({ lessonId: z.string(), title: z.string(), subject: Subject, total: z.number().int(), wrong: z.number().int() }),
  ),
  /** At most 5 questions with the most wrong attempts. */
  topWrong: z.array(
    z.object({ kind: z.enum(["CHECK", "REVIEW"]), text: z.string(), wrongAttempts: z.number().int(), lastAt: Iso }),
  ),
  reliability: z.object({
    questions: z.number().int(),
    readFixedByKid: z.number().int(),
    cannotGrade: z.number().int(),
    unreadable: z.number().int(),
  }),
  /** Minutes per day = completedAt − startedAt of finished sessions, each session at most 60. */
  studyMinutesDaily: z.array(z.object({ day: Day, minutes: z.number().int() })),
});
export type Stats = z.infer<typeof Stats>;

// ---------- App-wide numbers (server-sync) ----------

/** GET /api/web/ai-usage?days=30 — AI calls are not per child. */
export const AiUsageReport = z.object({
  daily: z.array(
    z.object({ day: Day, calls: z.number().int(), errors: z.number().int(), costMicroUsd: z.number().int() }),
  ),
  monthCostMicroUsd: z.number().int(),
  limits: z.object({ dailyCalls: z.number().int(), monthlyUsd: z.number() }),
  errorsByCode: z.array(z.object({ code: z.string(), count: z.number().int() })),
});

/** GET /api/web/app-events?limit=100 — crashes and other app errors, newest first. */
export const AppEventList = z.object({
  events: z.array(
    z.object({
      id: z.string(),
      profileId: z.string().nullable(),
      kind: AppEventKind,
      detail: z.string(),
      appVersion: z.string(),
      at: Iso,
    }),
  ),
});

// ---------- Lessons (server-sync) ----------

/** Why Grok Bot (or the owner) asks the owner to look at a lesson or a variant (CONTRACT.md §21). */
export const FlagCategory = z.enum(["OFFENSIVE", "ABSURD", "UNETHICAL", "ILLEGAL", "UNSURE", "TOO_MANY_EDITS"]);
export type FlagCategory = z.infer<typeof FlagCategory>;
/** POST /api/web/lessons/:id/flag and POST /api/web/review-variants/:id/flag → 201 OpenFlag, or 409 ALREADY_FLAGGED / NOT_PENDING. */
export const WebFlagRequest = z.object({ category: FlagCategory, note: z.string().trim().min(1).max(500) });
/** An open flag ("Cần anh/chị xem"). The note is shown on the web only, never in Telegram. */
export const OpenFlag = z.object({ id: z.string(), category: FlagCategory, note: z.string(), createdAt: Iso });
export type OpenFlag = z.infer<typeof OpenFlag>;
/** One item that Grok Bot changed before it approved a lesson. null = added (before) or removed (after). */
export const BotItemChange = z.object({ before: DraftItem.nullable(), after: DecisionItem.nullable() });
export type BotItemChange = z.infer<typeof BotItemChange>;

/** GET /api/web/lessons?status=PENDING_REVIEW (default) | READY | REJECTED */
export const LessonSummary = z.object({
  id: z.string(),
  profileId: z.string(),
  nickname: z.string(),
  subject: Subject,
  title: z.string(),
  status: LessonStatus,
  extracted: z.boolean(),
  submittedAt: Iso.nullable(),
  pageCount: z.number().int(),
  itemCount: z.number().int(),
  /** "web", "Grok Bot" or a device name. null while PENDING_REVIEW. Missing from an older server. */
  decidedBy: z.string().nullable().optional(),
  /** Items Grok Bot changed before its approve (0 when it changed nothing or did not decide). */
  botEditCount: z.number().int().optional(),
  /** The open "Cần anh/chị xem" flag on the lesson or one of its PENDING variants. */
  openFlag: OpenFlag.nullable().optional(),
});
export const LessonList = z.object({ lessons: z.array(LessonSummary) });

export const ReviewVariantStatus = z.enum(["READY", "PENDING", "REJECTED"]);

/** A variant of a review item as the web shows it (CONTRACT.md §18). Every status. */
export const WebReviewVariant = z.object({
  id: z.string(),
  itemId: z.string(),
  position: z.number().int(),
  question: z.string(),
  answer: z.string(),
  hint: z.string(),
  criteria: z.string(),
  status: ReviewVariantStatus,
  createdAt: Iso,
  decidedAt: Iso.nullable(),
  /** The open flag of this variant. Missing from an older server. */
  openFlag: OpenFlag.nullable().optional(),
});
export type WebReviewVariant = z.infer<typeof WebReviewVariant>;

/** GET /api/web/lessons/:id */
export const LessonDetail = z.object({
  lesson: LessonSummary.extend({ sourceText: z.string(), reviewedAt: Iso.nullable(), decidedBy: z.string().nullable() }),
  /** The items Grok Bot changed before its approve, with before/after. [] when none. Missing from an older server. */
  botChanges: z.array(BotItemChange).optional(),
  pages: z.array(z.object({ id: z.string(), url: z.string() })),
  /** The AI proposals (PENDING_REVIEW). null when the lesson was sent unread. */
  draft: z.object({ imageQuality: ImageQuality, items: z.array(DraftItem) }).nullable(),
  /** Final items (READY). */
  items: z.array(ReviewItemDto),
  /** READY lessons: the variants of every item, by item and position. Missing from an older server: []. */
  variants: z.array(WebReviewVariant).optional(),
});

/** POST /api/web/lessons/:id/approve → DecisionAnswer, or 409 AlreadyDecidedBody */
export const WebApproveRequest = z.object({
  decisionId: DecisionId,
  title: z.string(),
  subject: Subject,
  items: z.array(DecisionItem).min(1).max(30),
});
/** POST /api/web/lessons/:id/reject → DecisionAnswer, or 409 */
export const WebRejectRequest = z.object({ decisionId: DecisionId });

/**
 * POST /api/web/lessons/:id/similar — "Tạo câu tương tự" (CONTRACT.md §16). Only for a PENDING_REVIEW lesson.
 * The browser makes taskId (one per click). The same taskId again answers the saved result (no second AI call).
 * 200 WebSimilarAnswer · 404 NOT_FOUND (unknown lesson) · 409 ALREADY_DECIDED (lesson not PENDING_REVIEW,
 * body without `winner`) · AI errors with their normal status (429 BUDGET_EXCEEDED, 503 AI_BUSY, ...).
 */
export const WebSimilarRequest = z.object({
  taskId: z.uuid(),
  /** The item on the screen (the parent's current text, trimmed). */
  item: z.object({
    question: z.string().min(1).max(1000),
    answer: z.string().min(1).max(1000),
    hint: z.string().max(1000),
    criteria: z.string().max(1000),
    sourceQuote: z.string().max(2000),
    origin: ReviewOrigin,
  }),
  /** The other questions on the screen (also earlier similar items), so the AI does not repeat one. */
  avoid: z.array(z.string().max(1000)).max(30),
});
export const WebSimilarAnswer = z.object({ item: SimilarItem });

export const MaxReviewPromptLength = 2000;
export const WebGenerateReviewRequest = z.object({
  taskId: z.uuid(),
  subject: Subject,
  prompt: z.string().trim().max(MaxReviewPromptLength),
  // Complete questions from the current editor, including unsaved edits.
  existingQuestions: z.array(z.string().trim().min(1).max(1000)).max(30),
  limit: z.number().int().min(1).max(8),
}).refine((body) => body.existingQuestions.length > 0 || body.prompt.length > 0, {
  message: "A prompt is required when there are no questions",
});
export const WebGenerateReviewAnswer = z.object({ items: z.array(SimilarItem).max(8) });
export const WebManageReviewRequest = z.object({
  decisionId: DecisionId,
  action: z.enum(["SKIP_NEXT", "RETIRE"]),
});
/** POST /api/web/review-variants/:id → DecisionAnswer (applied = false when the variant is not PENDING), or 404. */
export const WebVariantDecide = z.object({
  decisionId: DecisionId,
  action: z.enum(["APPROVE", "REJECT"]),
});

// ---------- Help requests (server-sync) ----------

/** GET /api/web/help?status=OPEN (default) | RESOLVED */
export const HelpSummary = z.object({
  id: z.string(),
  profileId: z.string(),
  nickname: z.string(),
  reason: HelpReason,
  status: HelpStatus,
  createdAt: Iso,
  questionLabel: z.string().nullable(),
  questionType: QuestionType.nullable(),
  /**
   * REVIEW_EXPLAIN only (else null): the review question and its lesson. question is null when the item is
   * unknown on the server.
   */
  review: z.object({ lessonTitle: z.string().nullable(), question: z.string().nullable() }).nullable(),
});
export const HelpList = z.object({ requests: z.array(HelpSummary) });

/** GET /api/web/help/:id */
export const HelpDetail = z.object({
  request: HelpSummary.extend({
    sessionId: z.string().nullable(),
    note: z.string().nullable(),
    verdict: z.enum(["CORRECT", "INCORRECT"]).nullable(),
    questionPatch: QuestionPatch.nullable(),
    decidedBy: z.string().nullable(),
    resolvedAt: Iso.nullable(),
  }),
  grade: z.number().int(),
  question: QuestionView.nullable(),
  photos: z.array(PhotoRef),
  /**
   * For math types: what the code says about the kid's answer, so the web can warn before "Đúng"
   * (same rule as ParentViewModel.onMarkCorrect). line = the math line as the tablet shows it.
   */
  mathCheck: z
    .object({ kind: z.enum(["CORRECT", "INCORRECT", "CANNOT_PARSE"]), expected: z.string().nullable(), line: z.string() })
    .nullable(),
  /**
   * REVIEW_EXPLAIN only (else null, CONTRACT.md §16): the review item and the child's answers to it in that
   * review session (oldest first). item is null when the item is unknown on the server.
   */
  review: z
    .object({
      reviewSessionId: z.string().nullable(),
      lessonId: z.string().nullable(),
      lessonTitle: z.string().nullable(),
      subject: Subject.nullable(),
      item: z
        .object({
          id: z.string(),
          question: z.string(),
          answer: z.string(),
          hint: z.string(),
          criteria: z.string(),
          sourceQuote: z.string(),
          origin: ReviewOrigin,
        })
        .nullable(),
      attempts: z.array(
        z.object({ answer: z.string(), source: AnswerSource, verdict: Verdict.nullable(), note: z.string(), at: Iso }),
      ),
      /**
       * CONTRACT.md §18: the variant the child saw (help_requests.review_variant_id). null = the root question,
       * or the variant is unknown on the server. Missing from an older server.
       */
      variant: z
        .object({ id: z.string(), question: z.string(), answer: z.string(), hint: z.string(), criteria: z.string() })
        .nullable()
        .optional(),
    })
    .nullable(),
});

/** POST /api/web/help/:id/correct | /wrong | /regrade | /resolve-page → DecisionAnswer, or 409. Not for REVIEW_EXPLAIN (404). */
export const WebHelpCorrect = z.object({ decisionId: DecisionId });
export const WebHelpWrong = z.object({ decisionId: DecisionId, note: z.string().max(500) });
export const WebHelpRegrade = z.object({ decisionId: DecisionId, answer: z.string().min(1).max(500) });
export const WebHelpResolvePage = z.object({ decisionId: DecisionId, note: z.string().max(500) });
/** POST /api/web/help/:id/explain → DecisionAnswer, or 409 (REVIEW_EXPLAIN requests only, CONTRACT.md §16). */
export const WebHelpExplain = z.object({
  decisionId: DecisionId,
  mode: z.enum(["WRITTEN", "IN_PERSON"]),
  note: z.string().max(1000),
});

// ---------- Settings (server-sync) ----------

/** GET /api/web/profiles */
export const ProfileList = z.object({
  profiles: z.array(
    z.object({
      id: z.string(),
      nickname: z.string(),
      grade: z.number().int(),
      /** CONTRACT.md §20: view only on the web. Both null = no friend yet. Missing = null. */
      animal: Animal.nullable().default(null),
      color: KidColor.nullable().default(null),
    }),
  ),
});
/** PATCH /api/web/profiles/:id → DecisionAnswer */
export const WebProfileUpdate = z.object({
  decisionId: DecisionId,
  nickname: z.string().min(1).max(20),
  grade: z.number().int().min(1).max(5),
});
/** PUT /api/web/pin → DecisionAnswer. The browser computes salt + hash (PinHasher.kt rules). */
export const WebPinSet = z.object({
  decisionId: DecisionId,
  salt: z.base64(),
  hash: z.base64(),
  iterations: z.number().int().min(100_000).max(1_000_000),
});
/** GET /api/web/devices → { devices: DeviceInfo[] }; POST /api/web/devices/:id/revoke → 204 */
export const DeviceList = z.object({ devices: z.array(DeviceInfo) });

// ---------- Rewards (CONTRACT.md §15) ----------

/** A reward the parent made for one child. Archived rewards are not listed. */
export const RewardDto = z.object({
  id: z.uuid(),
  profileId: z.string(),
  emoji: z.string(),
  title: z.string(),
  streakDays: z.number().int(),
  createdAt: Iso,
  updatedAt: Iso,
});
export type RewardDto = z.infer<typeof RewardDto>;

/** One earned reward. emoji/title/streakDays are a copy from the moment the child earned it. */
export const RewardGrantRow = z.object({
  id: z.uuid(),
  rewardId: z.uuid(),
  emoji: z.string(),
  title: z.string(),
  streakDays: z.number().int(),
  /** First done day of the streak run. */
  runStart: Day,
  /** The day the run reached streakDays. */
  earnedOn: Day,
  earnedAt: Iso,
  /** null = not used yet. */
  usedAt: Iso.nullable(),
});
export type RewardGrantRow = z.infer<typeof RewardGrantRow>;

/** GET /api/web/kids/:profileId/rewards — active rewards (oldest first) + every grant (newest first). */
export const KidRewards = z.object({ rewards: z.array(RewardDto), grants: z.array(RewardGrantRow) });
export type KidRewards = z.infer<typeof KidRewards>;

/**
 * POST /api/web/rewards → 200 RewardDto. The browser makes the id, so a retry with the same id
 * answers the saved row and makes no second reward. The server trims emoji and title.
 */
export const WebRewardCreate = z.object({
  id: z.uuid(),
  profileId: z.string().min(1),
  emoji: z.string().min(1).max(16),
  title: z.string().min(1).max(60),
  streakDays: z.number().int().min(1).max(100),
});
/** PATCH /api/web/rewards/:id → 200 RewardDto. Earned grants keep their old copy. */
export const WebRewardUpdate = WebRewardCreate.pick({ emoji: true, title: true, streakDays: true });
// DELETE /api/web/rewards/:id → 204. Sets archived_at: no new grants; earned grants stay usable.
