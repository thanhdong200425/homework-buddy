package com.dong.homeworkbuddy.core.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** The two WorkManager calls of [SyncScheduler]. Tests record them without a real WorkManager. */
interface SyncWorkQueue {
    fun enqueueUnique(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest)

    fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest)
}

/** The real WorkManager, looked up at the first call. */
class WorkManagerSyncQueue(context: Context) : SyncWorkQueue {
    private val app = context.applicationContext

    override fun enqueueUnique(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest) {
        WorkManager.getInstance(app).enqueueUniqueWork(name, policy, request)
    }

    override fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest) {
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(name, policy, request)
    }
}

/**
 * When the tablet syncs (plan P2.2):
 * - About [pushDelayMs] after the outbox gets rows: one-time work "sync" (KEEP, network CONNECTED).
 *   Why KEEP: many quick changes start one work, and that work pushes all of them.
 * - Every 15 minutes: periodic work "sync-periodic" (push only when the outbox has rows, then pull).
 * - While the app is open ([onForeground]): a pull every [pullEveryMs] in this process.
 *   Why not WorkManager: a 15 s period is far below WorkManager's minimum, and it only runs while the
 *   app is on screen. [onBackground] stops it.
 * - [syncNow]: parent mode, when it opens.
 *
 * Create one instance per process (AppContainer) and call [start] once (HomeworkBuddyApp.onCreate).
 */
class SyncScheduler(
    private val outboxCount: Flow<Int>,
    private val queue: SyncWorkQueue,
    private val runner: SyncRunner,
    private val scope: CoroutineScope,
    private val pushDelayMs: Long = PUSH_DELAY_MS,
    private val pullEveryMs: Long = PULL_EVERY_MS,
) {
    private var started = false
    private var pullJob: Job? = null

    /** Starts the outbox watch and the periodic work. A second call does nothing. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        queue.enqueuePeriodic(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, periodicRequest())
        scope.launch {
            // conflate: while we wait, newer counts replace older ones, so there is one push per wait.
            outboxCount.conflate().collect { count ->
                if (count > 0) {
                    delay(pushDelayMs)
                    queue.enqueueUnique(SYNC_WORK, ExistingWorkPolicy.KEEP, syncRequest())
                }
            }
        }
    }

    /** The app is on screen: pull now, then every [pullEveryMs]. A second call does nothing. */
    @Synchronized
    fun onForeground() {
        if (pullJob?.isActive == true) return
        pullJob = scope.launch {
            while (isActive) {
                pullQuietly()
                delay(pullEveryMs)
            }
        }
    }

    /** The app left the screen: stop the pull loop. The works keep going. */
    @Synchronized
    fun onBackground() {
        pullJob?.cancel()
        pullJob = null
    }

    /** Push and pull now, in this process. Parent mode waits for it, then shows fresh data. */
    suspend fun syncNow(): AppResult<Unit> = runner.sync()

    private suspend fun pullQuietly() {
        try {
            runner.pull()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A database error: the next loop tries again.
        }
    }

    companion object {
        const val SYNC_WORK = "sync"
        const val PERIODIC_WORK = "sync-periodic"
        const val PUSH_DELAY_MS = 2_000L
        const val PULL_EVERY_MS = 15_000L
        const val BACKOFF_SECONDS = 30L
        const val PERIOD_MINUTES = 15L

        private val online = Constraints(requiredNetworkType = NetworkType.CONNECTED)

        fun syncRequest(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()

        fun periodicRequest(): PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(online)
                .setInputData(workDataOf(SyncWorker.KEY_PERIODIC to true))
                .build()
    }
}
