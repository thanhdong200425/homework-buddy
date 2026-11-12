// Fake Anthropic client for the AI tests: only messages.create. It records every call.
import type Anthropic from "@anthropic-ai/sdk";
import type { Message, MessageCreateParamsNonStreaming } from "@anthropic-ai/sdk/resources/messages";

export interface FakeCall {
  params: MessageCreateParamsNonStreaming;
  options: unknown;
}

export type FakeHandler = (params: MessageCreateParamsNonStreaming) => Message | Promise<Message>;

export function fakeAnthropic(handler: FakeHandler) {
  const calls: FakeCall[] = [];
  const client = {
    messages: {
      create: async (params: MessageCreateParamsNonStreaming, options: unknown) => {
        calls.push({ params, options });
        return handler(params);
      },
    },
  };
  return { client: client as unknown as Anthropic, calls };
}

/**
 * A Claude answer with one (empty) thinking block and one text block.
 * `body` is JSON-encoded unless it is already a string.
 */
export function message(
  body: unknown,
  opts: { stopReason?: Message["stop_reason"]; inputTokens?: number; outputTokens?: number; model?: string; noText?: boolean } = {},
): Message {
  const text = typeof body === "string" ? body : JSON.stringify(body);
  const content: unknown[] = [{ type: "thinking", thinking: "", signature: "sig" }];
  if (!opts.noText) content.push({ type: "text", text, citations: null });
  return {
    id: "msg_test",
    type: "message",
    role: "assistant",
    model: opts.model ?? "claude-haiku-5-5",
    content,
    stop_reason: opts.stopReason ?? "end_turn",
    stop_sequence: null,
    stop_details: null,
    usage: {
      input_tokens: opts.inputTokens ?? 1000,
      output_tokens: opts.outputTokens ?? 200,
      cache_creation: null,
      cache_creation_input_tokens: null,
      cache_read_input_tokens: null,
      inference_geo: null,
      output_tokens_details: null,
      server_tool_use: null,
      service_tier: null,
      speed: null,
    },
  } as unknown as Message;
}

export const READ_RESULT = {
  imageQuality: "CLEAR",
  passageText: "",
  questions: [
    {
      label: "Bài 1a",
      type: "ARITHMETIC",
      taskText: "27 + 18 = ?",
      answerLines: ["27 + 18 = 35"],
      math: { left: "27", op: "+", right: "18", result: "35", blank: "RESULT" },
      unsure: [],
    },
  ],
};

export const GRADE_RESULT = {
  verdict: "INCORRECT",
  messageForKid: "Em xem lại hàng đơn vị nhé.",
  hints: ["Gợi ý 1", "Gợi ý 2", "Gợi ý 3"],
  cannotGradeReason: "",
};

export const REVIEW_GRADE = { verdict: "CORRECT", messageForKid: "Đúng rồi!", cannotGradeReason: "" };

export const LESSON_TEXT =
  "Bài 1: Cây bàng\nGiữa sân trường em có một cây bàng rất to.\nMùa thu, lá bàng chuyển sang màu đỏ.";

export function lessonItem(question: string, sourceQuote: string, origin: "BOOK" | "GENERATED" = "GENERATED") {
  return { question, answer: "Màu đỏ.", hint: "Em nhớ lại đoạn nói về mùa thu nhé.", criteria: "Nói được màu đỏ.", sourceQuote, origin };
}
