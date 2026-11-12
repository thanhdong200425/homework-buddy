package com.dong.homeworkbuddy.feature.help

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.AppClock
import kotlinx.coroutines.CancellationException

/** Sends one text to the parent's Telegram chat. [TelegramNotifier] implements it; tests use a fake. */
fun interface TelegramSender {
    suspend fun send(text: String): AppResult<Unit>
}

/**
 * Sends the Telegram message for one help request. WorkManager runs it (see [WorkManagerHelpScheduler]).
 *
 * - Ok → SENT. MissingConfig → NO_CONFIG, no retry (a retry cannot add a bot token).
 * - Network, RateLimited, ServerBusy → retry with the WorkManager backoff, [MAX_TRIES] tries in total.
 *   The last try marks FAILED.
 * - Any other error → FAILED, no retry.
 * - A request that is already SENT is never sent again. Why: WorkManager can run the same work again
 *   (for example after a crash), and the parent must not get the same message twice.
 * - The message has no photo and no real name: only the nickname, the subject and the label.
 */
class NotifyWorker(
    ctx: Context,
    params: WorkerParameters,
    private val repo: HelpRepository,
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
        val id = inputData.getString(KEY_HELP_ID) ?: return Result.failure()
        val request = repo.get(id) ?: return Result.success()
        if (request.notifyResult == NotifyResult.SENT) return Result.success()
        // The parent already handled it on the tablet (for example while the tablet was offline): no message.
        if (request.status == HelpStatus.RESOLVED) return Result.success()
        val detail = repo.detail(id) ?: return finish(id, NotifyResult.FAILED)

        return when (val sent = sender.send(messageFor(detail))) {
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
        const val KEY_HELP_ID = "helpId"

        /** Tries in total, the first one included. */
        const val MAX_TRIES = 5

        /** A question request names the subject and the label. A page request (or a deleted question) names the reason. */
        fun messageFor(detail: HelpRequestDetail): String {
            val nickname = detail.profile.nickname
            val question = detail.question
            return if (question != null) {
                helpMessage(nickname, subjectName(question.type), question.label)
            } else {
                pageHelpMessage(nickname, detail.request.reason)
            }
        }
    }
}
