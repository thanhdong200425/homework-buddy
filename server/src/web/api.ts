// The only HTTP path from the dashboard to the Worker (/api/web/*).
// - Every answer is parsed with the zod schemas of src/shared. A wrong shape is an error, not a crash.
// - Writes send `X-HB: 1` and JSON (CSRF rule in CONTRACT.md §2). The browser adds `Origin` itself.
// - A 401 anywhere calls the unauthorized handler (the app sends the user to /login).
// - Nothing here throws a raw error: every failure becomes an ApiError with a `kind`.

import { z } from "zod";
import { AlreadyDecidedBody, DecisionAnswer, ErrorBody } from "../shared/api";
import type { ChangeEntry, DecisionItem, ErrorCode, ReviewOrigin } from "../shared/api";
import {
  AiUsageReport,
  AppEventList,
  AuthConfig,
  CheckSessionDetail,
  DeviceList,
  GoogleLoginRequest,
  HelpDetail,
  HelpList,
  KidReviewQueue,
  KidRewards,
  LessonDetail,
  LessonList,
  Me,
  OpenFlag,
  Overview,
  PasswordLoginRequest,
  ProfileList,
  ReviewSessionDetail,
  RewardDto,
  SessionList,
  Stats,
  WebApproveRequest,
  WebFlagRequest,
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
  WebRewardCreate,
  WebRewardUpdate,
  WebSimilarAnswer,
  WebSimilarRequest,
  WebVariantDecide,
} from "../shared/web-api";
import type { FlagCategory, WebRole } from "../shared/web-api";

export type ApiErrorKind =
  | "network" // no answer (offline, DNS, connection reset)
  | "unauthorized" // 401: not logged in or session ended
  | "forbidden" // 403: CSRF check or wrong account
  | "not_found" // 404
  | "already_decided" // 409 ALREADY_DECIDED: the tablet (or another tab) decided first
  | "conflict" // other 409
  | "invalid" // 400, or a body that fails our own zod check before sending
  | "server" // 5xx, 429 and other statuses
  | "bad_response"; // 2xx with a body that does not match the schema

export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status: number | null;
  readonly code: ErrorCode | null;
  /**
   * The `code` string of the error body, also when it is not in ERROR_CODES (for example the
   * Grok Bot codes TOO_MANY_EDITS, ALREADY_FLAGGED, NOT_PENDING). null when the body has no code.
   */
  readonly rawCode: string | null;
  /** The decision that won, for kind "already_decided". */
  readonly winner: ChangeEntry | null;

  constructor(
    kind: ApiErrorKind,
    message: string,
    options: { status?: number | null; code?: ErrorCode | null; rawCode?: string | null; winner?: ChangeEntry | null } = {},
  ) {
    super(message);
    this.name = "ApiError";
    this.kind = kind;
    this.status = options.status ?? null;
    this.code = options.code ?? null;
    this.rawCode = options.rawCode ?? options.code ?? null;
    this.winner = options.winner ?? null;
  }
}

export function isApiError(value: unknown): value is ApiError {
  return value instanceof ApiError;
}

/** Any thrown value as an ApiError (for code that catches unknown errors). */
export function toApiError(value: unknown): ApiError {
  if (value instanceof ApiError) return value;
  return new ApiError("network", value instanceof Error ? value.name : "Unknown error");
}

// ---------- 401 handler ----------

let unauthorizedHandler: () => void = () => {
  if (window.location.pathname !== "/login") window.location.assign("/login");
};

/** The app sets this to a router navigation. Returns a function that puts the old handler back. */
export function setUnauthorizedHandler(handler: () => void): () => void {
  const previous = unauthorizedHandler;
  unauthorizedHandler = handler;
  return () => {
    unauthorizedHandler = previous;
  };
}

// ---------- Core request ----------

type Method = "GET" | "POST" | "PUT" | "PATCH" | "DELETE";

interface RequestOptions {
  /** Do not call the 401 handler (the login call answers 401 for a wrong account). */
  noRedirect?: boolean;
}

async function send(method: Method, path: string, body: unknown, options: RequestOptions): Promise<Response> {
  const init: RequestInit =
    method === "GET"
      ? { method, credentials: "same-origin", headers: { Accept: "application/json" } }
      : {
          method,
          credentials: "same-origin",
          headers: { "Content-Type": "application/json", "X-HB": "1", Accept: "application/json" },
          body: JSON.stringify(body ?? {}),
        };
  let response: Response;
  try {
    // globalThis.fetch is read at call time, so tests and the mock mode can replace it.
    response = await globalThis.fetch(path, init);
  } catch (error) {
    throw new ApiError("network", error instanceof Error ? error.name : "Network error");
  }
  if (response.ok) return response;
  throw await errorFrom(response, options);
}

