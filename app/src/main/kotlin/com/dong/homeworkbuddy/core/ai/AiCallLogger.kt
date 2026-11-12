package com.dong.homeworkbuddy.core.ai

import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One AI call, for the AI log and the cost screen.
 *
 * - It never holds the images, the prompt, or the API key.
 * - [responseText] is only the text block that Claude returned (the JSON), or null if there was no answer.
 */
data class AiCallRecord(
    val kind: AiCallKind,
    val model: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val costMicroUsd: Long,
    val ok: Boolean,
    /** The [com.dong.homeworkbuddy.core.common.AppError] name, for example "RateLimited". Null when [ok]. */
    val errorKind: String?,
    /** Short detail for BadResponse and Unexpected, for example "HTTP 400 invalid_request_error". */
    val errorDetail: String?,
    /** When the call started. */
    val at: Instant,
    val durationMs: Long,
    val responseText: String?,
)

/** Saves every AI call. [ClaudeClient] calls it once per request, after success or error. */
fun interface AiCallLogger {
    suspend fun log(record: AiCallRecord)
}

/** Keeps the records in memory. Used now and in tests. A Room-backed logger comes later. */
class InMemoryAiCallLogger : AiCallLogger {
    private val list = CopyOnWriteArrayList<AiCallRecord>()

    val records: List<AiCallRecord> get() = list.toList()

    override suspend fun log(record: AiCallRecord) {
        list.add(record)
    }
}
