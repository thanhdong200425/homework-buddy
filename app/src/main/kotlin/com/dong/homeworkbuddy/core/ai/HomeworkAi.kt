package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.common.ErrorReporter
import com.dong.homeworkbuddy.core.remote.AiAnswer
import com.dong.homeworkbuddy.core.remote.Backend
import com.dong.homeworkbuddy.core.remote.PhotoUploads
import com.dong.homeworkbuddy.core.time.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The homework tasks we ask Claude to do: read a page, read one fixed answer, grade one answer,
 * and for M3 read a lesson and grade one review answer ([LessonAi]).
 *
 * v2: the tablet never calls Claude. Every task goes to our Worker ([Backend]), which holds the
 * prompts, the schemas and the Claude key. For each call:
 * 1. Upload the photos that are not in R2 yet ([PhotoUploads]).
 * 2. POST the task with a new taskId. On `TASK_RUNNING` wait [TASK_RUNNING_WAIT_MS] and send the
 *    same taskId again, at most [MAX_TASK_RUNNING_RETRIES] times. On `PHOTO_MISSING` (R2 deleted an
 *    old photo) upload the photos again once and retry.
 * 3. Log the call once with [AiCallLogger] (the server's usage, or tokens 0 on an error).
 * 4. Record a tablet-side error with [ErrorReporter] (see [eventKindFor]).
 *
 * It never throws (except coroutine cancellation). Errors come back as [AppResult.Error].
 */
class HomeworkAi(
    private val backend: Backend,
    private val uploads: PhotoUploads,
    private val logger: AiCallLogger,
    private val reporter: ErrorReporter,
    private val clock: AppClock,
    private val newTaskId: () -> String = { UUID.randomUUID().toString() },
) : LessonAi {
    /** Reads the task pages and the answer pages. Task photos come first, as the prompt says. */
    suspend fun read(
        taskImages: List<PreparedImage>,
        answerImages: List<PreparedImage>,
        grade: Int,
    ): AppResult<ReadResult> = runTask(
        kind = AiCallKind.READ,
        path = AiPaths.READ,
        images = taskImages + answerImages,
        inSerializer = ReadRequest.serializer(),
        resultSerializer = ReadResult.serializer(),
    ) { taskId ->
        ReadRequest(
            taskId = taskId,
            taskPhotoIds = taskImages.map { it.photoId },
            answerPhotoIds = answerImages.map { it.photoId },
            grade = grade,
        )
    }

    /** Reads one answer that the child fixed in the notebook and photographed again. */
    suspend fun readSingle(
        answerImage: PreparedImage,
        label: String,
        type: QuestionType,
        taskText: String,
        grade: Int,
    ): AppResult<ReadResult> = runTask(
        kind = AiCallKind.READ_SINGLE,
        path = AiPaths.READ_SINGLE,
        images = listOf(answerImage),
        inSerializer = ReadSingleRequest.serializer(),
        resultSerializer = ReadResult.serializer(),
    ) { taskId -> ReadSingleRequest(taskId, answerImage.photoId, label, type, taskText, grade) }

    /** Grades one answer that the child has confirmed. No photo: the confirmed text is the input. */
    suspend fun grade(
        grade: Int,
        type: QuestionType,
        taskText: String,
        passageText: String,
        answer: String,
    ): AppResult<GradeResult> = runTask(
        kind = AiCallKind.GRADE,
        path = AiPaths.GRADE,
        images = emptyList(),
        inSerializer = GradeRequest.serializer(),
        resultSerializer = GradeResult.serializer(),
    ) { taskId -> GradeRequest(taskId, grade, type, taskText, passageText, answer) }

    /** Reads 1–4 printed book pages of one lesson. Pages go in the order the child took them. */
    override suspend fun extractLesson(
        lessonId: String,
        pages: List<PreparedImage>,
        grade: Int,
    ): AppResult<LessonExtract> = runTask(
        kind = AiCallKind.EXTRACT_LESSON,
        path = AiPaths.EXTRACT_LESSON,
        images = pages,
        inSerializer = ExtractLessonRequest.serializer(),
        resultSerializer = LessonExtract.serializer(),
    ) { taskId -> ExtractLessonRequest(taskId, lessonId, pages.map { it.photoId }, grade) }

    /** Grades one review answer. No photo: the lesson text and the item are the input. */
    override suspend fun gradeReview(input: ReviewGradeInput): AppResult<ReviewGrade> = runTask(
        kind = AiCallKind.GRADE_REVIEW,
        path = AiPaths.GRADE_REVIEW,
        images = emptyList(),
        inSerializer = GradeReviewRequest.serializer(),
        resultSerializer = ReviewGrade.serializer(),
    ) { taskId ->
        GradeReviewRequest(
            taskId = taskId,
            grade = input.grade,
            subject = input.subject,
            lessonTitle = input.lessonTitle,
            lessonText = input.lessonText,
            question = input.question,
            expectedAnswer = input.expectedAnswer,
            criteria = input.criteria,
            sourceQuote = input.sourceQuote,
            answer = input.answer,
            similar = input.similar,
            answerSource = input.answerSource,
        )
    }

    /** One logical AI call: one taskId, one log record, at most one error event. */
    private suspend fun <I, O> runTask(
        kind: AiCallKind,
        path: String,
        images: List<PreparedImage>,
        inSerializer: KSerializer<I>,
        resultSerializer: KSerializer<O>,
        body: (taskId: String) -> I,
    ): AppResult<O> {
        val startedAt = clock.now()
        val request = body(newTaskId())
        val outcome = when (val uploaded = uploadPhotos(images, force = false)) {
            is Step.Failed -> uploaded
            is Step.Done -> callTask(path, request, images, inSerializer, resultSerializer)
        }
        when (outcome) {
            is Step.Done -> log(successRecord(kind, outcome.answer, resultSerializer, startedAt))

            is Step.Failed -> {
                log(errorRecord(kind, outcome.error, startedAt))
                report(kind, outcome)
            }
        }
        return when (outcome) {
            is Step.Done -> AppResult.Ok(outcome.answer.result)
            is Step.Failed -> AppResult.Error(outcome.error)
        }
    }

    /** Sends the task. Retries with the same request (same taskId) on TASK_RUNNING and once on PHOTO_MISSING. */
    private suspend fun <I, O> callTask(
        path: String,
        request: I,
        images: List<PreparedImage>,
        inSerializer: KSerializer<I>,
        resultSerializer: KSerializer<O>,
    ): Step<AiAnswer<O>> {
        var waits = 0
        var photosSentAgain = false
        while (true) {
            val error = when (val answer = backend.postAi(path, request, inSerializer, resultSerializer)) {
                is AppResult.Ok -> return Step.Done(answer.value)
                is AppResult.Error -> answer.error
            }
            val code = (error as? AppError.Rejected)?.code
            when {
                // The server still runs a request with this taskId (for example OkHttp sent it again
                // after a broken connection). Wait and ask again with the same taskId: the server then
                // answers the saved result, so Claude runs only once.
                code == TASK_RUNNING && waits < MAX_TASK_RUNNING_RETRIES -> {
                    waits += 1
                    delay(TASK_RUNNING_WAIT_MS)
                }

                // photo_uploads says "uploaded", but R2 does not have it (R2 deletes photos after
                // 90 days). Upload every photo of this call again, then try once more.
                code == PHOTO_MISSING && !photosSentAgain && images.isNotEmpty() -> {
                    photosSentAgain = true
                    val uploaded = uploadPhotos(images, force = true)
                    if (uploaded is Step.Failed) return uploaded
                }

                else -> return Step.Failed(error, Stage.TASK)
            }
        }
    }

    /**
     * Uploads the photos that are not in R2 yet ([force]: all of them). Same id twice → one upload.
     * A broken photo_uploads table only means "upload again": the server overwrites the same id.
     */
    private suspend fun uploadPhotos(images: List<PreparedImage>, force: Boolean): Step<Unit> {
        for (image in images.distinctBy { it.photoId }) {
            if (!force && isUploaded(image.photoId)) continue
            when (val put = backend.putPhoto(image.photoId, image.jpeg)) {
                is AppResult.Ok -> markUploaded(image.photoId)
                is AppResult.Error -> return Step.Failed(put.error, Stage.UPLOAD)
            }
        }
        return Step.Done(Unit)
    }

    private suspend fun isUploaded(photoId: String): Boolean = try {
        uploads.isUploaded(photoId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private suspend fun markUploaded(photoId: String) {
        try {
            uploads.markUploaded(photoId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Not saved: the next call uploads the photo again. That is only a few extra bytes.
        }
    }

    private fun <O> successRecord(
        kind: AiCallKind,
        answer: AiAnswer<O>,
        resultSerializer: KSerializer<O>,
        startedAt: Instant,
    ): AiCallRecord {
        val usage = answer.usage
        return AiCallRecord(
            kind = kind,
            model = usage.model,
            inputTokens = usage.inputTokens,
            outputTokens = usage.outputTokens,
            costMicroUsd = usage.costMicroUsd,
            ok = true,
            errorKind = null,
            errorDetail = null,
            at = startedAt,
            // The server's time for the Claude call, the same number as in its ai_calls table.
            durationMs = usage.durationMs,
            responseText = encodeOrNull(resultSerializer, answer.result),
        )
    }

    /** No answer from the server: no model, tokens 0, cost 0. The server logs its own row when it ran Claude. */
    private fun errorRecord(kind: AiCallKind, error: AppError, startedAt: Instant) = AiCallRecord(
        kind = kind,
        model = "",
        inputTokens = 0,
        outputTokens = 0,
        costMicroUsd = 0,
        ok = false,
        errorKind = error.javaClass.simpleName,
        errorDetail = error.detailOrNull(),
        at = startedAt,
        durationMs = Duration.between(startedAt, clock.now()).toMillis(),
        responseText = null,
    )

    private fun <O> encodeOrNull(serializer: KSerializer<O>, value: O): String? = try {
        logJson.encodeToString(serializer, value)
    } catch (_: Exception) {
        null
    }

    private suspend fun log(record: AiCallRecord) {
        try {
            logger.log(record)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A broken log must not hide the answer from the child.
        }
    }

    private suspend fun report(kind: AiCallKind, failed: Step.Failed) {
        val eventKind = eventKindFor(failed.error) ?: return
        // Fixed words only: the task kind, where it failed, the AppError name and the server code.
        // Never the message or the body: they could hold child text.
        val stage = if (failed.stage == Stage.UPLOAD) " upload" else ""
        val code = (failed.error as? AppError.Rejected)?.let { " ${it.code.take(MAX_CODE_LENGTH)}" }.orEmpty()
        val detail = "${kind.name}$stage ${failed.error.javaClass.simpleName}$code"
        try {
            reporter.record(eventKind, detail, null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // ErrorReporter must not throw. If it does, drop the event.
        }
    }

    /** Where a call failed: uploading a photo, or the AI task itself. */
    private enum class Stage { UPLOAD, TASK }

    /** The result of one step inside [runTask]. Private, so the public API stays [AppResult]. */
    private sealed interface Step<out T> {
        data class Done<out T>(val answer: T) : Step<T>

        data class Failed(val error: AppError, val stage: Stage) : Step<Nothing>
    }

    companion object {
        const val TASK_RUNNING = "TASK_RUNNING"
        const val PHOTO_MISSING = "PHOTO_MISSING"

        /** Wait between two tries while the server says TASK_RUNNING. */
        const val TASK_RUNNING_WAIT_MS = 10_000L

        /** Tries after the first one while the server says TASK_RUNNING (2 minutes in total). */
        const val MAX_TASK_RUNNING_RETRIES = 12

        private const val MAX_CODE_LENGTH = 40

        private val logJson = Json

        /**
         * Which errors go to the dashboard (app_events), and with which kind.
         * - Network → NETWORK. MissingConfig, BadResponse, Unexpected, Rejected → AI_CLIENT.
         *   The server cannot see these, or did not log them as an AI call.
         * - Refused, Truncated, RateLimited, ServerBusy → nothing. They are Claude's answer or a
         *   "try later" from the server, and the server already has them in its ai_calls table.
         */
        fun eventKindFor(error: AppError): AppEventKind? = when (error) {
            AppError.Network -> AppEventKind.NETWORK

            AppError.MissingConfig,
            is AppError.BadResponse,
            is AppError.Unexpected,
            is AppError.Rejected,
            -> AppEventKind.AI_CLIENT

            AppError.Refused,
            AppError.Truncated,
            AppError.RateLimited,
            AppError.ServerBusy,
            -> null
        }
    }
}

/** Short detail for the AI log. Rejected: only the code, never the body. */
private fun AppError.detailOrNull(): String? = when (this) {
    is AppError.BadResponse -> detail
    is AppError.Unexpected -> detail
    is AppError.Rejected -> code
    else -> null
}