async function errorFrom(response: Response, options: RequestOptions): Promise<ApiError> {
  const status = response.status;
  let json: unknown = null;
  try {
    json = await response.json();
  } catch {
    // Not JSON (for example an HTML error page). Keep json = null.
  }
  const parsed = ErrorBody.safeParse(json);
  const code = parsed.success ? parsed.data.code : null;
  const message = parsed.success ? parsed.data.message : `HTTP ${status}`;
  const rawCode =
    typeof json === "object" && json !== null && "code" in json && typeof (json as { code: unknown }).code === "string"
      ? (json as { code: string }).code
      : null;

  if (status === 401) {
    if (!options.noRedirect) unauthorizedHandler();
    return new ApiError("unauthorized", message, { status, code, rawCode });
  }
  if (status === 409 && code === "ALREADY_DECIDED") {
    const decided = AlreadyDecidedBody.safeParse(json);
    return new ApiError("already_decided", message, {
      status,
      code,
      winner: decided.success ? decided.data.winner : null,
    });
  }
  if (status === 403) return new ApiError("forbidden", message, { status, code, rawCode });
  if (status === 404) return new ApiError("not_found", message, { status, code, rawCode });
  if (status === 409) return new ApiError("conflict", message, { status, code, rawCode });
  if (status === 400) return new ApiError("invalid", message, { status, code, rawCode });
  return new ApiError("server", message, { status, code, rawCode });
}

async function parseBody<T>(response: Response, schema: z.ZodType<T>): Promise<T> {
  let json: unknown;
  try {
    json = await response.json();
  } catch {
    throw new ApiError("bad_response", "Answer is not JSON", { status: response.status });
  }
  const parsed = schema.safeParse(json);
  if (!parsed.success) {
    // Only the field paths, never the values (they can contain child text).
    const paths = parsed.error.issues.map((issue) => issue.path.join(".")).slice(0, 5);
    console.warn("api_bad_response", response.url, paths);
    throw new ApiError("bad_response", "Answer does not match the schema", { status: response.status });
  }
  return parsed.data;
}

/** Checks a request body with its schema before sending, so we never send a body the server rejects. */
function checked<T>(schema: z.ZodType<T>, body: unknown): T {
  const parsed = schema.safeParse(body);
  if (!parsed.success) throw new ApiError("invalid", "Request body does not match the schema");
  return parsed.data;
}

async function get<T>(path: string, schema: z.ZodType<T>): Promise<T> {
  const response = await send("GET", path, undefined, {});
  return parseBody(response, schema);
}

async function write<T>(
  method: Exclude<Method, "GET">,
  path: string,
  body: unknown,
  schema: z.ZodType<T>,
  options: RequestOptions = {},
): Promise<T> {
  const response = await send(method, path, body, options);
  return parseBody(response, schema);
}

/** A write whose body is checked with [bodySchema] first. Async, so a bad body rejects (never throws). */
async function writeChecked<T>(
  method: Exclude<Method, "GET">,
  path: string,
  bodySchema: z.ZodType,
  body: unknown,
  schema: z.ZodType<T>,
  options: RequestOptions = {},
): Promise<T> {
  return write(method, path, checked(bodySchema, body), schema, options);
}

/** A write that answers 204 (no body). */
async function writeNoContent(path: string, body: unknown = {}, method: Exclude<Method, "GET"> = "POST"): Promise<void> {
  await send(method, path, body, {});
}

const seg = encodeURIComponent;

/** The role of a session. An older server sends no role: that is the owner. */
export function roleOf(me: { role?: WebRole | undefined }): WebRole {
  return me.role ?? "owner";
}

/** Approve answered 422 TOO_MANY_EDITS: Grok Bot changed more than 1/3 of the items (CONTRACT.md §21). */
export function isTooManyEdits(error: ApiError): boolean {
  return error.rawCode === "TOO_MANY_EDITS";
}

// ---------- Endpoints ----------

export type LessonStatusFilter = "PENDING_REVIEW" | "READY" | "REJECTED";
export type HelpStatusFilter = "OPEN" | "RESOLVED";

