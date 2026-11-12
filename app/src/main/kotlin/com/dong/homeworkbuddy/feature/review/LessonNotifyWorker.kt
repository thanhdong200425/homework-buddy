package com.dong.homeworkbuddy.feature.review

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.NotifyResult
import com.dong.homeworkbuddy.feature.help.TelegramSender
import com.dong.homeworkbuddy.feature.help.lessonReviewMessage
import com.dong.homeworkbuddy.feature.help.unreadLessonMessage
import kotlinx.coroutines.CancellationException

/**
 * Sends the Telegram "cần duyệt" message for one lesson. WorkManager runs it (see [WorkManagerLessonScheduler]).
 * Same rules as the help NotifyWorker:
 * - Ok → SENT. MissingConfig → NO_CONFIG, no retry (a retry cannot add a bot token).
 * - Network, RateLimited, ServerBusy → retry with the WorkManager backoff, [MAX_TRIES] tries in total.
 *   The last try marks FAILED.
 * - Any other error → FAILED, no retry.
 * - A lesson that is already SENT is never sent again (WorkManager can run the same work again).
 * - A lesson that is no longer PENDING_REVIEW gets no message: the parent already approved or rejected it.
 * - The message has no photo and no real name: only the nickname and the printed lesson title.
 */
class LessonNotifyWorker(
    ctx: Context,
    params: WorkerParameters,
    private val repo: LessonRepository,
    private val sender: TelegramSender,
    private val clock: AppClock,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        notify()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A database error before the message was sent. Try again later, but not forever.
        if (isLastTry()) Result.failure() else Result.retry()
    }

    private suspend fun notify(): Result {
        val id = inputData.getString(KEY_LESSON_ID) ?: return Result.failure()
        val lesson = repo.lesson(id) ?: return Result.success()
        if (lesson.notifyResult == NotifyResult.SENT) return Result.success()
        if (lesson.status != LessonStatus.PENDING_REVIEW) return Result.success()
        val profile = repo.profile(lesson.profileId) ?: return finish(id, NotifyResult.FAILED)

        return when (val sent = sender.send(messageFor(lesson, profile))) {
            is AppResult.Ok -> {
                // The message is out. Never retry from here, or the parent gets it twice.
                try {
                    repo.markNotified(id, NotifyResult.SENT, clock.now())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Nothing to do: the message was sent. Only the saved state is old.
                }
                Result.success()
            }

            is AppResult.Error -> when (sent.error) {
                AppError.MissingConfig -> finish(id, NotifyResult.NO_CONFIG)

                AppError.Network, AppError.RateLimited, AppError.ServerBusy ->
                    if (isLastTry()) finish(id, NotifyResult.FAILED) else Result.retry()

                else -> finish(id, NotifyResult.FAILED)
            }
        }
    }

    private suspend fun finish(id: String, result: NotifyResult): Result {
        repo.markNotified(id, result, clock.now())
        return Result.success()
    }

    /** runAttemptCount starts at 0, so the 5th try has runAttemptCount = 4. */
    private fun isLastTry(): Boolean = runAttemptCount + 1 >= MAX_TRIES

    companion object {
        const val KEY_LESSON_ID = "lessonId"

        /** Tries in total, the first one included. */
        const val MAX_TRIES = 5

        fun messageFor(lesson: Lesson, profile: KidProfile): String = if (lesson.extracted) {
            lessonReviewMessage(profile.nickname, lesson.title)
        } else {
            unreadLessonMessage(profile.nickname)
        }
    }
}
