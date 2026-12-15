import type { Context } from "hono";
import type { ContentfulStatusCode } from "hono/utils/http-status";
import type { ErrorCode } from "../../shared/api";

/** HTTP status for each error code (CONTRACT.md). */
export const ERROR_STATUS: Record<ErrorCode, ContentfulStatusCode> = {
  UNAUTHENTICATED: 401,
  DEVICE_REVOKED: 401,
  FORBIDDEN: 403,
  INVALID_BODY: 400,
  NOT_FOUND: 404,
  PHOTO_MISSING: 409,
  ALREADY_DECIDED: 409,
  TASK_RUNNING: 409,
  BUDGET_EXCEEDED: 429,
  AI_RATE_LIMITED: 429,
  AI_BUSY: 503,
  AI_REFUSED: 422,
  AI_TRUNCATED: 502,
  AI_BAD_RESPONSE: 502,
  INTERNAL: 500,
  RATE_LIMITED: 429,
  TOO_MANY_EDITS: 422,
  ALREADY_FLAGGED: 409,
  NOT_PENDING: 409,
};

/** Answers the error envelope `{ code, message, ...extra }` with the status of the code. */
export function fail(c: Context, code: ErrorCode, message: string, extra: Record<string, unknown> = {}) {
  return c.json({ code, message, ...extra }, ERROR_STATUS[code]);
}
