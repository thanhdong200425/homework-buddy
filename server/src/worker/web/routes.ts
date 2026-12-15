// OWNER: server-sync. Mounted at /api/web (session required): kids, history, stats, lessons, help,
// profiles, pin, devices, ai usage. Shapes: src/shared/web-api.ts. Auth (/auth/*) and GET /photos/:id
// belong to server-core. Every write is a decision: applyDecision with source "web", or "web-bot" for
// Grok Bot (CONTRACT.md §21). The bot may call only the routes in auth/middleware.ts BOT_ROUTES.
// The lesson generation routes save their AI calls and return proposals to the editor.
import { and, asc, count, desc, eq, gte, inArray, isNotNull, isNull, lte, or, sql, type SQL } from "drizzle-orm";
import { Hono, type Context } from "hono";
import { z } from "zod";
import { type Decision, type ReviewItemDto, Subject } from "../../shared/api";
import { BONUS_WINDOW_DAYS, previewReviewQueue } from "../../shared/review-preview";
import {
  type AppEventList,
  type CheckSessionDetail,
  type HelpDetail,
  type HelpList,
  type LessonDetail,
  type LessonList,
  type LessonSummary,
  type Overview,
  type PendingVariantLesson,
  type ProfileList,
  type ReviewSessionDetail,
  type SessionList,
  WebApproveRequest,
  WebGenerateReviewAnswer,
  WebGenerateReviewRequest,
  WebManageReviewRequest,
  WebHelpCorrect,
  WebHelpExplain,
  WebHelpRegrade,
  WebHelpResolvePage,
  WebHelpWrong,
  WebPinSet,
  WebProfileUpdate,
  WebRejectRequest,
  type WebSimilarAnswer,
  WebSimilarRequest,
  WebVariantDecide,
  type WebReviewVariant,
  type BotItemChange,
  type OpenFlag,
  WebFlagRequest,
} from "../../shared/web-api";
import { itemChanges, maxBotEdits, recordBotAction } from "../bot/edits";
import { createFlag, type FlagTarget, openFlagsByLesson, openVariantFlags } from "../bot/flags";
import { BOT_NAME, BOT_SOURCE, webSource } from "../bot/source";
import { runSimilarItem, runTask } from "../ai/tasks";
import { GENERATE_REVIEW_ITEMS_TASK } from "../ai/task-defs";
import { listDevices, revokeDevice } from "../auth/devices";
import type { Db } from "../db/client";
import {
  appEvents,
  attempts,
  botActions,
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
  reviewVariants,
} from "../db/schema";
import { answerDecision, normalizeDecision } from "../decisions";
import { kidLook } from "../profile-look";
import { depsOf } from "../deps";
import type { AppEnv } from "../env";
import { isReviewExplain } from "../help-kind";
import { fail } from "../http/errors";
import { aiUsage, doneDaysByProfile, kidStats, overviewRows, sessionSummaries, vnDay } from "../stats/queries";
import { currentStreak } from "../stats/streak";
import { epochDay } from "../sync/bootstrap";
import { readJson } from "../sync/routes";
import {
  draftItemsOf,
  type HelpWithName,
  helpResult,
  helpReviewOf,
  helpSummary,
  isoOrNull,
  mathCheckOf,
  patchOf,
  photoRefs,
  photoUrl,
  questionView,
} from "./views";

type Out<T extends z.ZodType> = z.infer<T>;

const MAX_BODY_BYTES = 64 * 1024;
/** Upper bound for list endpoints without paging (lessons, help): keeps the answer small. */
const LIST_CAP = 200;

const LessonStatusQuery = z.enum(["PENDING_REVIEW", "READY", "REJECTED"]);
const HelpStatusQuery = z.enum(["OPEN", "RESOLVED"]);

export const webRoutes = new Hono<AppEnv>();

// ---------------------------------------------------------------------------------------------
// Overview, history, stats
// ---------------------------------------------------------------------------------------------

webRoutes.get("/overview", async (c) => {
  const db = c.var.db;
  const [kids, doneDays, deviceList] = await Promise.all([overviewRows(db), doneDaysByProfile(db), listDevices(db)]);
  const today = vnDay(c.var.now());
  const answer: Out<typeof Overview> = {
    kids: kids.map((k) => {
      const days = doneDays.get(k.id) ?? new Set<string>();
      return {
        profileId: k.id,
        nickname: k.nickname,
        grade: k.grade,
        ...kidLook(k.animal, k.color),
        streakDays: currentStreak(days, today),
        doneToday: days.has(today),
        lastSessionAt: k.last_session_at,
        pendingLessons: k.pending_lessons,
        openHelp: k.open_help,
      };
    }),
    devices: deviceList,
  };
  return c.json(answer);
});

webRoutes.get("/kids/:profileId/sessions", async (c) => {
  const limit = intQuery(c, "limit", 20, 1, 100);
  const beforeRaw = c.req.query("before");
  const before = beforeRaw === undefined ? null : new Date(beforeRaw);
  if (limit === null || (before !== null && Number.isNaN(before.getTime()))) {
    return fail(c, "INVALID_BODY", "Bad before or limit");
  }
  const profileId = c.req.param("profileId");
  if (!(await profileExists(c.var.db, profileId))) return fail(c, "NOT_FOUND", "Unknown profile");
  const sessions = await sessionSummaries(c.var.db, profileId, before, limit);
  const last = sessions[sessions.length - 1];
  const answer: Out<typeof SessionList> = {
    sessions,
    // A full page may have more after it. The next page asks for sessions that started before this one.
    nextBefore: sessions.length === limit && last ? last.startedAt : null,
  };
  return c.json(answer);
});

