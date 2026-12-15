// OWNER: server-ai. The only place that calls Claude (port of core/ai/ClaudeClient.kt).
//
// - Model: always claude-haiku-5-5 (the user's rule). It is a constant on purpose: no setting,
//   no request field and no fallback can switch to another model.
// - No temperature, top_p or top_k (the API returns 400 for them). No thinking setting:
//   Haiku 5.5 runs adaptive thinking by default; effort is "low".
// - It never throws. Errors come back as an ErrorCode.
import Anthropic, { APIConnectionError, APIError, InternalServerError, RateLimitError, RequestTimeoutError } from "@anthropic-ai/sdk";
import type { ImageBlockParam, Message, MessageCreateParamsNonStreaming } from "@anthropic-ai/sdk/resources/messages";
import type { z } from "zod";
import type { ErrorCode } from "../../shared/api";
import type { Env } from "../env";
import { HAIKU_5_5 } from "./cost";
import type { JsonSchema } from "./schemas";

export const MODEL = HAIKU_5_5;

/** Per request: a non-streaming answer can take long (4 lesson pages), and one SDK retry is enough. */
export const REQUEST_OPTIONS = { timeout: 120_000, maxRetries: 1 } as const;

export type Effort = "low" | "medium" | "high" | "xhigh" | "max";

/**
 * A new client for each request (Workers do not share I/O objects between requests).
 * Tests and other callers pass their own client in `anthropic`.
 */
export function anthropicFor(opts: { env: Pick<Env, "ANTHROPIC_API_KEY" | "ANTHROPIC_BASE_URL">; anthropic?: Anthropic }): Anthropic {
  if (opts.anthropic) return opts.anthropic;
  return new Anthropic({
    apiKey: opts.env.ANTHROPIC_API_KEY,
    // null (not undefined) so the SDK does not read process.env: then it uses api.anthropic.com.
    baseURL: opts.env.ANTHROPIC_BASE_URL?.trim() || null,
  });
}

export interface StructuredRequest {
  system: string;
  /** Image sources in the order Claude must see them. The Worker sends signed URLs; eval/ sends base64. */
  images: ImageBlockParam["source"][];
  text: string;
  schema: JsonSchema;
  maxTokens: number;
  /** Always "low" in the Worker. Only eval/ may try another value (like ReadingEvalTest did). */
  effort?: Effort;
}

/** One user message: the images first, the text block last. */
export function buildParams(req: StructuredRequest): MessageCreateParamsNonStreaming {
  return {
    model: MODEL,
    max_tokens: req.maxTokens,
    system: req.system,
    messages: [
      {
        role: "user",
        content: [
          ...req.images.map((source) => ({ type: "image" as const, source })),
          { type: "text" as const, text: req.text },
        ],
      },
    ],
    output_config: { effort: req.effort ?? "low", format: { type: "json_schema", schema: req.schema } },
  };
}

/** The result of one call. Tokens are 0 when there was no answer. model = the model that answered. */
export type ClaudeOutcome<T> =
  | { ok: true; result: T; inputTokens: number; outputTokens: number; model: string }
  | { ok: false; code: ErrorCode; message: string; inputTokens: number; outputTokens: number; model: string | null };

/** Sends the request and checks the answer against `resultSchema`. Never throws. */
export async function callStructured<T>(
  client: Anthropic,
  params: MessageCreateParamsNonStreaming,
  resultSchema: z.ZodType<T>,
): Promise<ClaudeOutcome<T>> {
  let message: Message;
  try {
    message = await client.messages.create(params, REQUEST_OPTIONS);
  } catch (err) {
    const code = codeForError(err);
    // Only the error name, the status and our code. Never the message: it can contain the request.
    console.warn("ai_call_failed", errorName(err), err instanceof APIError ? (err.status ?? 0) : 0, code);
    return { ok: false, code, message: MESSAGES[code], inputTokens: 0, outputTokens: 0, model: null };
  }
  return readMessage(message, resultSchema);
}

