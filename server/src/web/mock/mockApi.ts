// Mock mode (dev only): a fake /api/web/* inside the browser. It replaces window.fetch for those
// paths and keeps the data in memory, so decisions change what the next page shows.
// Special cases to try the error paths:
// - Lesson l3: "Duyệt" answers 409 ALREADY_DECIDED (the tablet decided first).
// - Help h2: the first "Chấm lại" answers applied: false (the AI still cannot grade).
// - "Tạo câu tương tự": lesson l1 answers canned items in turn. Lesson l3: the first call answers
//   503 AI_BUSY. The same taskId again answers the same item (like the Worker).
// - Help h5 (OPEN) and h6 (RESOLVED) are REVIEW_EXPLAIN requests: only /explain works on them.
// - Photo "mock-expired": 404 → "Ảnh đã hết hạn".
// - Writes without the X-HB header answer 403, like the Worker.
// - Rewards: POST with the same id again answers the saved row (like the Worker).
// - Lesson l4 has review variants (CONTRACT.md §18): one PENDING to try "Duyệt" / "Bỏ", and one bonus card.
// - Grok Bot (CONTRACT.md §21): "Đăng nhập bằng email" logs in as the bot with any email and password,
//   except password "sai" (401) and "khoa" (429). The bot gets 403 outside its allow list.
//   Lesson l6 has an open flag, lesson l7 was approved by the bot with 1 edit. A bot approve that
//   changes more than 1/3 of the items answers 422 TOO_MANY_EDITS, like the Worker.

import type { z } from "zod";
import type { Change, ChangeEntry, DecisionAnswer, DecisionItem, QuestionPatch } from "../../shared/api";
import { previewReviewQueue } from "../../shared/review-preview";
import type { DraftItem } from "../../shared/api";
import type { BotItemChange, HelpSummary, KidCard, LessonSummary, OpenFlag, RewardDto, WebRole, WebSimilarAnswer } from "../../shared/web-api";
import { WebFlagRequest, WebGenerateReviewRequest, WebManageReviewRequest, WebVariantDecide } from "../../shared/web-api";
import { vnDay, vnToday } from "../format";
import { createMockDb } from "./fixtures";
import type { MockDb, MockReward } from "./fixtures";

const LATENCY_MS = 250;
const LOGIN_KEY = "hb_mock_login";

type Json = Record<string, unknown>;

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

function fail(status: number, code: string, message: string, extra: Json = {}): Response {
  return json(status, { code, message, ...extra });
}

/** null = logged out. "1" (older value) = the owner. */
function readLogin(): WebRole | null {
  try {
    const value = window.sessionStorage.getItem(LOGIN_KEY);
    if (value === "bot") return "bot";
    return value === null ? null : "owner";
  } catch {
    return null;
  }
}

function writeLogin(role: WebRole | null) {
  try {
    if (role !== null) window.sessionStorage.setItem(LOGIN_KEY, role === "bot" ? "bot" : "1");
    else window.sessionStorage.removeItem(LOGIN_KEY);
  } catch {
    // Private mode: the login is only kept in memory.
  }
}

/** Like the Worker's allow list (CONTRACT.md §21): the only API routes a bot session may call. */
const BOT_ROUTES: ReadonlyArray<[method: string, path: RegExp]> = [
  ["GET", /^\/api\/web\/auth\/me$/],
  ["GET", /^\/api\/web\/lessons$/],
  ["GET", /^\/api\/web\/lessons\/[^/]+$/],
  ["GET", /^\/api\/web\/photos\/[^/]+$/],
  ["POST", /^\/api\/web\/lessons\/[^/]+\/(approve|reject|flag)$/],
  ["POST", /^\/api\/web\/review-variants\/[^/]+(\/flag)?$/],
];

/** Items added, removed, or changed (compared by id with the draft). Same idea as the Worker's itemChanges. */
export function mockItemChanges(draft: readonly DraftItem[], approved: readonly DecisionItem[]): BotItemChange[] {
  const changes: BotItemChange[] = [];
  const byId = new Map(approved.filter((item) => item.id !== undefined).map((item) => [item.id, item]));
  for (const before of draft) {
    const after = byId.get(before.id) ?? null;
    if (after === null) changes.push({ before, after: null });
    else if (after.question !== before.question || after.answer !== before.answer || after.hint !== before.hint || after.criteria !== before.criteria) {
      changes.push({ before, after });
    }
  }
  const draftIds = new Set(draft.map((item) => item.id));
  for (const after of approved) {
    if (after.id === undefined || !draftIds.has(after.id)) changes.push({ before: null, after });
  }
  return changes;
}

