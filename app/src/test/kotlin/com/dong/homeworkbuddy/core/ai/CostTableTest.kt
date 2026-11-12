package com.dong.homeworkbuddy.core.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class CostTableTest {
    @Test
    fun haikuShortPromptUsesLowPrices() {
        // 2,000 × $0.10/M = 200 micro-USD. 300 × $0.50/M = 150 micro-USD.
        assertEquals(350L, CostTable.costMicroUsd("claude-haiku-5-5", inputTokens = 2_000, outputTokens = 300))
    }

    @Test
    fun haikuPromptOfExactly100kTokensStillUsesLowPrices() {
        // 100,000 × $0.10/M = 10,000. 1,000 × $0.50/M = 500.
        assertEquals(10_500L, CostTable.costMicroUsd("claude-haiku-5-5", inputTokens = 100_000, outputTokens = 1_000))
    }

    @Test
    fun haikuLongPromptUsesHighPricesForInputAndOutput() {
        // 100,001 × $0.50/M = 50,000.5. 1,000 × $2.50/M = 2,500. Total 52,500.5, rounded to 52,501.
        assertEquals(52_501L, CostTable.costMicroUsd("claude-haiku-5-5", inputTokens = 100_001, outputTokens = 1_000))
    }

    @Test
    fun costIsRoundedToNearestMicroUsd() {
        // 4 input tokens = 0.4 micro-USD → 0. 5 input tokens = 0.5 micro-USD → 1.
        assertEquals(0L, CostTable.costMicroUsd("claude-haiku-5-5", inputTokens = 4, outputTokens = 0))
        assertEquals(1L, CostTable.costMicroUsd("claude-haiku-5-5", inputTokens = 5, outputTokens = 0))
    }

    @Test
    fun unknownModelCostsZero() {
        assertEquals(0L, CostTable.costMicroUsd("some-other-model", inputTokens = 2_000, outputTokens = 300))
    }
}
