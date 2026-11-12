package com.dong.homeworkbuddy.core.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.Timeout
import java.time.Duration

/**
 * Creates the SDK client.
 *
 * - The SDK retries 429, 5xx and network errors, with backoff.
 * - Timeouts are short on purpose: a child waits in front of the screen. On the emulator, a blocked
 *   connection with one 60 s timeout and 3 retries made the child wait 262 s before the error.
 *   Now the worst case is about 2 × (10 s connect) or 2 × 60 s for a slow answer.
 * - Some calls get a longer timeout per request ([ClaudeTimeouts.LONG_CALLS]), set in [ClaudeClient].
 * - [baseUrl] is only for tests and the debug mock server. The app uses the default Claude API URL.
 * - The caller checks that [apiKey] is not empty before it calls Claude.
 */
fun createAnthropicClient(apiKey: String, baseUrl: String? = null): AnthropicClient = AnthropicOkHttpClient.builder()
    .apiKey(apiKey)
    .maxRetries(MAX_RETRIES)
    .timeout(
        Timeout.builder()
            .connect(Duration.ofSeconds(10))
            .read(ClaudeTimeouts.DEFAULT)
            .write(Duration.ofSeconds(30))
            .request(ClaudeTimeouts.DEFAULT)
            .build(),
    )
    .apply { if (baseUrl != null) baseUrl(baseUrl) }
    .build()

private const val MAX_RETRIES = 1

/** Read and full-request timeouts for Claude calls. */
object ClaudeTimeouts {
    val DEFAULT: Duration = Duration.ofSeconds(60)

    /**
     * Reading up to 4 dense book pages and writing the questions can take longer than 60 s.
     * With the one retry, the worst case for this call is about 2 × 120 s.
     */
    val EXTRACT_LESSON: Duration = Duration.ofSeconds(120)

    /** Call kinds that do not use [DEFAULT]. Every other kind keeps the client timeouts. */
    val LONG_CALLS: Map<AiCallKind, Duration> = mapOf(AiCallKind.EXTRACT_LESSON to EXTRACT_LESSON)
}
