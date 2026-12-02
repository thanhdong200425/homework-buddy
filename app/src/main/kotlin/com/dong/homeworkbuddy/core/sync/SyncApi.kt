package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.remote.Backend
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement

/** What the SyncWorker needs from the server. [SyncApi] implements it; tests use a fake. */
interface SyncRemote {
    suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit>

    suspend fun push(request: PushRequest): AppResult<PushAnswer>

    suspend fun pull(
        after: Long,
        restoreReviewQueue: Boolean = false,
        restoreVariants: Boolean = false,
    ): AppResult<PullAnswer>
}

/** POST /api/device/decisions. ParentViewModel uses it. */
fun interface DecisionSender {
    suspend fun decide(decision: Decision): AppResult<DecisionAnswer>
}

/** GET /api/device/bootstrap. */
fun interface BootstrapRemote {
    suspend fun bootstrap(): AppResult<BootstrapAnswer>
}

/**
 * The sync, decision and bootstrap calls (server/CONTRACT.md §6–§9), on top of [Backend].
 * - Bodies are encoded and answers decoded with [SyncJson]. Backend only moves JsonElement, so its own
 *   Json settings do not change the shapes.
 * - Backend maps HTTP errors to AppError. A 2xx answer that does not match the DTO → BadResponse.
 */
class SyncApi(private val backend: Backend) :
    SyncRemote,
    DecisionSender,
    BootstrapRemote {
    override suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit> = backend.putPhoto(photoId, jpeg)

    override suspend fun push(request: PushRequest): AppResult<PushAnswer> =
        post(PUSH, request, PushRequest.serializer(), PushAnswer.serializer())

    /** Always `reviewQueue` and `variants` (§17, §18): without them the server leaves those changes out. */
    override suspend fun pull(
        after: Long,
        restoreReviewQueue: Boolean,
        restoreVariants: Boolean,
    ): AppResult<PullAnswer> {
        val queue = if (restoreReviewQueue) "restore" else "1"
        val variants = if (restoreVariants) "restore" else "1"
        return get("$PULL?after=$after&reviewQueue=$queue&variants=$variants", PullAnswer.serializer())
    }

    override suspend fun decide(decision: Decision): AppResult<DecisionAnswer> =
        post(DECISIONS, decision, Decision.serializer(), DecisionAnswer.serializer())

    override suspend fun bootstrap(): AppResult<BootstrapAnswer> = get(BOOTSTRAP, BootstrapAnswer.serializer())

    private suspend fun <I, O> post(
        path: String,
        body: I,
        inSer: KSerializer<I>,
        outSer: KSerializer<O>,
    ): AppResult<O> {
        val element = SyncJson.encodeToJsonElement(inSer, body)
        return decode(backend.post(path, element, JsonElement.serializer(), JsonElement.serializer()), outSer)
    }

    private suspend fun <O> get(path: String, outSer: KSerializer<O>): AppResult<O> =
        decode(backend.get(path, JsonElement.serializer()), outSer)

    private fun <O> decode(result: AppResult<JsonElement>, outSer: KSerializer<O>): AppResult<O> = when (result) {
        is AppResult.Error -> result

        is AppResult.Ok -> try {
            AppResult.Ok(SyncJson.decodeFromJsonElement(outSer, result.value))
        } catch (e: SerializationException) {
            AppResult.Error(AppError.BadResponse("sync answer: ${e.javaClass.simpleName}"))
        } catch (e: IllegalArgumentException) {
            AppResult.Error(AppError.BadResponse("sync answer: ${e.javaClass.simpleName}"))
        }
    }

    companion object {
        const val PUSH = "/api/device/sync/push"
        const val PULL = "/api/device/sync/pull"
        const val DECISIONS = "/api/device/decisions"
        const val BOOTSTRAP = "/api/device/bootstrap"

        /**
         * The winner of a 409 ALREADY_DECIDED answer ([AppError.Rejected.body]). Null when the body does
         * not match [AlreadyDecidedBody].
         */
        fun winnerOf(error: AppError.Rejected): ChangeEntry? = try {
            SyncJson.decodeFromString(AlreadyDecidedBody.serializer(), error.body).winner
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
