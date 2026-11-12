// The Claude client: request shape, answer handling and SDK error codes (no network).
import Anthropic, {
  APIConnectionError,
  APIConnectionTimeoutError,
  APIError,
  BadRequestError,
  InternalServerError,
  OverloadedError,
  RateLimitError,
  ServiceUnavailableError,
} from "@anthropic-ai/sdk";
import { describe, expect, it } from "vitest";
import { GradeResult, ReadResult } from "../../src/shared/api";
import { anthropicFor, buildParams, callStructured, codeForError, MODEL, readMessage, REQUEST_OPTIONS } from "../../src/worker/ai/client";
import { SCHEMAS } from "../../src/worker/ai/schemas";
import { fakeAnthropic, GRADE_RESULT, message, READ_RESULT } from "./fake-anthropic";

const headers = new Headers();
const body = (type: string) => ({ type: "error", error: { type, message: "x" } });

describe("buildParams", () => {
  const params = buildParams({
    system: "SYSTEM",
    images: [
      { type: "url", url: "https://x/img/a" },
      { type: "url", url: "https://x/img/b" },
    ],
    text: "PROMPT",
    schema: SCHEMAS.read,
    maxTokens: 12000,
  });

  it("uses claude-haiku-5-5, effort low and the static json_schema", () => {
    expect(MODEL).toBe("claude-haiku-5-5");
    expect(params.model).toBe("claude-haiku-5-5");
    expect(params.max_tokens).toBe(12000);
    expect(params.system).toBe("SYSTEM");
    expect(params.output_config).toEqual({ effort: "low", format: { type: "json_schema", schema: SCHEMAS.read } });
  });

  it("puts the url images first, in order, and the text block last", () => {
    expect(params.messages).toEqual([
      {
        role: "user",
        content: [
          { type: "image", source: { type: "url", url: "https://x/img/a" } },
          { type: "image", source: { type: "url", url: "https://x/img/b" } },
          { type: "text", text: "PROMPT" },
        ],
      },
    ]);
  });

  it("sends no temperature, top_p, top_k or thinking", () => {
    for (const key of ["temperature", "top_p", "top_k", "thinking", "stream"]) expect(params).not.toHaveProperty(key);
  });

  it("request options: 120 s timeout and 1 retry", () => {
    expect(REQUEST_OPTIONS).toEqual({ timeout: 120_000, maxRetries: 1 });
  });
});

describe("readMessage", () => {
  it("reads only the text blocks (thinking is skipped)", () => {
    const outcome = readMessage(message(READ_RESULT, { inputTokens: 10, outputTokens: 20, model: "claude-haiku-5-5" }), ReadResult);
    expect(outcome).toEqual({ ok: true, result: READ_RESULT, inputTokens: 10, outputTokens: 20, model: "claude-haiku-5-5" });
  });

  it("joins several text blocks", () => {
    const m = message("", { noText: true });
    const json = JSON.stringify(GRADE_RESULT);
    (m.content as unknown[]).push({ type: "text", text: json.slice(0, 10), citations: null }, { type: "text", text: json.slice(10), citations: null });
    expect(readMessage(m, GradeResult)).toMatchObject({ ok: true, result: GRADE_RESULT });
  });

  it("refusal → AI_REFUSED, checked before the text", () => {
    expect(readMessage(message(GRADE_RESULT, { stopReason: "refusal" }), GradeResult)).toMatchObject({ ok: false, code: "AI_REFUSED", inputTokens: 1000, outputTokens: 200 });
  });

  it("max_tokens → AI_TRUNCATED", () => {
    expect(readMessage(message('{"verdict":"COR', { stopReason: "max_tokens" }), GradeResult)).toMatchObject({ ok: false, code: "AI_TRUNCATED" });
  });

  it("bad JSON, wrong shape or no text block → AI_BAD_RESPONSE", () => {
    expect(readMessage(message("not json"), GradeResult)).toMatchObject({ ok: false, code: "AI_BAD_RESPONSE" });
    expect(readMessage(message({ verdict: "MAYBE" }), GradeResult)).toMatchObject({ ok: false, code: "AI_BAD_RESPONSE" });
    expect(readMessage(message("", { noText: true }), GradeResult)).toMatchObject({ ok: false, code: "AI_BAD_RESPONSE" });
    expect(readMessage(message("   "), GradeResult)).toMatchObject({ ok: false, code: "AI_BAD_RESPONSE" });
  });
});

