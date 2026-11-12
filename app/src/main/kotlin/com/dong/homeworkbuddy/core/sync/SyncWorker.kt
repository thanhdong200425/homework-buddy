package com.dong.homeworkbuddy.core.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CancellationException

/**
 * Runs one sync (push, then pull) for WorkManager. The logic is in [SyncEngine]; this class only maps
 * its result to a WorkManager result.
 *
 * - Both works use this class: the one-time "sync" (about 2 s after a change) and the periodic
 *   "sync-periodic" (every 15 min). An empty outbox makes no push request, so the periodic work only
 *   pulls then.
 * - Network, server busy, rate limit → retry (WorkManager backoff), at most [MAX_TRIES] tries.
 *   The periodic work never retries: it runs again in 15 minutes anyway.
 * - Any other error → failure. The rows stay in the outbox, and the next change starts a new work.
 */
class SyncWorker(ctx: Context, params: WorkerParameters, private val runner: SyncRunner) :
    CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val result = try {
            runner.sync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A database error. Same as a server error: try again later.
            AppResult.Error(AppError.Unexpected(e.javaClass.simpleName))
        }
        val periodic = inputData.getBoolean(KEY_PERIODIC, false)
        return when {
            result is AppResult.Ok -> Result.success()
            periodic -> Result.success()
            (result as AppResult.Error).error.isConnectionProblem() && runAttemptCount + 1 < MAX_TRIES -> Result.retry()
            else -> Result.failure()
        }
    }

    companion object {
        const val KEY_PERIODIC = "periodic"

        /** Tries in total, the first one included. The backoff starts at 30 s and doubles. */
        const val MAX_TRIES = 8
    }
}
