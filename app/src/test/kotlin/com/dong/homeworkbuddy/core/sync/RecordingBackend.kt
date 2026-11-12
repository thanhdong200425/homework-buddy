package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.remote.AiAnswer
import com.dong.homeworkbuddy.core.remote.Backend
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * A [Backend] that records each call and answers with queued JSON text (or an error).
 * The body is encoded with a plain Json, like a real HTTP client would send it.
 */
class RecordingBackend : Backend {
    data class Call(val method: String, val path: String, val body: String?)

    private val json = Json

    val calls = mutableListOf<Call>()
    val answers = ArrayDeque<AppResult<String>>()

    override suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit> {
        calls += Call("PUT", "/api/device/photos/$photoId", null)
        return AppResult.Ok(Unit)
    }

    override suspend fun <I, O> post(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        outSerializer: KSerializer<O>,
    ): AppResult<O> {
        calls += Call("POST", path, json.encodeToString(inSerializer, body))
        return answer(outSerializer)
    }

    override suspend fun <O> get(path: String, outSerializer: KSerializer<O>): AppResult<O> {
        calls += Call("GET", path, null)
        return answer(outSerializer)
    }

    override suspend fun <I, O> postAi(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        resultSerializer: KSerializer<O>,
    ): AppResult<AiAnswer<O>> = error("sync never calls the AI routes")

    private fun <O> answer(outSerializer: KSerializer<O>): AppResult<O> =
        when (val next = answers.removeFirstOrNull() ?: error("RecordingBackend has no answer left")) {
            is AppResult.Ok -> AppResult.Ok(json.decodeFromString(outSerializer, next.value))
            is AppResult.Error -> next
        }

    fun enqueue(text: String) = answers.addLast(AppResult.Ok(text))

    fun enqueue(error: AppError) = answers.addLast(AppResult.Error(error))
}