webRoutes.get("/kids/:profileId/stats", async (c) => {
  const weeks = intQuery(c, "weeks", 8, 1, 52);
  if (weeks === null) return fail(c, "INVALID_BODY", "Bad weeks");
  const profileId = c.req.param("profileId");
  if (!(await profileExists(c.var.db, profileId))) return fail(c, "NOT_FOUND", "Unknown profile");
  return c.json(await kidStats(c.var.db, profileId, weeks, c.var.now()));
});

webRoutes.get("/kids/:profileId/review-queue", async (c) => {
  const db = c.var.db;
  const profileId = c.req.param("profileId");
  if (!(await profileExists(db, profileId))) return fail(c, "NOT_FOUND", "Unknown profile");
  const today = vnDay(c.var.now());
  const todayEpoch = epochDay(today);
  const oldestBonusDue = dayOf(todayEpoch - BONUS_WINDOW_DAYS);
  const readyVariant = sql`EXISTS (SELECT 1 FROM ${reviewVariants}
    WHERE ${reviewVariants.itemId} = ${reviewItems.id} AND ${reviewVariants.status} = 'READY')`;
  // An answer to this item today (Vietnam date). Such an item is never a bonus card (CONTRACT.md §18.1).
  const answeredItemToday = sql`EXISTS (SELECT 1 FROM ${reviewAttempts}
    WHERE ${reviewAttempts.itemId} = ${reviewItems.id}
    AND (${reviewAttempts.at} AT TIME ZONE 'Asia/Ho_Chi_Minh')::date = ${today}::date)`;
  const itemSelect = { item: reviewItems, lessonTitle: lessons.title, subject: lessons.subject };
  const [dueRows, bonusRows, answered, pending] = await Promise.all([
    db
      .select(itemSelect)
      .from(reviewItems)
      .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .where(and(
        eq(reviewItems.profileId, profileId),
        eq(lessons.status, "READY"),
        eq(reviewItems.retired, false),
        or(isNull(reviewItems.dueDate), lte(reviewItems.dueDate, today)),
      )),
    // Bonus candidates (CONTRACT.md §18). previewReviewQueue checks the same rules again.
    db
      .select(itemSelect)
      .from(reviewItems)
      .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .where(and(
        eq(reviewItems.profileId, profileId),
        eq(lessons.status, "READY"),
        eq(reviewItems.retired, true),
        eq(reviewItems.retiredByParent, false),
        eq(reviewItems.everWrong, true),
        isNull(reviewItems.bonusDate),
        isNotNull(reviewItems.dueDate),
        gte(reviewItems.dueDate, oldestBonusDue),
        readyVariant,
        sql`NOT ${answeredItemToday}`,
      )),
    // Distinct items with a review answer today (Vietnam date), like the tablet's slot rule.
    db
      .select({ n: sql<number>`count(DISTINCT ${reviewAttempts.itemId})::int` })
      .from(reviewAttempts)
      .innerJoin(reviewSessions, eq(reviewSessions.id, reviewAttempts.sessionId))
      .where(and(
        eq(reviewSessions.profileId, profileId),
        sql`(${reviewAttempts.at} AT TIME ZONE 'Asia/Ho_Chi_Minh')::date = ${today}::date`,
      )),
    // Lessons with variants that wait for the parent.
    db
      .select({ lessonId: lessons.id, lessonTitle: lessons.title, subject: lessons.subject, count: count() })
      .from(reviewVariants)
      .innerJoin(lessons, eq(lessons.id, reviewVariants.lessonId))
      .where(and(eq(reviewVariants.profileId, profileId), eq(reviewVariants.status, "PENDING"), eq(lessons.status, "READY")))
      .groupBy(lessons.id, lessons.title, lessons.subject)
      .orderBy(asc(lessons.title), asc(lessons.id)),
  ]);
  // reviewItemDto keeps the answer: previewReviewQueue needs it for the English order (CONTRACT.md §19)
  // and leaves it out of the web answer.
  const candidates = [
    ...dueRows.map((r) => ({ ...r, hasReadyVariant: false })),
    ...bonusRows.map((r) => ({ ...r, hasReadyVariant: true })),
  ].map(({ item, lessonTitle, subject, hasReadyVariant }) => ({
    ...reviewItemDto(item),
    lessonTitle,
    subject: subject as Out<typeof Subject>,
    hasReadyVariant,
    answeredToday: false, // the bonus query left out items with an answer today
  }));
  const preview = previewReviewQueue(candidates, todayEpoch, Number(answered[0]?.n ?? 0));
  const pendingVariants: Out<typeof PendingVariantLesson>[] = pending.map((p) => ({
    lessonId: p.lessonId,
    lessonTitle: p.lessonTitle,
    subject: p.subject as Out<typeof Subject>,
    count: Number(p.count),
  }));
  return c.json({ ...preview, pendingVariants });
});

