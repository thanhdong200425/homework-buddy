package com.dong.homeworkbuddy.core.ai

import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One AI call, for the AI log and the cost screen.
 *
 * - It never holds the images, the prompt, or the device token.
 * - [responseText] is only the result JSON that the server returned, or null if there was no answer.
 * - On success the tokens, cost, model and duration come from the server's usage. On an error they are 0 / "".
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
    /** Short detail: the BadResponse or Unexpected text (for example "HTTP 413"), or the Rejected code. */
    val errorDetail: String?,
    /** When the call started. */
    val at: Instant,
    val durationMs: Long,
    val responseText: String?,
)

/** Saves every AI call. [HomeworkAi] calls it once per logical call, after success or error. */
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
