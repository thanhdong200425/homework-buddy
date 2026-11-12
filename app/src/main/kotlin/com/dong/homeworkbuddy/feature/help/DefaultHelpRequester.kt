package com.dong.homeworkbuddy.feature.help

import android.util.Log
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.HelpRequester
import kotlinx.coroutines.CancellationException

/**
 * The [HelpRequester]: saves an OPEN [HelpRequest] in Room. Nothing else.
 *
 * - v2: the tablet sends no Telegram message. The sync sends the new row to the server, and the
 *   server sends the message to the parent (CONTRACT.md §6, §10).
 * - It never throws. The check flow must go on even when the database fails.
 */
class DefaultHelpRequester(private val repo: HelpRepository, private val clock: AppClock) : HelpRequester {
    override suspend fun requestHelp(profileId: String, sessionId: String?, questionId: String?, reason: HelpReason) {
        try {
            repo.create(profileId, sessionId, questionId, reason, clock.now())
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