webRoutes.get("/check-sessions/:id", async (c) => {
  const db = c.var.db;
  const id = c.req.param("id");
  const sessionQuestions = db.select({ id: questions.id }).from(questions).where(eq(questions.sessionId, id));
  const [sessionRows, photoRows, questionRows, attemptRows, helps] = await Promise.all([
    db
      .select({ s: checkSessions, nickname: profiles.nickname })
      .from(checkSessions)
      .innerJoin(profiles, eq(profiles.id, checkSessions.profileId))
      .where(eq(checkSessions.id, id)),
    db.select({ id: photos.id, kind: photos.kind, syncedAt: photos.syncedAt }).from(photos).where(eq(photos.sessionId, id)),
    db.select().from(questions).where(eq(questions.sessionId, id)).orderBy(asc(questions.questionIndex), asc(questions.id)),
    db
      .select({ a: attempts })
      .from(attempts)
      .innerJoin(questions, eq(questions.id, attempts.questionId))
      .where(eq(questions.sessionId, id))
      .orderBy(asc(attempts.at), asc(attempts.id)),
    helpRows(db, or(eq(helpRequests.sessionId, id), inArray(helpRequests.questionId, sessionQuestions)) as SQL),
  ]);
  const session = sessionRows[0];
  if (!session) return fail(c, "NOT_FOUND", "Unknown session");

  const questionIds = new Set(questionRows.map((q) => q.id));
  const latestHelp = new Map<string, HelpWithName>();
  const pageHelp: HelpWithName[] = [];
  for (const h of helps) {
    // helps are newest first, so the first one per question is the latest.
    if (h.questionId !== null && questionIds.has(h.questionId)) {
      if (!latestHelp.has(h.questionId)) latestHelp.set(h.questionId, h);
    } else {
      pageHelp.push(h);
    }
  }
  const attemptsOf = new Map<string, (typeof attemptRows)[number]["a"][]>();
  for (const { a } of attemptRows) attemptsOf.set(a.questionId, [...(attemptsOf.get(a.questionId) ?? []), a]);

  const answer: Out<typeof CheckSessionDetail> = {
    id: session.s.id,
    profileId: session.s.profileId,
    nickname: session.nickname,
    startedAt: session.s.startedAt.toISOString(),
    completedAt: isoOrNull(session.s.completedAt),
    photos: photoRefs(photoRows),
    questions: questionRows.map((q) => questionView(q, attemptsOf.get(q.id) ?? [], latestHelp.get(q.id) ?? null)),
    pageHelp: pageHelp.map(helpResult),
  };
  return c.json(answer);
});

webRoutes.get("/review-sessions/:id", async (c) => {
  const db = c.var.db;
  const id = c.req.param("id");
  const [sessionRows, rows] = await Promise.all([
    db
      .select({ s: reviewSessions, nickname: profiles.nickname })
      .from(reviewSessions)
      .innerJoin(profiles, eq(profiles.id, reviewSessions.profileId))
      .where(eq(reviewSessions.id, id)),
    db
      .select({
        ra: reviewAttempts,
        question: reviewItems.question,
        expected: reviewItems.answer,
        lessonTitle: lessons.title,
        // CONTRACT.md §18: the card showed a variant. Show what the child really saw.
        variantQuestion: reviewVariants.question,
        variantAnswer: reviewVariants.answer,
      })
      .from(reviewAttempts)
      .leftJoin(reviewItems, eq(reviewItems.id, reviewAttempts.itemId))
      .leftJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .leftJoin(reviewVariants, eq(reviewVariants.id, reviewAttempts.variantId))
      .where(eq(reviewAttempts.sessionId, id))
      .orderBy(asc(reviewAttempts.at), asc(reviewAttempts.id)),
  ]);
  const session = sessionRows[0];
  if (!session) return fail(c, "NOT_FOUND", "Unknown session");
  type Attempt = Out<typeof ReviewSessionDetail>["attempts"][number];
  const answer: Out<typeof ReviewSessionDetail> = {
    id: session.s.id,
    profileId: session.s.profileId,
    nickname: session.nickname,
    startedAt: session.s.startedAt.toISOString(),
    completedAt: isoOrNull(session.s.completedAt),
    attempts: rows.map((r) => ({
      id: r.ra.id,
      itemId: r.ra.itemId,
      lessonTitle: r.lessonTitle,
      question: r.variantQuestion ?? r.question,
      expectedAnswer: r.variantAnswer ?? r.expected,
      answer: r.ra.answer,
      source: r.ra.source as Attempt["source"],
      verdict: r.ra.verdict as Attempt["verdict"],
      note: r.ra.note,
      at: r.ra.at.toISOString(),
    })),
  };
  return c.json(answer);
});

webRoutes.get("/ai-usage", async (c) => {
  const days = intQuery(c, "days", 30, 1, 366);
  if (days === null) return fail(c, "INVALID_BODY", "Bad days");
  return c.json(await aiUsage(c.var.db, c.env, days, c.var.now()));
});

webRoutes.get("/app-events", async (c) => {
  const limit = intQuery(c, "limit", 100, 1, 500);
  if (limit === null) return fail(c, "INVALID_BODY", "Bad limit");
  const rows = await c.var.db.select().from(appEvents).orderBy(desc(appEvents.at), desc(appEvents.id)).limit(limit);
  type Event = Out<typeof AppEventList>["events"][number];
  const answer: Out<typeof AppEventList> = {
    events: rows.map((e) => ({
      id: e.id,
      profileId: e.profileId,
      kind: e.kind as Event["kind"],
      detail: e.detail,
      appVersion: e.appVersion,
      at: e.at.toISOString(),
    })),
  };
  return c.json(answer);
});

// ---------------------------------------------------------------------------------------------
// Lessons
// ---------------------------------------------------------------------------------------------