/** The body of POST /api/web/lessons/:id/similar (CONTRACT.md §16). */
export interface SimilarRequestBody {
  taskId: string;
  item: {
    question: string;
    answer: string;
    hint: string;
    criteria: string;
    sourceQuote: string;
    origin: z.infer<typeof ReviewOrigin>;
  };
  avoid: string[];
}

/** The body of POST /api/web/help/:id/explain (CONTRACT.md §16). */
export interface ExplainRequestBody {
  decisionId: string;
  mode: "WRITTEN" | "IN_PERSON";
  note: string;
}

export const api = {
  // Auth (server-core)
  authConfig: () => get("/api/web/auth/config", AuthConfig),
  login: (credential: string) =>
    writeChecked("POST", "/api/web/auth/google", GoogleLoginRequest, { credential }, Me, { noRedirect: true }),
  /**
   * Grok Bot sign-in with email + password (CONTRACT.md §21). 401 = wrong email or password,
   * 429 = locked for 15 min, 404 = the bot is off. No 401 redirect: the login page shows the error.
   */
  passwordLogin: (email: string, password: string) =>
    writeChecked("POST", "/api/web/auth/password", PasswordLoginRequest, { email, password }, Me, { noRedirect: true }),
  me: () => get("/api/web/auth/me", Me),
  logout: () => writeNoContent("/api/web/auth/logout"),

  // Overview and history
  overview: () => get("/api/web/overview", Overview),
  sessions: (profileId: string, before: string | null, limit = 20) => {
    const query = new URLSearchParams({ limit: String(limit) });
    if (before !== null) query.set("before", before);
    return get(`/api/web/kids/${seg(profileId)}/sessions?${query}`, SessionList);
  },
  stats: (profileId: string, weeks = 8) => get(`/api/web/kids/${seg(profileId)}/stats?weeks=${weeks}`, Stats),
  kidReviewQueue: (profileId: string) => get(`/api/web/kids/${seg(profileId)}/review-queue`, KidReviewQueue),
  checkSession: (id: string) => get(`/api/web/check-sessions/${seg(id)}`, CheckSessionDetail),
  reviewSession: (id: string) => get(`/api/web/review-sessions/${seg(id)}`, ReviewSessionDetail),

  // App-wide numbers
  aiUsage: (days = 30) => get(`/api/web/ai-usage?days=${days}`, AiUsageReport),
  appEvents: (limit = 100) => get(`/api/web/app-events?limit=${limit}`, AppEventList),

  // Lessons
  lessons: (status: LessonStatusFilter = "PENDING_REVIEW") => get(`/api/web/lessons?status=${status}`, LessonList),
  lesson: (id: string) => get(`/api/web/lessons/${seg(id)}`, LessonDetail),
  approveLesson: (id: string, body: { decisionId: string; title: string; subject: string; items: DecisionItem[] }) =>
    writeChecked("POST", `/api/web/lessons/${seg(id)}/approve`, WebApproveRequest, body, DecisionAnswer),
  rejectLesson: (id: string, decisionId: string) =>
    writeChecked("POST", `/api/web/lessons/${seg(id)}/reject`, WebRejectRequest, { decisionId }, DecisionAnswer),
  /**
   * "Tạo câu tương tự": the AI makes one new item from [body.item]. Not a decision: nothing is saved
   * on the lesson. The same taskId again answers the saved result (no second AI call).
   */
  similarItem: (lessonId: string, body: SimilarRequestBody) =>
    writeChecked("POST", `/api/web/lessons/${seg(lessonId)}/similar`, WebSimilarRequest, body, WebSimilarAnswer),
  generateReview: (lessonId: string, body: z.input<typeof WebGenerateReviewRequest>) =>
    writeChecked("POST", `/api/web/lessons/${seg(lessonId)}/generate-review`, WebGenerateReviewRequest, body, WebGenerateReviewAnswer),
  manageReview: (lessonId: string, itemId: string, body: z.input<typeof WebManageReviewRequest>) =>
    writeChecked("POST", `/api/web/lessons/${seg(lessonId)}/review-items/${seg(itemId)}`, WebManageReviewRequest, body, DecisionAnswer),
  /** "Duyệt" / "Bỏ" for a PENDING variant (CONTRACT.md §18). applied = false: it was decided already. */
  decideVariant: (variantId: string, body: z.input<typeof WebVariantDecide>) =>
    writeChecked("POST", `/api/web/review-variants/${seg(variantId)}`, WebVariantDecide, body, DecisionAnswer),

  /** "Cần anh/chị xem" on a PENDING_REVIEW lesson → 201 OpenFlag. 409 ALREADY_FLAGGED or NOT_PENDING. */
  flagLesson: (lessonId: string, body: { category: FlagCategory; note: string }) =>
    writeChecked("POST", `/api/web/lessons/${seg(lessonId)}/flag`, WebFlagRequest, body, OpenFlag),
  /** "Cần anh/chị xem" on a PENDING variant → 201 OpenFlag. 409 ALREADY_FLAGGED or NOT_PENDING. */
  flagVariant: (variantId: string, body: { category: FlagCategory; note: string }) =>
    writeChecked("POST", `/api/web/review-variants/${seg(variantId)}/flag`, WebFlagRequest, body, OpenFlag),

  // Help requests
  helpList: (status: HelpStatusFilter = "OPEN") => get(`/api/web/help?status=${status}`, HelpList),
  help: (id: string) => get(`/api/web/help/${seg(id)}`, HelpDetail),
  helpCorrect: (id: string, decisionId: string) =>
    writeChecked("POST", `/api/web/help/${seg(id)}/correct`, WebHelpCorrect, { decisionId }, DecisionAnswer),
  helpWrong: (id: string, decisionId: string, note: string) =>
    writeChecked("POST", `/api/web/help/${seg(id)}/wrong`, WebHelpWrong, { decisionId, note }, DecisionAnswer),
  helpRegrade: (id: string, decisionId: string, answer: string) =>
    writeChecked("POST", `/api/web/help/${seg(id)}/regrade`, WebHelpRegrade, { decisionId, answer }, DecisionAnswer),
  helpResolvePage: (id: string, decisionId: string, note: string) =>
    writeChecked("POST", `/api/web/help/${seg(id)}/resolve-page`, WebHelpResolvePage, { decisionId, note }, DecisionAnswer),
  /** Closes a REVIEW_EXPLAIN request: a written explanation, or "explained in person". */
  explainHelp: (helpId: string, body: ExplainRequestBody) =>
    writeChecked("POST", `/api/web/help/${seg(helpId)}/explain`, WebHelpExplain, body, DecisionAnswer),

  // Rewards (CONTRACT.md §15). Plain writes, not decisions: the browser makes the reward id, so a
  // retried create with the same id answers the saved row.
  kidRewards: (profileId: string) => get(`/api/web/kids/${seg(profileId)}/rewards`, KidRewards),
  createReward: (body: { id: string; profileId: string; emoji: string; title: string; streakDays: number }) =>
    writeChecked("POST", "/api/web/rewards", WebRewardCreate, body, RewardDto),
  updateReward: (id: string, body: { emoji: string; title: string; streakDays: number }) =>
    writeChecked("PATCH", `/api/web/rewards/${seg(id)}`, WebRewardUpdate, body, RewardDto),
  deleteReward: (id: string) => writeNoContent(`/api/web/rewards/${seg(id)}`, {}, "DELETE"),

  // Settings
  profiles: () => get("/api/web/profiles", ProfileList),
  updateProfile: (id: string, body: { decisionId: string; nickname: string; grade: number }) =>
    writeChecked("PATCH", `/api/web/profiles/${seg(id)}`, WebProfileUpdate, body, DecisionAnswer),
  setPin: (body: { decisionId: string; salt: string; hash: string; iterations: number }) =>
    writeChecked("PUT", "/api/web/pin", WebPinSet, body, DecisionAnswer),
  devices: () => get("/api/web/devices", DeviceList),
  revokeDevice: (id: string) => writeNoContent(`/api/web/devices/${seg(id)}/revoke`),

  /**
   * Why a photo did not load. An <img> cannot see the status code, so we ask once more with fetch.
   * "expired" = 404 (R2 deletes photos after 90 days). "error" = anything else.
   */
  photoProblem: async (url: string): Promise<"expired" | "error" | "ok"> => {
    try {
      const response = await globalThis.fetch(url, { credentials: "same-origin" });
      if (response.status === 404) return "expired";
      if (response.status === 401) {
        unauthorizedHandler();
        return "error";
      }
      return response.ok ? "ok" : "error";
    } catch {
      return "error";
    }
  },
};

export type Api = typeof api;
