package com.dong.homeworkbuddy.core.remote

import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.AiPaths
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * A fake [Backend] for tests. No network.
 *
 * - AI tasks: [enqueue] a JSON result text (String) or an [AppError]. Each postAi takes the next one
 *   and answers it with [usage]. [requests] records every AI request (path + JSON body).
 * - Photos: [putPhoto] records the id in [events] and [photos]. [putErrors] makes the next uploads fail.
 * - post/get: [postAnswers] / [getAnswers] work the same way as the AI queue.
 * - [events] keeps the order of all calls: "put:<id>", "ai:<path>", "post:<path>", "get:<path>".
 */
class FakeBackend(responses: List<Any> = emptyList()) : Backend {
    data class AiRequest(val path: String, val body: JsonObject, val text: String) {
        val kind: AiCallKind
            get() = when (path) {
                AiPaths.READ -> AiCallKind.READ
                AiPaths.READ_SINGLE -> AiCallKind.READ_SINGLE
                AiPaths.GRADE -> AiCallKind.GRADE
                AiPaths.EXTRACT_LESSON -> AiCallKind.EXTRACT_LESSON
                AiPaths.GRADE_REVIEW -> AiCallKind.GRADE_REVIEW
                else -> error("Unknown AI path $path")
            }

        val taskId: String get() = string("taskId")

        /** Every photo id in the body, in order (task photos first for READ). */
        val photoIds: List<String>
            get() = listOf("taskPhotoIds", "answerPhotoIds", "photoIds").flatMap { key ->
                (body[key] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
            } + listOfNotNull((body["photoId"] as? JsonPrimitive)?.content)

        val imageCount: Int get() = photoIds.size

        fun string(key: String): String = (body.getValue(key) as JsonPrimitive).content
    }

    private val aiQueue = ArrayDeque(responses)
    val requests = mutableListOf<AiRequest>()
    val events = mutableListOf<String>()
    val photos = mutableMapOf<String, ByteArray>()
    val putErrors = ArrayDeque<AppError>()
    val postAnswers = ArrayDeque<Any>()
    val getAnswers = ArrayDeque<Any>()
    var usage = AiUsage(inputTokens = 1_200, outputTokens = 300, costMicroUsd = 270, durationMs = 4_321, model = MODEL)

    /** Runs before each AI answer. Tests use it to act while the "server" works. */
    var beforeAiAnswer: (suspend () -> Unit)? = null

    /** Adds a JSON result text (String) or an [AppError] as the next AI answer. */
    fun enqueue(response: Any) {
        aiQueue.addLast(response)
    }

    override suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit> {
        events += "put:$photoId"
        putErrors.removeFirstOrNull()?.let { return AppResult.Error(it) }
        photos[photoId] = jpeg
        return AppResult.Ok(Unit)
    }

    override suspend fun <I, O> post(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        outSerializer: KSerializer<O>,
    ): AppResult<O> {
        events += "post:$path"
        BackendJson.encodeToString(inSerializer, body)
        return answer(
            postAnswers.removeFirstOrNull() ?: error("FakeBackend has no post answer for $path"),
            outSerializer,
        )
    }

    override suspend fun <O> get(path: String, outSerializer: KSerializer<O>): AppResult<O> {
        events += "get:$path"
        return answer(getAnswers.removeFirstOrNull() ?: error("FakeBackend has no get answer for $path"), outSerializer)
    }

    override suspend fun <I, O> postAi(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        resultSerializer: KSerializer<O>,
    ): AppResult<AiAnswer<O>> {
        events += "ai:$path"
        val text = BackendJson.encodeToString(inSerializer, body)
        requests += AiRequest(path, BackendJson.parseToJsonElement(text).jsonObject, text)
        beforeAiAnswer?.invoke()
        val next = aiQueue.removeFirstOrNull() ?: error("FakeBackend has no AI answer left for $path")
        return when (val result = answer(next, resultSerializer)) {
            is AppResult.Ok -> AppResult.Ok(AiAnswer(result.value, usage))
            is AppResult.Error -> result
        }
    }

    private fun <O> answer(next: Any, serializer: KSerializer<O>): AppResult<O> = when (next) {
        is AppError -> AppResult.Error(next)
        is String -> AppResult.Ok(BackendJson.decodeFromString(serializer, next))
        else -> error("Unknown fake answer: $next")
    }

    companion object {
        const val MODEL = "claude-haiku-5-5"
    }
}

/** A fake [PhotoUploads]: a set of ids. [error] makes both functions throw (a broken table). */
class FakePhotoUploads(vararg uploaded: String) : PhotoUploads {
    val uploaded: MutableSet<String> = uploaded.toMutableSet()
    val marked = mutableListOf<String>()
    var error: Exception? = null

    override suspend fun isUploaded(photoId: String): Boolean {
        error?.let { throw it }
        return photoId in uploaded
    }

    override suspend fun markUploaded(photoId: String) {
        error?.let { throw it }
        marked += photoId
        uploaded += photoId
    }
}
