package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.serialization.json.JsonObject

/** A fake Claude for tests: returns the next canned JSON text (or error) and records each request. */
class FakeStructuredAi(responses: List<Any> = emptyList()) : StructuredAi {
    data class Request(
        val kind: AiCallKind,
        val system: String,
        val imageCount: Int,
        val text: String,
        val schema: JsonObject,
        val effort: AiEffort,
        val maxTokens: Long = 0,
    )

    private val queue = ArrayDeque(responses)
    val requests = mutableListOf<Request>()

    /** Adds a JSON text (String) or an [AppError] as the next answer. */
    fun enqueue(response: Any) {
        queue.addLast(response)
    }

    override suspend fun <T> structured(
        kind: AiCallKind,
        system: String,
        images: List<PreparedImage>,
        text: String,
        schema: JsonObject,
        effort: AiEffort,
        maxTokens: Long,
        decode: (String) -> T,
    ): AppResult<T> {
        requests += Request(kind, system, images.size, text, schema, effort, maxTokens)
        return when (val next = queue.removeFirstOrNull() ?: error("FakeStructuredAi has no answer left for $kind")) {
            is AppError -> AppResult.Error(next)
            is String -> AppResult.Ok(decode(next))
            else -> error("Unknown fake answer: $next")
        }
    }
}