/** Lesson columns + nickname + counts. itemCount: final items when READY, else the AI proposals. */
function lessonSelect(db: Db) {
  return db
    .select({
      l: lessons,
      nickname: profiles.nickname,
      deviceName: devices.name,
      pageCount: sql<number>`(SELECT count(*) FROM ${lessonPages} WHERE ${lessonPages.lessonId} = ${lessons.id})::int`,
      itemCount: sql<number>`(CASE WHEN ${lessons.status} = 'READY'
        THEN (SELECT count(*) FROM ${reviewItems} WHERE ${reviewItems.lessonId} = ${lessons.id})
        ELSE COALESCE(jsonb_array_length(${lessonDrafts.items}), 0) END)::int`,
      // Items Grok Bot changed before its approve (§21). 0 when the bot did not approve.
      botEditCount: sql<number>`COALESCE((SELECT ${botActions.editedCount} FROM ${botActions}
        WHERE ${botActions.lessonId} = ${lessons.id} AND ${botActions.kind} = 'LESSON_APPROVE'
        ORDER BY ${botActions.createdAt} DESC LIMIT 1), 0)::int`,
    })
    .from(lessons)
    .innerJoin(profiles, eq(profiles.id, lessons.profileId))
    .leftJoin(lessonDrafts, eq(lessonDrafts.lessonId, lessons.id))
    .leftJoin(devices, sql`${devices.id}::text = ${lessons.decidedBy}`);
}

type LessonRow = Awaited<ReturnType<ReturnType<typeof lessonSelect>["where"]>>[number];

function lessonSummary(r: LessonRow, openFlag: OpenFlag | null): Out<typeof LessonSummary> {
  return {
    id: r.l.id,
    profileId: r.l.profileId,
    nickname: r.nickname,
    subject: r.l.subject as Out<typeof LessonSummary>["subject"],
    title: r.l.title,
    status: r.l.status as Out<typeof LessonSummary>["status"],
    extracted: r.l.extracted,
    submittedAt: isoOrNull(r.l.submittedAt),
    pageCount: Number(r.pageCount),
    itemCount: Number(r.itemCount),
    decidedBy: decidedName(r.l.decidedBy, r.deviceName),
    botEditCount: r.l.decidedBy === BOT_SOURCE ? Number(r.botEditCount) : 0,
    openFlag,
  };
}

webRoutes.get("/lessons", async (c) => {
  const status = LessonStatusQuery.safeParse(c.req.query("status") ?? "PENDING_REVIEW");
  if (!status.success) return fail(c, "INVALID_BODY", "Bad status");
  const rows = await lessonSelect(c.var.db)
    .where(eq(lessons.status, status.data))
    .orderBy(sql`${lessons.submittedAt} DESC NULLS LAST`, desc(lessons.createdAt), asc(lessons.id))
    .limit(LIST_CAP);
  const flags = await openFlagsByLesson(c.var.db, rows.map((r) => r.l.id));
  const answer: Out<typeof LessonList> = { lessons: rows.map((r) => lessonSummary(r, flags.get(r.l.id) ?? null)) };
  return c.json(answer);
});

webRoutes.get("/lessons/:id", async (c) => {
  const db = c.var.db;
  const id = c.req.param("id");
  const [rows, pageRows, draftRows, itemRows, variantRows, lessonFlags, variantFlags, actionRows] = await Promise.all([
    lessonSelect(db).where(eq(lessons.id, id)),
    db.select({ id: lessonPages.id }).from(lessonPages).where(eq(lessonPages.lessonId, id)).orderBy(asc(lessonPages.pageOrder), asc(lessonPages.id)),
    db.select().from(lessonDrafts).where(eq(lessonDrafts.lessonId, id)),
    db.select().from(reviewItems).where(eq(reviewItems.lessonId, id)).orderBy(asc(reviewItems.position), asc(reviewItems.id)),
    db.select().from(reviewVariants).where(eq(reviewVariants.lessonId, id))
      .orderBy(asc(reviewVariants.itemId), asc(reviewVariants.position), asc(reviewVariants.id)),
    openFlagsByLesson(db, [id]),
    openVariantFlags(db, id),
    db.select({ changes: botActions.changes }).from(botActions)
      .where(and(eq(botActions.lessonId, id), eq(botActions.kind, "LESSON_APPROVE")))
      .orderBy(desc(botActions.createdAt)).limit(1),
  ]);
  const row = rows[0];
  if (!row) return fail(c, "NOT_FOUND", "Unknown lesson");
  const draft = draftRows[0];
  type Detail = Out<typeof LessonDetail>;
  const answer: Detail = {
    lesson: {
      ...lessonSummary(row, lessonFlags.get(id) ?? null),
      sourceText: row.l.sourceText,
      reviewedAt: isoOrNull(row.l.reviewedAt),
      decidedBy: decidedName(row.l.decidedBy, row.deviceName),
    },
    // Before/after of the items Grok Bot changed, only while its approve is the decision.
    botChanges: row.l.status === "READY" && row.l.decidedBy === BOT_SOURCE
      ? ((actionRows[0]?.changes ?? []) as BotItemChange[])
      : [],
    pages: pageRows.map((p) => ({ id: p.id, url: photoUrl(p.id) })),
    // AI proposals only while the parent still has to decide, and only for a lesson the AI read.
    draft:
      row.l.status === "PENDING_REVIEW" && row.l.extracted && draft
        ? { imageQuality: draft.imageQuality as NonNullable<Detail["draft"]>["imageQuality"], items: draftItemsOf(draft.items) }
        : null,
    items: row.l.status === "READY" ? itemRows.map(reviewItemDto) : [],
    variants: row.l.status === "READY" ? variantRows.map((v) => webVariant(v, variantFlags.get(v.id) ?? null)) : [],
  };
  return c.json(answer);
});

/**
 * "Duyệt". For Grok Bot (§21): at most 1/3 of the draft items may be added, removed or changed,
 * else 422 TOO_MANY_EDITS and nothing changes. An applied bot approve saves a bot_actions row.
 */