/** Builds the mock handler. Exported for tests; the app uses installMockApi(). */
export function createMockHandler(db: MockDb = createMockDb(), options: { latencyMs?: number } = {}) {
  const answers = new Map<string, z.infer<typeof DecisionAnswer>>();
  /** "Tạo câu tương tự" answers by taskId, and how many items each lesson got. */
  const similarAnswers = new Map<string, z.infer<typeof WebSimilarAnswer>>();
  const similarCount = new Map<string, number>();
  const latency = options.latencyMs ?? LATENCY_MS;

  function entry(decisionId: string, change: z.infer<typeof Change>): z.infer<typeof ChangeEntry> {
    db.seq += 1;
    return { seq: db.seq, decisionId, change };
  }

  /** Same decisionId again → the same answer (the server is idempotent). */
  function decide(decisionId: string, apply: () => z.infer<typeof DecisionAnswer>): Response {
    const old = answers.get(decisionId);
    if (old) return json(200, old);
    const answer = apply();
    if (answer.applied) answers.set(decisionId, answer);
    return json(200, answer);
  }

  function kidCards(): z.infer<typeof KidCard>[] {
    const today = vnToday();
    return db.profiles.map((profile) => {
      const sessions = db.sessions[profile.id] ?? [];
      const last = sessions[0]?.startedAt ?? null;
      return {
        profileId: profile.id,
        nickname: profile.nickname,
        grade: profile.grade,
        animal: profile.animal,
        color: profile.color,
        streakDays: db.stats[profile.id]?.streakDays ?? 0,
        doneToday: sessions.some((s) => s.completedAt !== null && vnDay(new Date(s.completedAt)) === today),
        lastSessionAt: last,
        pendingLessons: Object.values(db.lessons).filter((l) => l.lesson.profileId === profile.id && l.lesson.status === "PENDING_REVIEW").length,
        openHelp: Object.values(db.help).filter((h) => h.request.profileId === profile.id && h.request.status === "OPEN").length,
      };
    });
  }

  function lessonSummary(id: string): z.infer<typeof LessonSummary> | null {
    const detail = db.lessons[id];
    if (!detail) return null;
    const { sourceText: _s, reviewedAt: _r, ...summary } = detail.lesson;
    // Like the Worker: the flag of the lesson, or of one of its PENDING variants.
    const variantFlag = (detail.variants ?? []).find((v) => v.status === "PENDING" && v.openFlag)?.openFlag ?? null;
    return {
      ...summary,
      botEditCount: detail.lesson.decidedBy === "Grok Bot" ? (detail.botChanges?.length ?? 0) : 0,
      openFlag: detail.lesson.openFlag ?? variantFlag,
    };
  }

  function helpSummary(id: string): z.infer<typeof HelpSummary> | null {
    const detail = db.help[id];
    if (!detail) return null;
    const { sessionId: _s, note: _n, verdict: _v, questionPatch: _q, decidedBy: _d, resolvedAt: _r, ...summary } = detail.request;
    return summary;
  }

  function resolveHelp(
    id: string,
    decisionId: string,
    verdict: "CORRECT" | "INCORRECT" | null,
    note: string,
    patch: z.infer<typeof QuestionPatch> | null,
  ): z.infer<typeof DecisionAnswer> {
    const detail = db.help[id];
    if (!detail) throw new Error("missing");
    const now = new Date();
    detail.request = { ...detail.request, status: "RESOLVED", verdict, note, questionPatch: patch, decidedBy: "web", resolvedAt: now.toISOString() };
    return {
      applied: true,
      change: entry(decisionId, {
        kind: "HELP_RESOLVED",
        helpId: id,
        questionId: detail.question?.id ?? null,
        note,
        resolvedAt: now.getTime(),
        questionPatch: patch,
      }),
      message: null,
    };
  }

  function rewardDto(reward: MockReward): z.infer<typeof RewardDto> {
    const { archivedAt: _a, ...dto } = reward;
    return dto;
  }

  /** emoji + title trimmed and checked like the Worker. null = invalid. */
  function rewardFields(body: Json): { emoji: string; title: string; streakDays: number } | null {
    const emoji = typeof body.emoji === "string" ? body.emoji.trim() : "";
    const title = typeof body.title === "string" ? body.title.trim() : "";
    const streakDays = body.streakDays;
    if (emoji === "" || [...emoji].length > 16 || title === "" || [...title].length > 60) return null;
    if (typeof streakDays !== "number" || !Number.isInteger(streakDays) || streakDays < 1 || streakDays > 100) return null;
    return { emoji, title, streakDays };
  }

  async function handle(method: string, path: string, query: URLSearchParams, headers: Headers, body: Json): Promise<Response> {
    if (latency > 0) await new Promise((resolve) => setTimeout(resolve, latency));
    if (method !== "GET" && headers.get("X-HB") !== "1") return fail(403, "FORBIDDEN", "Missing X-HB header");

    // ---------- Auth ----------
    if (path === "/api/web/auth/config") return json(200, { googleClientId: "mock-client-id.apps.googleusercontent.com" });
    if (path === "/api/web/auth/google" && method === "POST") {
      db.loggedIn = true;
      db.role = "owner";
      writeLogin("owner");
      return json(200, { email: db.email, role: "owner" });
    }
    if (path === "/api/web/auth/password" && method === "POST") {
      const email = typeof body.email === "string" ? body.email.trim() : "";
      const password = typeof body.password === "string" ? body.password : "";
      if (password === "khoa") return fail(429, "RATE_LIMITED", "Too many tries");
      if (email === "" || password === "" || password === "sai") return fail(401, "UNAUTHENTICATED", "Wrong email or password");
      db.loggedIn = true;
      db.role = "bot";
      writeLogin("bot");
      return json(200, { email, role: "bot" });
    }
    if (path === "/api/web/auth/logout" && method === "POST") {
      db.loggedIn = false;
      db.role = "owner";
      writeLogin(null);
      return new Response(null, { status: 204 });
    }
    if (!db.loggedIn) return fail(401, "UNAUTHENTICATED", "Not logged in");
    if (db.role === "bot" && !BOT_ROUTES.some(([m, p]) => m === method && p.test(path))) return fail(403, "FORBIDDEN", "Not for the bot");
    if (path === "/api/web/auth/me") return json(200, { email: db.email, role: db.role });

    // ---------- Read ----------
    if (method === "GET") {
      if (path === "/api/web/overview") return json(200, { kids: kidCards(), devices: db.devices });
      if (path === "/api/web/profiles") return json(200, { profiles: db.profiles });
      if (path === "/api/web/devices") return json(200, { devices: db.devices });
      if (path.startsWith("/api/web/ai-usage")) return json(200, db.aiUsage);
      if (path.startsWith("/api/web/app-events")) return json(200, db.appEvents);

      let match = /^\/api\/web\/kids\/([^/]+)\/sessions$/.exec(path);
      if (match) {
        const all = db.sessions[decodeURIComponent(match[1] ?? "")] ?? [];
        const limit = Number(query.get("limit") ?? "20");
        const before = query.get("before");
        const rest = before === null ? all : all.filter((s) => s.startedAt < before);
        const page = rest.slice(0, limit);
        const nextBefore = rest.length > limit ? (page[page.length - 1]?.startedAt ?? null) : null;
        return json(200, { sessions: page, nextBefore });
      }
      match = /^\/api\/web\/kids\/([^/]+)\/stats$/.exec(path);
      if (match) {
        const stats = db.stats[decodeURIComponent(match[1] ?? "")];
        return stats ? json(200, stats) : fail(404, "NOT_FOUND", "No such profile");
      }
      match = /^\/api\/web\/kids\/([^/]+)\/review-queue$/.exec(path);
      if (match) {
        const profileId = decodeURIComponent(match[1] ?? "");
        if (!db.profiles.some((p) => p.id === profileId)) return fail(404, "NOT_FOUND", "No such profile");
        const ready = Object.values(db.lessons)
          .filter(({ lesson }) => lesson.status === "READY" && lesson.profileId === profileId);
        const candidates = ready.flatMap(({ lesson, items, variants = [] }) => items.map((item) => ({
          ...item,
          lessonTitle: lesson.title,
          subject: lesson.subject,
          hasReadyVariant: variants.some((v) => v.itemId === item.id && v.status === "READY"),
        })));
        const pendingVariants = ready
          .map(({ lesson, variants = [] }) => ({
            lessonId: lesson.id,
            lessonTitle: lesson.title,
            subject: lesson.subject,
            count: variants.filter((v) => v.status === "PENDING").length,
          }))
          .filter((lesson) => lesson.count > 0);
        const today = Date.parse(`${vnToday()}T00:00:00Z`) / 86_400_000;
        return json(200, { ...previewReviewQueue(candidates, today), pendingVariants });
      }
      match = /^\/api\/web\/kids\/([^/]+)\/rewards$/.exec(path);
      if (match) {
        const profileId = decodeURIComponent(match[1] ?? "");
        if (!db.profiles.some((p) => p.id === profileId)) return fail(404, "NOT_FOUND", "No such profile");
        const rewards = db.rewards
          .filter((r) => r.profileId === profileId && r.archivedAt === null)
          .sort((a, b) => a.createdAt.localeCompare(b.createdAt) || a.id.localeCompare(b.id))
          .map(rewardDto);
        const grants = db.grants
          .filter((g) => g.profileId === profileId)
          .sort((a, b) => b.earnedAt.localeCompare(a.earnedAt) || a.id.localeCompare(b.id))
          .map(({ profileId: _p, ...row }) => row);
        return json(200, { rewards, grants });
      }
      match = /^\/api\/web\/check-sessions\/([^/]+)$/.exec(path);
      if (match) {
        const id = decodeURIComponent(match[1] ?? "");
        const found = db.checkSessions[id] ?? Object.values(db.checkSessions)[0];
        // Every check session id shows the one fake session (with its own id), so all rows open.
        return found ? json(200, { ...found, id }) : fail(404, "NOT_FOUND", "No such session");
      }
      match = /^\/api\/web\/review-sessions\/([^/]+)$/.exec(path);
      if (match) {
        const id = decodeURIComponent(match[1] ?? "");
        const found = db.reviewSessions[id] ?? Object.values(db.reviewSessions)[0];
        return found ? json(200, { ...found, id }) : fail(404, "NOT_FOUND", "No such session");
      }
      if (path === "/api/web/lessons") {
        const status = query.get("status") ?? "PENDING_REVIEW";
        const lessons = Object.keys(db.lessons)
          .map(lessonSummary)
          .filter((lesson) => lesson !== null && lesson.status === status);
        return json(200, { lessons });
      }
      match = /^\/api\/web\/lessons\/([^/]+)$/.exec(path);
      if (match) {
        const detail = db.lessons[decodeURIComponent(match[1] ?? "")];
        return detail ? json(200, detail) : fail(404, "NOT_FOUND", "No such lesson");
      }
      if (path === "/api/web/help") {
        const status = query.get("status") ?? "OPEN";
        const requests = Object.keys(db.help)
          .map(helpSummary)
          .filter((request) => request !== null && request.status === status);
        return json(200, { requests });
      }
      match = /^\/api\/web\/help\/([^/]+)$/.exec(path);
      if (match) {
        const detail = db.help[decodeURIComponent(match[1] ?? "")];
        return detail ? json(200, detail) : fail(404, "NOT_FOUND", "No such request");
      }
      if (path.startsWith("/api/web/photos/")) return fail(404, "NOT_FOUND", "Photo expired");
      return fail(404, "NOT_FOUND", "No such route");
    }

    // ---------- Write ----------
    const decisionId = typeof body.decisionId === "string" ? body.decisionId : "";
    let match = /^\/api\/web\/lessons\/([^/]+)\/generate-review$/.exec(path);
    if (match) {
      const detail = db.lessons[decodeURIComponent(match[1] ?? "")];
      if (!detail) return fail(404, "NOT_FOUND", "No such lesson");
      if (detail.lesson.status !== "PENDING_REVIEW") return fail(409, "ALREADY_DECIDED", "Lesson is not waiting for review");
      const input = WebGenerateReviewRequest.safeParse(body);
      if (!input.success) return fail(400, "INVALID_BODY", "Bad review generation body");
      const items = [
        { question: "24 + 17 bằng bao nhiêu?", answer: "41", hint: "Cộng hàng đơn vị trước.", criteria: "Nêu kết quả là 41." },
        { question: "36 + 28 bằng bao nhiêu?", answer: "64", hint: "Cộng 6 với 8 rồi nhớ 1.", criteria: "Nêu kết quả là 64." },
      ].filter((item) => !input.data.existingQuestions.includes(item.question)).slice(0, input.data.limit);
      return json(200, { items });
    }
    match = /^\/api\/web\/lessons\/([^/]+)\/review-items\/([^/]+)$/.exec(path);
    if (match) {
      const detail = db.lessons[decodeURIComponent(match[1] ?? "")];
      const item = detail?.items.find((candidate) => candidate.id === decodeURIComponent(match?.[2] ?? ""));
      if (!item || detail?.lesson.status !== "READY") return fail(404, "NOT_FOUND", "No such review item");
      const input = WebManageReviewRequest.safeParse(body);
      if (!input.success) return fail(400, "INVALID_BODY", "Bad review item action");
      return decide(input.data.decisionId, () => {
        const previous = item.queue ?? { itemId: item.id, retired: false, skipRevision: 0, skippedRevision: 0 };
        const retired = previous.retired || input.data.action === "RETIRE";
        const skipRevision = !retired && previous.skipRevision === previous.skippedRevision
          ? previous.skipRevision + 1 : previous.skipRevision;
        // Like decisions.ts: nothing changes → applied = false, no feed entry.
        if (retired === previous.retired && skipRevision === previous.skipRevision) {
          return { applied: false, change: null, message: null };
        }
        const queue = { ...previous, retired, skipRevision };
        item.queue = queue;
        return {
          applied: true,
          change: entry(input.data.decisionId, { kind: "REVIEW_ITEM_MANAGED", queue }),
          message: null,
        };
      });
    }
    match = /^\/api\/web\/review-variants\/([^/]+)$/.exec(path);
    if (match) {
      const variantId = decodeURIComponent(match[1] ?? "");
      const detail = Object.values(db.lessons).find(({ variants = [] }) => variants.some((v) => v.id === variantId));
      const found = detail?.variants?.find((v) => v.id === variantId);
      if (!detail || !found) return fail(404, "NOT_FOUND", "No such variant");
      const input = WebVariantDecide.safeParse(body);
      if (!input.success) return fail(400, "INVALID_BODY", "Bad variant decision");
      return decide(input.data.decisionId, () => {
        // Like decisions.ts: only a PENDING variant can be decided.
        if (found.status !== "PENDING") return { applied: false, change: null, message: null };
        found.status = input.data.action === "APPROVE" ? "READY" : "REJECTED";
        found.decidedAt = new Date().toISOString();
        found.openFlag = null;
        const variants = (detail.variants ?? [])
          .filter((v) => v.itemId === found.itemId && v.status === "READY")
          .sort((a, b) => a.position - b.position)
          .map(({ id, itemId, position, question, answer, hint, criteria }) => ({ id, itemId, position, question, answer, hint, criteria }));
        return {
          applied: true,
          change: entry(input.data.decisionId, { kind: "REVIEW_VARIANTS_CHANGED", itemId: found.itemId, variants }),
          message: null,
        };
      });
    }
    match = /^\/api\/web\/lessons\/([^/]+)\/similar$/.exec(path);
    if (match) {
      const id = decodeURIComponent(match[1] ?? "");
      const detail = db.lessons[id];
      if (!detail) return fail(404, "NOT_FOUND", "No such lesson");
      // Like the Worker: no `winner` in this 409.
      if (detail.lesson.status !== "PENDING_REVIEW") return fail(409, "ALREADY_DECIDED", "Lesson is not waiting for review");
      const taskId = typeof body.taskId === "string" ? body.taskId : "";
      const source = (typeof body.item === "object" && body.item !== null ? body.item : {}) as Json;
      const question = typeof source.question === "string" ? source.question.trim() : "";
      const answer = typeof source.answer === "string" ? source.answer.trim() : "";
      if (taskId === "" || question === "" || answer === "") return fail(400, "INVALID_BODY", "Bad similar body");
      const saved = similarAnswers.get(taskId);
      if (saved) return json(200, saved);
      if (db.similarFailsOnce.has(id)) {
        db.similarFailsOnce.delete(id);
        return fail(503, "AI_BUSY", "AI is busy");
      }
      const n = similarCount.get(id) ?? 0;
      similarCount.set(id, n + 1);
      const canned = db.similarItems[id] ?? [];
      const item = canned[n % Math.max(1, canned.length)] ?? {
        question: `${question} (câu tương tự ${n + 1})`,
        answer,
        hint: "",
        criteria: "",
      };
      const result = { item };
      similarAnswers.set(taskId, result);
      return json(200, result);
    }

    match = /^\/api\/web\/(lessons|review-variants)\/([^/]+)\/flag$/.exec(path);
    if (match) {
      const id = decodeURIComponent(match[2] ?? "");
      const input = WebFlagRequest.safeParse(body);
      if (!input.success) return fail(400, "INVALID_BODY", "Bad flag body");
      const flag: OpenFlag = { id: crypto.randomUUID(), ...input.data, createdAt: new Date().toISOString() };
      if (match[1] === "lessons") {
        const detail = db.lessons[id];
        if (!detail) return fail(404, "NOT_FOUND", "No such lesson");
        if (detail.lesson.status !== "PENDING_REVIEW") return fail(409, "NOT_PENDING", "Lesson is not waiting for review");
        if (detail.lesson.openFlag) return fail(409, "ALREADY_FLAGGED", "Already flagged");
        detail.lesson = { ...detail.lesson, openFlag: flag };
        return json(201, flag);
      }
      const found = Object.values(db.lessons).flatMap(({ variants = [] }) => variants).find((v) => v.id === id);
      if (!found) return fail(404, "NOT_FOUND", "No such variant");
      if (found.status !== "PENDING") return fail(409, "NOT_PENDING", "Variant is not waiting for review");
      if (found.openFlag) return fail(409, "ALREADY_FLAGGED", "Already flagged");
      found.openFlag = flag;
      return json(201, flag);
    }

    match = /^\/api\/web\/lessons\/([^/]+)\/(approve|reject)$/.exec(path);
    if (match) {
      const id = decodeURIComponent(match[1] ?? "");
      const detail = db.lessons[id];
      if (!detail) return fail(404, "NOT_FOUND", "No such lesson");
      const old = answers.get(decisionId);
      if (old) return json(200, old);
      const reviewedAt = Date.now();
      if (detail.lesson.status !== "PENDING_REVIEW" || db.tabletWins.has(id)) {
        if (detail.lesson.status === "PENDING_REVIEW") {
          // The tablet "wins" this one: it rejected the lesson a moment before.
          db.tabletWins.delete(id);
          detail.lesson = { ...detail.lesson, status: "REJECTED", reviewedAt: new Date(reviewedAt).toISOString(), decidedBy: "Tablet Tab S10 FE" };
        }
        const winner = entry(crypto.randomUUID(), {
          kind: "LESSON_DECIDED",
          lessonId: id,
          status: detail.lesson.status === "READY" ? "READY" : "REJECTED",
          title: detail.lesson.title,
          subject: detail.lesson.subject,
          reviewedAt,
          items: [],
        });
        return fail(409, "ALREADY_DECIDED", "Already decided", { winner });
      }
      const decidedBy = db.role === "bot" ? "Grok Bot" : "web";
      if (match[2] === "reject") {
        detail.lesson = { ...detail.lesson, status: "REJECTED", reviewedAt: new Date(reviewedAt).toISOString(), decidedBy, openFlag: null };
        return decide(decisionId, () => ({
          applied: true,
          change: entry(decisionId, { kind: "LESSON_DECIDED", lessonId: id, status: "REJECTED", title: detail.lesson.title, subject: detail.lesson.subject, reviewedAt, items: [] }),
          message: null,
        }));
      }
      const list = body.items as DecisionItem[];
      const draftItems = detail.draft?.items ?? [];
      const botChanges = db.role === "bot" ? mockItemChanges(draftItems, list) : [];
      if (botChanges.length > Math.floor(draftItems.length / 3)) return fail(422, "TOO_MANY_EDITS", "Flag this lesson instead");
      const finalIds = list.map((item) => item.id ?? crypto.randomUUID());
      // Like the Worker (CONTRACT.md §16): follow similarOf to a non-SIMILAR item of the same list.
      const rootOf = (index: number): string | null => {
        let current = list[index];
        for (let steps = 0; steps < list.length && current !== undefined; steps += 1) {
          const target = current.similarOf;
          if (target === undefined) return null;
          const from = current;
          const at = list.findIndex((other) => other !== from && other.id === target);
          if (at < 0) return null;
          const found = list[at];
          if (found?.origin !== "SIMILAR") return finalIds[at] ?? null;
          current = found;
        }
        return null;
      };
      const items = list.map((item, index) => ({
        id: finalIds[index] ?? crypto.randomUUID(),
        lessonId: id,
        profileId: detail.lesson.profileId,
        position: index,
        question: item.question,
        answer: item.answer,
        hint: item.hint,
        criteria: item.criteria,
        sourceQuote: item.sourceQuote,
        origin: item.origin,
        box: 1,
        dueDate: null,
        lastResultCorrect: null,
        createdOrder: reviewedAt * 1000 + index,
        similarOf: item.origin === "SIMILAR" ? rootOf(index) : null,
      }));
      const title = String(body.title ?? "");
      const subject = body.subject as typeof detail.lesson.subject;
      db.lessons[id] = {
        ...detail,
        lesson: {
          ...detail.lesson,
          title,
          subject,
          status: "READY",
          itemCount: items.length,
          reviewedAt: new Date(reviewedAt).toISOString(),
          decidedBy,
          openFlag: null,
        },
        draft: null,
        items,
        botChanges,
      };
      return decide(decisionId, () => ({
        applied: true,
        change: entry(decisionId, { kind: "LESSON_DECIDED", lessonId: id, status: "READY", title, subject, reviewedAt, items }),
        message: null,
      }));
    }

    match = /^\/api\/web\/help\/([^/]+)\/explain$/.exec(path);
    if (match) {
      const id = decodeURIComponent(match[1] ?? "");
      const detail = db.help[id];
      if (!detail || detail.review === null) return fail(404, "NOT_FOUND", "No such review request");
      const old = answers.get(decisionId);
      if (old) return json(200, old);
      if (detail.request.status !== "OPEN") {
        const winner = entry(crypto.randomUUID(), {
          kind: "HELP_RESOLVED",
          helpId: id,
          questionId: null,
          note: detail.request.note ?? "",
          resolvedAt: Date.now(),
          questionPatch: null,
        });
        return fail(409, "ALREADY_DECIDED", "Already decided", { winner });
      }
      const mode = body.mode;
      const note = typeof body.note === "string" ? body.note.trim() : "";
      if (mode !== "WRITTEN" && mode !== "IN_PERSON") return fail(400, "INVALID_BODY", "Bad mode");
      if (mode === "WRITTEN" && note === "") return fail(400, "INVALID_BODY", "Empty explanation");
      return decide(decisionId, () => resolveHelp(id, decisionId, null, mode === "WRITTEN" ? note : "", null));
    }

    match = /^\/api\/web\/help\/([^/]+)\/(correct|wrong|regrade|resolve-page)$/.exec(path);
    if (match) {
      const id = decodeURIComponent(match[1] ?? "");
      const action = match[2];
      const detail = db.help[id];
      // Like the Worker: these actions are not for REVIEW_EXPLAIN requests.
      if (!detail || detail.review !== null) return fail(404, "NOT_FOUND", "No such request");
      const old = answers.get(decisionId);
      if (old) return json(200, old);
      if (detail.request.status !== "OPEN") {
        const winner = entry(crypto.randomUUID(), {
          kind: "HELP_RESOLVED",
          helpId: id,
          questionId: detail.question?.id ?? null,
          note: detail.request.note ?? "",
          resolvedAt: Date.now(),
          questionPatch: detail.request.questionPatch,
        });
        return fail(409, "ALREADY_DECIDED", "Already decided", { winner });
      }
      const question = detail.question;
      if (action === "resolve-page") {
        if (question) return fail(400, "INVALID_BODY", "Request has a question");
        return decide(decisionId, () => resolveHelp(id, decisionId, null, String(body.note ?? ""), null));
      }
      if (!question) return fail(400, "INVALID_BODY", "Request has no question");
      if (action === "correct") {
        return decide(decisionId, () =>
          resolveHelp(id, decisionId, "CORRECT", "", { status: "CORRECT", outcome: "BY_PARENT", hints: [], messageForKid: "Anh/chị đã xem: em làm đúng rồi!" }),
        );
      }
      if (action === "wrong") {
        const note = String(body.note ?? "");
        return decide(decisionId, () =>
          resolveHelp(id, decisionId, "INCORRECT", note, {
            status: "INCORRECT",
            outcome: null,
            hints: question.hints,
            messageForKid: note === "" ? "Anh/chị đã xem: câu này chưa đúng." : note,
          }),
        );
      }
      // regrade
      if (db.regradeFailsOnce.has(id)) {
        db.regradeFailsOnce.delete(id);
        return json(200, { applied: false, change: null, message: "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé." });
      }
      const answer = String(body.answer ?? "");
      return decide(decisionId, () =>
        resolveHelp(id, decisionId, "CORRECT", "Anh/chị đã sửa chữ app đọc.", {
          status: "CORRECT",
          outcome: "BY_PARENT",
          confirmedAnswer: answer,
          hints: [],
          messageForKid: "Đúng rồi! Em giỏi quá!",
        }),
      );
    }

    match = /^\/api\/web\/profiles\/([^/]+)$/.exec(path);
    if (match && method === "PATCH") {
      const id = decodeURIComponent(match[1] ?? "");
      const profile = db.profiles.find((p) => p.id === id);
      if (!profile) return fail(404, "NOT_FOUND", "No such profile");
      profile.nickname = String(body.nickname);
      profile.grade = Number(body.grade);
      return decide(decisionId, () => ({
        applied: true,
        change: entry(decisionId, { kind: "PROFILE_UPDATED", profileId: id, nickname: profile.nickname, grade: profile.grade }),
        message: null,
      }));
    }

    if (path === "/api/web/pin" && method === "PUT") {
      return decide(decisionId, () => ({
        applied: true,
        change: entry(decisionId, { kind: "PIN_SET", salt: String(body.salt), hash: String(body.hash), iterations: Number(body.iterations) }),
        message: null,
      }));
    }

    if (path === "/api/web/rewards" && method === "POST") {
      const fields = rewardFields(body);
      const id = typeof body.id === "string" ? body.id : "";
      const profileId = typeof body.profileId === "string" ? body.profileId : "";
      if (fields === null || id === "") return fail(400, "INVALID_BODY", "Bad reward body");
      if (!db.profiles.some((p) => p.id === profileId)) return fail(404, "NOT_FOUND", "No such profile");
      const saved = db.rewards.find((r) => r.id === id);
      if (saved) return json(200, rewardDto(saved));
      const at = new Date().toISOString();
      const reward: MockReward = { id, profileId, ...fields, createdAt: at, updatedAt: at, archivedAt: null };
      db.rewards.push(reward);
      return json(200, rewardDto(reward));
    }

    match = /^\/api\/web\/rewards\/([^/]+)$/.exec(path);
    if (match && (method === "PATCH" || method === "DELETE")) {
      const reward = db.rewards.find((r) => r.id === decodeURIComponent(match?.[1] ?? ""));
      if (method === "DELETE") {
        if (!reward) return fail(404, "NOT_FOUND", "No such reward");
        reward.archivedAt ??= new Date().toISOString();
        return new Response(null, { status: 204 });
      }
      const fields = rewardFields(body);
      if (fields === null) return fail(400, "INVALID_BODY", "Bad reward body");
      if (!reward || reward.archivedAt !== null) return fail(404, "NOT_FOUND", "No such reward");
      Object.assign(reward, fields, { updatedAt: new Date().toISOString() });
      return json(200, rewardDto(reward));
    }

    match = /^\/api\/web\/devices\/([^/]+)\/revoke$/.exec(path);
    if (match) {
      const device = db.devices.find((d) => d.id === decodeURIComponent(match?.[1] ?? ""));
      if (!device) return fail(404, "NOT_FOUND", "No such device");
      device.revokedAt = new Date().toISOString();
      return new Response(null, { status: 204 });
    }

    return fail(404, "NOT_FOUND", "No such route");
  }

  /** A fetch function: /api/web/* goes to the mock, everything else to [fallback]. */
  return function mockFetch(fallback: typeof fetch): typeof fetch {
    return async (input, init) => {
      // Resolve a relative path first: Request() in Node (tests) needs an absolute URL.
      const href = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      const url = new URL(href, window.location.origin);
      if (url.origin !== window.location.origin || !url.pathname.startsWith("/api/web/")) return fallback(input, init);
      const request = new Request(url, init);
      let body: Json = {};
      if (request.method !== "GET" && request.method !== "HEAD") {
        try {
          const text = await request.text();
          body = text === "" ? {} : (JSON.parse(text) as Json);
        } catch {
          return fail(400, "INVALID_BODY", "Not JSON");
        }
      }
      return handle(request.method, url.pathname, url.searchParams, request.headers, body);
    };
  };
}

/** Replaces window.fetch for /api/web/* with the mock (dev only, see main.tsx). */
export function installMockApi(): void {
  const db = createMockDb();
  const login = readLogin();
  db.loggedIn = login !== null;
  db.role = login ?? "owner";
  const original = window.fetch.bind(window);
  window.fetch = createMockHandler(db)(original);
  console.info("Homework Buddy: mock API is on (fake data). Add ?mock=0 to the address to turn it off.");
}
