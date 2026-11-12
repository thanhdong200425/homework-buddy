package com.dong.homeworkbuddy.core.ai

/**
 * Estimated cost of one Claude call, in micro-USD (1 USD = 1,000,000 micro-USD).
 *
 * - Prices are per 1 million tokens. We store them in micro-USD so the math stays in whole numbers.
 * - Thinking tokens are billed as output. They are already inside `output_tokens`.
 * - We do not use prompt caching, so cache tokens are not part of this table.
 */
object CostTable {
    const val HAIKU_5_5 = "claude-haiku-5-5"

    /** Haiku 5.5 has two price levels. A prompt above this size uses the higher prices. */
    const val HAIKU_5_5_LONG_PROMPT_TOKENS = 100_000L

    private const val TOKENS_PER_PRICE_UNIT = 1_000_000L

    // Micro-USD per 1M tokens. $0.10 = 100,000 micro-USD.
    private const val HAIKU_5_5_INPUT = 100_000L
    private const val HAIKU_5_5_OUTPUT = 500_000L
    private const val HAIKU_5_5_LONG_INPUT = 500_000L
    private const val HAIKU_5_5_LONG_OUTPUT = 2_500_000L

    fun costMicroUsd(model: String, inputTokens: Long, outputTokens: Long): Long = when (model) {
        HAIKU_5_5 -> {
            val long = inputTokens > HAIKU_5_5_LONG_PROMPT_TOKENS
            val inputPrice = if (long) HAIKU_5_5_LONG_INPUT else HAIKU_5_5_INPUT
            val outputPrice = if (long) HAIKU_5_5_LONG_OUTPUT else HAIKU_5_5_OUTPUT
            roundedCost(inputTokens * inputPrice + outputTokens * outputPrice)
        }

        // TODO: add a price when the app uses another model. Until then the cost screen shows 0.
        else -> 0L
    }

    /** Rounds to the nearest micro-USD. One token of Haiku input costs only 0.1 micro-USD. */
    private fun roundedCost(tokensTimesPrice: Long): Long =
        (tokensTimesPrice + TOKENS_PER_PRICE_UNIT / 2) / TOKENS_PER_PRICE_UNIT
}