webRoutes.post("/lessons/:id/approve", async (c) => {
  const body = await bodyOf(c, WebApproveRequest);
  if (!body) return fail(c, "INVALID_BODY", "Bad approve body");
  const lessonId = c.req.param("id");
  const decision = { kind: "lesson.approve" as const, lessonId, ...body };
  const source = webSource(c);
  if (source !== BOT_SOURCE) return answerDecision(c, decision, source);

  const normalized = normalizeDecision(decision);
  if (normalized === null || normalized.kind !== "lesson.approve") return fail(c, "INVALID_BODY", "Empty text after trim");
  const [lesson] = await c.var.db
    .select({ status: lessons.status, items: lessonDrafts.items })
    .from(lessons)
    .leftJoin(lessonDrafts, eq(lessonDrafts.lessonId, lessons.id))
    .where(eq(lessons.id, lessonId));
  const draft = draftItemsOf(lesson?.items ?? null);
  const changes = itemChanges(draft, normalized.items);
  // Only while the lesson waits: a decided lesson gets the normal answer (replay or 409).
  if (lesson?.status === "PENDING_REVIEW" && changes.length > maxBotEdits(draft.length)) {
    console.warn("bot_too_many_edits", lessonId, changes.length, draft.length);
    return fail(c, "TOO_MANY_EDITS", "Too many edited items. Flag this lesson instead.", {
      changed: changes.length,
      allowed: maxBotEdits(draft.length),
    });
  }
  return answerDecision(c, decision, source, () =>
    recordBotAction(c.var.db, { kind: "LESSON_APPROVE", lessonId, targetId: lessonId, decisionId: body.decisionId, changes, now: c.var.now() }),
  );
});

webRoutes.post("/lessons/:id/reject", async (c) => {
  const body = await bodyOf(c, WebRejectRequest);
  if (!body) return fail(c, "INVALID_BODY", "Bad reject body");
  const lessonId = c.req.param("id");
  const source = webSource(c);
  return answerDecision(c, { kind: "lesson.reject", lessonId, decisionId: body.decisionId }, source, async () => {
    if (source !== BOT_SOURCE) return;
    await recordBotAction(c.var.db, { kind: "LESSON_REJECT", lessonId, targetId: lessonId, decisionId: body.decisionId, now: c.var.now() });
  });
});

/** "Cần anh/chị xem" on a PENDING_REVIEW lesson (§21). 201 OpenFlag, 409 ALREADY_FLAGGED / NOT_PENDING. */
webRoutes.post("/lessons/:id/flag", (c) => flag(c, "LESSON", c.req.param("id")));

/**
 * "Tạo câu tương tự" (CONTRACT.md §16.3): one new item from one item of a PENDING_REVIEW lesson.
 * - Nothing is saved but the ai_calls row: the parent adds the item to the list and approves later.
 * - A plain JSON answer, no keep-alive stream: the browser waits (fetch has no read timeout).
 * - grade = the child's grade, lesson text = lessons.source_text.
 */
webRoutes.post("/lessons/:id/similar", async (c) => {
  const body = await bodyOf(c, WebSimilarRequest);
  if (!body) return fail(c, "INVALID_BODY", "Bad similar body");
  const item = {
    question: body.item.question.trim(),
    answer: body.item.answer.trim(),
    hint: body.item.hint.trim(),
    criteria: body.item.criteria.trim(),
    sourceQuote: body.item.sourceQuote.trim(),
  };
  // Like lesson.approve: an item without question or answer is not an item. No AI call for it.
  if (item.question === "" || item.answer === "") return fail(c, "INVALID_BODY", "Empty question or answer");
  const [lesson] = await c.var.db
    .select({ status: lessons.status, subject: lessons.subject, title: lessons.title, sourceText: lessons.sourceText, grade: profiles.grade })
    .from(lessons)
    .innerJoin(profiles, eq(profiles.id, lessons.profileId))
    .where(eq(lessons.id, c.req.param("id")));
  if (!lesson) return fail(c, "NOT_FOUND", "Unknown lesson");
  // No winner in the body: this is not a decision.
  if (lesson.status !== "PENDING_REVIEW") return fail(c, "ALREADY_DECIDED", "Lesson is not waiting for review");
  const subject = Subject.safeParse(lesson.subject);
  const out = await runSimilarItem(depsOf(c), {
    taskId: body.taskId,
    grade: lesson.grade,
    subject: subject.success ? subject.data : "KHAC",
    lessonTitle: lesson.title,
    lessonText: lesson.sourceText,
    item,
    avoid: body.avoid,
  });
  if (!out.ok) return fail(c, out.code, out.message);
  const answer: Out<typeof WebSimilarAnswer> = { item: out.result };
  return c.json(answer);
});