/** Port of ClaudeClient.readMessage: stop reason first, then only the text blocks, then JSON + zod. */
export function readMessage<T>(message: Message, resultSchema: z.ZodType<T>): ClaudeOutcome<T> {
  const inputTokens = message.usage?.input_tokens ?? 0;
  const outputTokens = message.usage?.output_tokens ?? 0;
  const model = message.model;
  const fail = (code: ErrorCode): ClaudeOutcome<T> => ({ ok: false, code, message: MESSAGES[code], inputTokens, outputTokens, model });
  // Check the stop reason first: after a refusal or a cut-off, the text is not valid JSON.
  if (message.stop_reason === "refusal") return fail("AI_REFUSED");
  if (message.stop_reason === "max_tokens") return fail("AI_TRUNCATED");
  // Only text blocks hold the answer. Thinking blocks are skipped.
  const text = message.content
    .filter((block) => block.type === "text")
    .map((block) => block.text)
    .join("");
  if (text.trim() === "") return fail("AI_BAD_RESPONSE");
  let json: unknown;
  try {
    json = JSON.parse(text);
  } catch {
    return fail("AI_BAD_RESPONSE");
  }
  const parsed = resultSchema.safeParse(json);
  if (!parsed.success) return fail("AI_BAD_RESPONSE");
  return { ok: true, result: parsed.data, inputTokens, outputTokens, model };
}

/**
 * Maps an SDK error to our code (CONTRACT §5). Subclasses come before their parents.
 * - 429 → AI_RATE_LIMITED.
 * - 5xx (529 overloaded, 503, 504 are subclasses of InternalServerError), overloaded_error,
 *   408, connection errors and timeouts → AI_BUSY.
 * - The Console spend limit (429 with error_code enforced_spend_limit_reached) or no credit left
 *   (billing_error) → BUDGET_EXCEEDED. Checked first: the spend limit error is a RateLimitError.
 *   Why: the web then shows the real reason, not "answer could not be read".
 * - Anything else (400, 401, 403, 404, our own bugs) → AI_BAD_RESPONSE.
 */
export function codeForError(err: unknown): ErrorCode {
  if (err instanceof APIError && (err.errorCode === "enforced_spend_limit_reached" || err.type === "billing_error")) {
    return "BUDGET_EXCEEDED";
  }
  if (err instanceof RateLimitError) return "AI_RATE_LIMITED";
  if (err instanceof InternalServerError) return "AI_BUSY";
  if (err instanceof APIConnectionError) return "AI_BUSY"; // also APIConnectionTimeoutError
  if (err instanceof RequestTimeoutError) return "AI_BUSY";
  if (err instanceof APIError) {
    if (err.status === 429) return "AI_RATE_LIMITED";
    if (typeof err.status === "number" && err.status >= 500) return "AI_BUSY";
    if (err.type === "overloaded_error" || err.type === "timeout_error") return "AI_BUSY";
  }
  return "AI_BAD_RESPONSE";
}

function errorName(err: unknown): string {
  return err instanceof Error ? err.constructor.name || err.name : typeof err;
}

/** Short messages for logs and the web. Never child text. */
export const MESSAGES: Record<ErrorCode, string> = {
  UNAUTHENTICATED: "Not signed in",
  DEVICE_REVOKED: "Device revoked",
  FORBIDDEN: "Forbidden",
  INVALID_BODY: "Invalid request body",
  NOT_FOUND: "Not found",
  PHOTO_MISSING: "A photo is not uploaded yet",
  ALREADY_DECIDED: "Already decided",
  TASK_RUNNING: "This task is still running",
  BUDGET_EXCEEDED: "The AI budget is used up",
  AI_RATE_LIMITED: "Claude rate limit",
  AI_BUSY: "Claude is busy or did not answer in time",
  AI_REFUSED: "Claude refused the request",
  AI_TRUNCATED: "Claude's answer was cut off",
  AI_BAD_RESPONSE: "Claude's answer could not be read",
  INTERNAL: "Server error",
  RATE_LIMITED: "Too many tries",
  TOO_MANY_EDITS: "Too many edited items",
  ALREADY_FLAGGED: "Already flagged",
  NOT_PENDING: "Not waiting for review",
};
