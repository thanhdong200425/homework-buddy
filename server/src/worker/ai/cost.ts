// OWNER: server-ai. Port of core/ai/CostTable.kt.
// - Cost of one Claude call in micro-USD (1 USD = 1,000,000 micro-USD), so the math stays in whole numbers.
// - Thinking tokens are billed as output. They are already inside output_tokens.
// - We do not use prompt caching, so cache tokens are not part of this table.

export const HAIKU_5_5 = "claude-haiku-5-5";

/** Haiku 5.5 has two price levels. A prompt above this size uses the higher prices. */
export const HAIKU_5_5_LONG_PROMPT_TOKENS = 100_000;

const TOKENS_PER_PRICE_UNIT = 1_000_000;

// Micro-USD per 1M tokens. $0.10 = 100,000 micro-USD.
const HAIKU_5_5_INPUT = 100_000;
const HAIKU_5_5_OUTPUT = 500_000;
const HAIKU_5_5_LONG_INPUT = 500_000;
const HAIKU_5_5_LONG_OUTPUT = 2_500_000;

export function costMicroUsd(model: string, inputTokens: number, outputTokens: number): number {
  if (model !== HAIKU_5_5) return 0; // Same as Kotlin: no price for another model.
  const long = inputTokens > HAIKU_5_5_LONG_PROMPT_TOKENS;
  const inputPrice = long ? HAIKU_5_5_LONG_INPUT : HAIKU_5_5_INPUT;
  const outputPrice = long ? HAIKU_5_5_LONG_OUTPUT : HAIKU_5_5_OUTPUT;
  return roundedCost(inputTokens * inputPrice + outputTokens * outputPrice);
}

/**
 * Rounds to the nearest micro-USD (half up), with integer math like Kotlin's Long division.
 * The product stays far below 2^53 for any real token count (1M tokens × 2.5M = 2.5e12).
 */
function roundedCost(tokensTimesPrice: number): number {
  return Math.floor((tokensTimesPrice + TOKENS_PER_PRICE_UNIT / 2) / TOKENS_PER_PRICE_UNIT);
}