webRoutes.post("/lessons/:id/generate-review", async (c) => {
  const body = await bodyOf(c, WebGenerateReviewRequest);
  if (!body) return fail(c, "INVALID_BODY", "Bad review generation body");
  const id = c.req.param("id");
  const db = c.var.db;
  const [lesson] = await db
    .select({ status: lessons.status, grade: profiles.grade })
    .from(lessons)
    .innerJoin(profiles, eq(lessons.profileId, profiles.id))
    .where(eq(lessons.id, id));
  if (!lesson) return fail(c, "NOT_FOUND", "Unknown lesson");
  if (lesson.status !== "PENDING_REVIEW") return fail(c, "ALREADY_DECIDED", "Lesson is not waiting for review");

  const pages = body.existingQuestions.length > 0
    ? await db.select({ id: lessonPages.id }).from(lessonPages).where(eq(lessonPages.lessonId, id))
      .orderBy(asc(lessonPages.pageOrder), asc(lessonPages.id)).limit(4)
    : [];
  if (pages.length === 0 && body.prompt === "") return fail(c, "INVALID_BODY", "A prompt is required without photos");
  const result = await runTask(depsOf(c), GENERATE_REVIEW_ITEMS_TASK, {
    grade: lesson.grade,
    subject: body.subject,
    photoIds: pages.map((page) => page.id),
    prompt: body.prompt,
    existingQuestions: body.existingQuestions,
    limit: body.limit,
  }, { taskId: body.taskId, deviceId: null });
  if (!result.ok) return fail(c, result.code, result.message);
  const checked = WebGenerateReviewAnswer.safeParse(result.result);
  if (!checked.success) return fail(c, "AI_BAD_RESPONSE", "Invalid generated questions");
  const normalize = (question: string) => question.normalize("NFC").trim().replace(/\s+/g, " ").toLocaleLowerCase("vi");
  const seen = new Set(body.existingQuestions.map(normalize));
  const items = checked.data.items.filter((item) => {
    const question = normalize(item.question);
    if (seen.has(question)) return false;
    seen.add(question);
    return true;
  }).slice(0, body.limit);
  return c.json({ items } satisfies Out<typeof WebGenerateReviewAnswer>);
});

/** "Duyệt" / "Bỏ" for a PENDING variant (CONTRACT.md §18). applied = false when it is not PENDING any more. */
webRoutes.post("/review-variants/:id", async (c) => {
  const body = await bodyOf(c, WebVariantDecide);
  if (!body) return fail(c, "INVALID_BODY", "Bad variant decision");
  const variantId = c.req.param("id");
  const source = webSource(c);
  return answerDecision(c, { kind: "variant.decide", variantId, ...body }, source, async () => {
    if (source !== BOT_SOURCE) return;
    const [variant] = await c.var.db.select({ lessonId: reviewVariants.lessonId }).from(reviewVariants).where(eq(reviewVariants.id, variantId));
    if (!variant) return;
    await recordBotAction(c.var.db, {
      kind: body.action === "APPROVE" ? "VARIANT_APPROVE" : "VARIANT_REJECT",
      lessonId: variant.lessonId,
      targetId: variantId,
      decisionId: body.decisionId,
      now: c.var.now(),
    });
  });
});

/** "Cần anh/chị xem" on a PENDING variant (§21). 201 OpenFlag, 409 ALREADY_FLAGGED / NOT_PENDING. */
webRoutes.post("/review-variants/:id/flag", (c) => flag(c, "VARIANT", c.req.param("id")));

/** Shared by both flag routes. A bot flag also saves a bot_actions row (decision_id = the flag id). */
async function flag(c: Context<AppEnv>, target: FlagTarget, targetId: string) {
  const body = await bodyOf(c, WebFlagRequest);
  if (!body) return fail(c, "INVALID_BODY", "Bad flag body");
  const source = webSource(c);
  const result = await createFlag(depsOf(c), { target, targetId, category: body.category, note: body.note, source });
  switch (result.kind) {
    case "not_found":
      return fail(c, "NOT_FOUND", "Not found");
    case "not_pending":
      return fail(c, "NOT_PENDING", "Not waiting for review");
    case "already_flagged":
      return fail(c, "ALREADY_FLAGGED", "Already flagged");
    case "created":
      if (source === BOT_SOURCE) {
        await recordBotAction(c.var.db, { kind: "FLAG", lessonId: result.lessonId, targetId, decisionId: result.flag.id, now: c.var.now() });
      }
      return c.json(result.flag satisfies OpenFlag, 201);
  }
}

webRoutes.post("/lessons/:lessonId/review-items/:itemId", async (c) => {
  const body = await bodyOf(c, WebManageReviewRequest);
  if (!body) return fail(c, "INVALID_BODY", "Bad review item action");
  return answerDecision(c, {
    kind: "review.manage",
    lessonId: c.req.param("lessonId"),
    itemId: c.req.param("itemId"),
    ...body,
  }, webSource(c));
});

function reviewItemDto(r: typeof reviewItems.$inferSelect): ReviewItemDto {
  return {
    id: r.id,
    lessonId: r.lessonId,
    profileId: r.profileId,
    position: r.position,
    question: r.question,
    answer: r.answer,
    hint: r.hint,
    criteria: r.criteria,
    sourceQuote: r.sourceQuote,
    origin: r.origin as ReviewItemDto["origin"],
    box: r.box,
    dueDate: r.dueDate === null ? null : epochDay(r.dueDate),
    lastResultCorrect: r.lastResultCorrect,
    createdOrder: r.createdOrder,
    similarOf: r.similarOf,
    queue: {
      itemId: r.id,
      retired: r.retired,
      skipRevision: r.skipRevision,
      skippedRevision: r.skippedRevision,
      retiredByParent: r.retiredByParent,
    },
    everWrong: r.everWrong,
    bonusDate: r.bonusDate === null ? null : epochDay(r.bonusDate),
  };
}

function webVariant(v: typeof reviewVariants.$inferSelect, openFlag: OpenFlag | null): WebReviewVariant {
  return {
    id: v.id,
    itemId: v.itemId,
    position: v.position,
    question: v.question,
    answer: v.answer,
    hint: v.hint,
    criteria: v.criteria,
    status: v.status as WebReviewVariant["status"],
    createdAt: v.createdAt.toISOString(),
    decidedAt: isoOrNull(v.decidedAt),
    openFlag,
  };
}

/** Epoch day → "YYYY-MM-DD". */
function dayOf(epoch: number): string {
  return new Date(epoch * 86_400_000).toISOString().slice(0, 10);
}

// ---------------------------------------------------------------------------------------------
// Help requests
// ---------------------------------------------------------------------------------------------

