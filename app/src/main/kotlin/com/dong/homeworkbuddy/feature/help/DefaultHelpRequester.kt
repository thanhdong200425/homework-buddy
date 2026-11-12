package com.dong.homeworkbuddy.feature.help

import android.util.Log
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.HelpRequester
import kotlinx.coroutines.CancellationException

/**
 * The M2 [HelpRequester]: saves a [HelpRequest] in Room, then starts the Telegram message in the background.
 *
 * - It never throws. The check flow must go on even when the database or WorkManager fails.
 * - A saved request is shown in parent mode even if [scheduler] fails, so the parent can still see it.
 */
class DefaultHelpRequester(
    private val repo: HelpRepository,
    private val scheduler: HelpNotifyScheduler,
    private val clock: AppClock,
) : HelpRequester {
    override suspend fun requestHelp(profileId: String, sessionId: String?, questionId: String?, reason: HelpReason) {
        try {
            val request = repo.create(profileId, sessionId, questionId, reason, clock.now())
            scheduler.schedule(request.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only the class name: the message could contain data we do not want in logcat.
            Log.w(TAG, "Help request failed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "HelpRequester"
    }
}