describe("codeForError", () => {
  it("429 → AI_RATE_LIMITED", () => {
    expect(codeForError(new RateLimitError(429, body("rate_limit_error"), "x", headers))).toBe("AI_RATE_LIMITED");
  });

  it("5xx, overloaded, connection errors and timeouts → AI_BUSY", () => {
    expect(codeForError(new InternalServerError(500, body("api_error"), "x", headers))).toBe("AI_BUSY");
    expect(codeForError(new ServiceUnavailableError(503, body("api_error"), "x", headers))).toBe("AI_BUSY");
    expect(codeForError(new OverloadedError(529, body("overloaded_error"), "x", headers))).toBe("AI_BUSY");
    expect(codeForError(APIError.generate(529, body("overloaded_error"), "x", headers))).toBe("AI_BUSY");
    expect(codeForError(APIError.generate(502, body("api_error"), "x", headers))).toBe("AI_BUSY");
    expect(codeForError(APIError.generate(408, body("timeout_error"), "x", headers))).toBe("AI_BUSY");
    expect(codeForError(new APIConnectionError({ message: "down" }))).toBe("AI_BUSY");
    expect(codeForError(new APIConnectionTimeoutError())).toBe("AI_BUSY");
  });

  it("Console spend limit or no credit → BUDGET_EXCEEDED", () => {
    const spendLimit = {
      type: "error",
      error: { type: "rate_limit_error", message: "x", details: { error_code: "enforced_spend_limit_reached" } },
    };
    expect(codeForError(APIError.generate(429, spendLimit, "x", headers))).toBe("BUDGET_EXCEEDED");
    expect(codeForError(APIError.generate(400, body("billing_error"), "x", headers))).toBe("BUDGET_EXCEEDED");
    // A normal 429 stays a rate limit.
    expect(codeForError(APIError.generate(429, body("rate_limit_error"), "x", headers))).toBe("AI_RATE_LIMITED");
  });

  it("other errors → AI_BAD_RESPONSE", () => {
    expect(codeForError(new BadRequestError(400, body("invalid_request_error"), "x", headers))).toBe("AI_BAD_RESPONSE");
    expect(codeForError(APIError.generate(401, body("authentication_error"), "x", headers))).toBe("AI_BAD_RESPONSE");
    expect(codeForError(new TypeError("boom"))).toBe("AI_BAD_RESPONSE");
    expect(codeForError("a string")).toBe("AI_BAD_RESPONSE");
  });
});

describe("callStructured", () => {
  const params = buildParams({ system: "S", images: [], text: "T", schema: SCHEMAS.grade, maxTokens: 4000 });

  it("passes the request options to messages.create", async () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    const outcome = await callStructured(fake.client, params, GradeResult);
    expect(outcome.ok).toBe(true);
    expect(fake.calls).toHaveLength(1);
    expect(fake.calls[0]?.options).toEqual({ timeout: 120_000, maxRetries: 1 });
  });

  it("an SDK error becomes a code with 0 tokens (never throws)", async () => {
    const fake = fakeAnthropic(() => {
      throw new RateLimitError(429, body("rate_limit_error"), "x", headers);
    });
    expect(await callStructured(fake.client, params, GradeResult)).toEqual({
      ok: false,
      code: "AI_RATE_LIMITED",
      message: expect.any(String),
      inputTokens: 0,
      outputTokens: 0,
      model: null,
    });
  });
});

describe("anthropicFor", () => {
  it("uses the test client when there is one", () => {
    const fake = fakeAnthropic(() => message(GRADE_RESULT));
    expect(anthropicFor({ env: { ANTHROPIC_API_KEY: "k" }, anthropic: fake.client })).toBe(fake.client);
  });

  it("builds a real client with ANTHROPIC_BASE_URL when it is set", () => {
    const client = anthropicFor({ env: { ANTHROPIC_API_KEY: "k", ANTHROPIC_BASE_URL: "http://10.0.2.2:8788" } });
    expect(client).toBeInstanceOf(Anthropic);
    expect(client.baseURL).toBe("http://10.0.2.2:8788");
  });

  it("uses the normal API when ANTHROPIC_BASE_URL is empty or missing", () => {
    expect(anthropicFor({ env: { ANTHROPIC_API_KEY: "k", ANTHROPIC_BASE_URL: "" } }).baseURL).toBe("https://api.anthropic.com");
    expect(anthropicFor({ env: { ANTHROPIC_API_KEY: "k" } }).baseURL).toBe("https://api.anthropic.com");
  });
});