webRoutes.get("/help", async (c) => {
  const status = HelpStatusQuery.safeParse(c.req.query("status") ?? "OPEN");
  if (!status.success) return fail(c, "INVALID_BODY", "Bad status");
  const rows = await c.var.db
    .select({
      h: helpRequests,
      nickname: profiles.nickname,
      label: questions.label,
      type: questions.type,
      // REVIEW_EXPLAIN (§16): the review question and its lesson title.
      reviewQuestion: reviewItems.question,
      // CONTRACT.md §18: the variant the child saw, when there was one.
      variantQuestion: reviewVariants.question,
      lessonTitle: lessons.title,
    })
    .from(helpRequests)
    .innerJoin(profiles, eq(profiles.id, helpRequests.profileId))
    .leftJoin(questions, eq(questions.id, helpRequests.questionId))
    .leftJoin(reviewItems, eq(reviewItems.id, helpRequests.reviewItemId))
    .leftJoin(lessons, eq(lessons.id, reviewItems.lessonId))
    .leftJoin(reviewVariants, eq(reviewVariants.id, helpRequests.reviewVariantId))
    .where(eq(helpRequests.status, status.data))
    .orderBy(desc(helpRequests.createdAt), asc(helpRequests.id))
    .limit(LIST_CAP);
  const answer: Out<typeof HelpList> = {
    requests: rows.map((r) =>
      helpSummary(r.h, r.nickname, r.label !== null && r.type !== null ? { label: r.label, type: r.type } : null, {
        question: r.variantQuestion ?? r.reviewQuestion,
        lessonTitle: r.lessonTitle,
      }),
    ),
  };
  return c.json(answer);
});

webRoutes.get("/help/:id", async (c) => {
  const db = c.var.db;
  const id = c.req.param("id");
  const [found] = await db
    .select({ h: helpRequests, nickname: profiles.nickname, grade: profiles.grade, deviceName: devices.name })
    .from(helpRequests)
    .innerJoin(profiles, eq(profiles.id, helpRequests.profileId))
    .leftJoin(devices, sql`${devices.id}::text = ${helpRequests.decidedBy}`)
    .where(eq(helpRequests.id, id));
  if (!found) return fail(c, "NOT_FOUND", "Unknown help request");
  const h: HelpWithName = { ...found.h, decidedByName: decidedName(found.h.decidedBy, found.deviceName) };

  // REVIEW_EXPLAIN (§16): the review item and the child's answers in that session. Other requests: no query.
  const itemId = isReviewExplain(h) ? h.reviewItemId : null;
  const reviewSessionId = itemId === null ? null : h.reviewSessionId;
  const variantId = itemId === null ? null : h.reviewVariantId;
  const [questionRows, attemptRows, photoRows, itemRows, reviewAttemptRows, variantRows] = await Promise.all([
    h.questionId === null ? Promise.resolve([]) : db.select().from(questions).where(eq(questions.id, h.questionId)),
    h.questionId === null
      ? Promise.resolve([])
      : db.select().from(attempts).where(eq(attempts.questionId, h.questionId)).orderBy(asc(attempts.at), asc(attempts.id)),
    h.sessionId === null
      ? Promise.resolve([])
      : db.select({ id: photos.id, kind: photos.kind, syncedAt: photos.syncedAt }).from(photos).where(eq(photos.sessionId, h.sessionId)),
    itemId === null
      ? Promise.resolve([])
      : db
          .select({ item: reviewItems, title: lessons.title, subject: lessons.subject })
          .from(reviewItems)
          .leftJoin(lessons, eq(lessons.id, reviewItems.lessonId))
          .where(eq(reviewItems.id, itemId)),
    itemId === null || reviewSessionId === null
      ? Promise.resolve([])
      : db
          .select()
          .from(reviewAttempts)
          .where(and(eq(reviewAttempts.sessionId, reviewSessionId), eq(reviewAttempts.itemId, itemId)))
          .orderBy(asc(reviewAttempts.at), asc(reviewAttempts.id)),
    variantId === null ? Promise.resolve([]) : db.select().from(reviewVariants).where(eq(reviewVariants.id, variantId)),
  ]);
  const question = questionRows[0] ?? null;
  const reviewItem = itemRows[0] ?? null;
  const reviewLesson =
    reviewItem && reviewItem.title !== null && reviewItem.subject !== null ? { title: reviewItem.title, subject: reviewItem.subject } : null;
  const variant = variantRows[0] ?? null;
  const summary = helpSummary(h, found.nickname, question, {
    question: variant?.question ?? reviewItem?.item.question ?? null,
    lessonTitle: reviewLesson?.title ?? null,
  });
  const answer: Out<typeof HelpDetail> = {
    request: {
      ...summary,
      sessionId: h.sessionId,
      note: h.note,
      verdict: h.verdict as "CORRECT" | "INCORRECT" | null,
      questionPatch: patchOf(h.questionPatch),
      decidedBy: h.decidedByName,
      resolvedAt: isoOrNull(h.resolvedAt),
    },
    grade: found.grade,
    question: question ? questionView(question, attemptRows, h) : null,
    photos: photoRefs(photoRows),
    mathCheck: question ? mathCheckOf(question) : null,
    review: helpReviewOf(h, reviewItem?.item ?? null, reviewLesson, reviewAttemptRows, variant),
  };
  return c.json(answer);
});

webRoutes.post("/help/:id/correct", async (c) => {
  const body = await bodyOf(c, WebHelpCorrect);
  if (!body) return fail(c, "INVALID_BODY", "Bad body");
  return decide(c, { kind: "help.correct", helpId: c.req.param("id"), decisionId: body.decisionId });
});

