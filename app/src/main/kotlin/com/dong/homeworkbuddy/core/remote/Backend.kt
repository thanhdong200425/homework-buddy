package com.dong.homeworkbuddy.core.remote

import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

// Contract (v2): the only way the app talks to our Cloudflare Worker. Shapes and error codes are
// in server/CONTRACT.md and server/src/shared/api.ts. android-ai implements it (OkHttpBackend);
// android-sync builds the sync API on top of it. Change this file only with the integrator.

/**
 * Calls to the Worker with the device token (`Authorization: Bearer …`).
 *
 * Error mapping (every method):
 * - IO error or timeout → AppError.Network
 * - 401 (UNAUTHENTICATED, DEVICE_REVOKED) or an empty token → AppError.MissingConfig
 * - 429 (AI_RATE_LIMITED, BUDGET_EXCEEDED) → AppError.RateLimited
 * - 5xx and AI_BUSY → AppError.ServerBusy
 * - AI_REFUSED → Refused, AI_TRUNCATED → Truncated, AI_BAD_RESPONSE → BadResponse
 * - any other known code (ALREADY_DECIDED, PHOTO_MISSING, TASK_RUNNING, INVALID_BODY, NOT_FOUND)
 *   → AppError.Rejected(code, rawBody)
 * - a 2xx body that does not decode → AppError.BadResponse
 */
interface Backend {
    /** PUT /api/device/photos/{photoId}, `image/jpeg` with a known Content-Length. */
    suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit>

    /** POST a JSON body, decode a JSON answer. [path] starts with "/api/device/". */
    suspend fun <I, O> post(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        outSerializer: KSerializer<O>,
    ): AppResult<O>

    /** GET and decode a JSON answer. [path] starts with "/api/device/" and may have a query. */
    suspend fun <O> get(path: String, outSerializer: KSerializer<O>): AppResult<O>

    /**
     * POST to /api/device/ai/…: reads the whole body (it may start with keep-alive spaces), then
     * decodes the envelope `{ ok: true, result, usage }` or `{ ok: false, code, message }`.
     * An `ok: false` answer is mapped with the same error table as a status code.
     */
    suspend fun <I, O> postAi(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        resultSerializer: KSerializer<O>,
    ): AppResult<AiAnswer<O>>
}

/** A successful AI task: the result plus what it cost (written to ai_call_logs on the tablet). */
data class AiAnswer<T>(val result: T, val usage: AiUsage)

@Serializable
data class AiUsage(
    val inputTokens: Long,
    val outputTokens: Long,
    val costMicroUsd: Long,
    val durationMs: Long,
    val model: String,
)

/**
 * Which photos are already in R2. android-sync implements it with the Room table `photo_uploads`;
 * android-ai uses it before each AI call, and the SyncWorker uses it for photos that were never sent.
 */
interface PhotoUploads {
    suspend fun isUploaded(photoId: String): Boolean

    suspend fun markUploaded(photoId: String)
}