webRoutes.post("/help/:id/wrong", async (c) => {
  const body = await bodyOf(c, WebHelpWrong);
  if (!body) return fail(c, "INVALID_BODY", "Bad body");
  return decide(c, { kind: "help.wrong", helpId: c.req.param("id"), ...body });
});

webRoutes.post("/help/:id/regrade", async (c) => {
  const body = await bodyOf(c, WebHelpRegrade);
  if (!body) return fail(c, "INVALID_BODY", "Bad body");
  return decide(c, { kind: "help.regrade", helpId: c.req.param("id"), ...body });
});

webRoutes.post("/help/:id/resolve-page", async (c) => {
  const body = await bodyOf(c, WebHelpResolvePage);
  if (!body) return fail(c, "INVALID_BODY", "Bad body");
  return decide(c, { kind: "help.resolve_page", helpId: c.req.param("id"), ...body });
});

/** "Nhờ anh/chị giải thích" (§16): WRITTEN with a note for the child, or IN_PERSON. Only REVIEW_EXPLAIN requests. */
webRoutes.post("/help/:id/explain", async (c) => {
  const body = await bodyOf(c, WebHelpExplain);
  if (!body) return fail(c, "INVALID_BODY", "Bad body");
  return decide(c, { kind: "help.explain", helpId: c.req.param("id"), ...body });
});

// ---------------------------------------------------------------------------------------------
// Settings: profiles, PIN, devices
// ---------------------------------------------------------------------------------------------

webRoutes.get("/profiles", async (c) => {
  const rows = await c.var.db
    .select({ id: profiles.id, nickname: profiles.nickname, grade: profiles.grade, animal: profiles.animal, color: profiles.color })
    .from(profiles)
    .orderBy(asc(profiles.nickname), asc(profiles.id));
  const answer: Out<typeof ProfileList> = {
    profiles: rows.map((p) => ({ id: p.id, nickname: p.nickname, grade: p.grade, ...kidLook(p.animal, p.color) })),
  };
  return c.json(answer);
});

webRoutes.patch("/profiles/:id", async (c) => {
  const body = await bodyOf(c, WebProfileUpdate);
  if (!body) return fail(c, "INVALID_BODY", "Bad profile body");
  return decide(c, { kind: "profile.update", profileId: c.req.param("id"), ...body });
});

webRoutes.put("/pin", async (c) => {
  const body = await bodyOf(c, WebPinSet);
  if (!body) return fail(c, "INVALID_BODY", "Bad PIN body");
  return decide(c, { kind: "pin.set", ...body });
});

webRoutes.get("/devices", async (c) => c.json({ devices: await listDevices(c.var.db) }));

webRoutes.post("/devices/:id/revoke", async (c) => {
  const id = c.req.param("id");
  // devices.id is a uuid column: another text would be a Postgres error, so it is simply unknown.
  if (!z.uuid().safeParse(id).success) return fail(c, "NOT_FOUND", "Unknown device");
  // Also deletes the device's KV copy (auth fallback when Postgres is down).
  const done = await revokeDevice(c.var.db, id, c.var.now(), c.env.HB_KV);
  if (!done) return fail(c, "NOT_FOUND", "Unknown device");
  return c.body(null, 204);
});

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

/**
 * Decisions the web may send. reward.use (§15) and profile.look (§20) come from the child on the tablet:
 * no web route builds them, and this type makes sure no route can.
 */
type WebDecision = Exclude<Decision, { kind: "reward.use" | "profile.look" }>;

function decide(c: Context<AppEnv>, decision: WebDecision) {
  return answerDecision(c, decision, webSource(c));
}

/** Body checked with a web-api.ts schema. null = not JSON, too large, or the wrong shape. */
async function bodyOf<T extends z.ZodType>(c: Context<AppEnv>, schema: T): Promise<z.infer<T> | null> {
  const body = await readJson(c.req.raw, MAX_BODY_BYTES);
  if (!body.ok) return null;
  const parsed = schema.safeParse(body.value);
  return parsed.success ? parsed.data : null;
}

/** An integer query parameter in [min, max]; [def] when missing; null when invalid. */
function intQuery(c: Context<AppEnv>, name: string, def: number, min: number, max: number): number | null {
  const raw = c.req.query(name);
  if (raw === undefined || raw === "") return def;
  if (!/^\d{1,6}$/.test(raw)) return null;
  const value = Number(raw);
  return value >= min && value <= max ? value : null;
}

async function profileExists(db: Db, id: string): Promise<boolean> {
  const rows = await db.select({ id: profiles.id }).from(profiles).where(eq(profiles.id, id));
  return rows.length > 0;
}

/**
 * "web" stays "web"; "web-bot" becomes "Grok Bot"; a device id becomes the device name (the raw id
 * when the device is gone).
 */
function decidedName(decidedBy: string | null, deviceName: string | null): string | null {
  if (decidedBy === null) return null;
  if (decidedBy === BOT_SOURCE) return BOT_NAME;
  return deviceName ?? decidedBy;
}

/** Help rows (newest first) with the decided_by name. */
async function helpRows(db: Db, where: SQL): Promise<HelpWithName[]> {
  const rows = await db
    .select({ h: helpRequests, deviceName: devices.name })
    .from(helpRequests)
    .leftJoin(devices, sql`${devices.id}::text = ${helpRequests.decidedBy}`)
    .where(where)
    .orderBy(desc(helpRequests.createdAt), desc(helpRequests.id));
  return rows.map((r) => ({ ...r.h, decidedByName: decidedName(r.h.decidedBy, r.deviceName) }));
}
