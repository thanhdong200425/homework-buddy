package com.dong.homeworkbuddy.feature.help

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/** The one WorkManager call the scheduler makes. Tests record it without a real WorkManager. */
fun interface UniqueWorkQueue {
    fun enqueueUniqueWork(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest)
}

/**
 * Starts a [NotifyWorker] for a help request.
 *
 * - One unique work per request ("help-<id>") with KEEP. Why: if the same request is scheduled twice,
 *   WorkManager keeps the first work, so the parent gets one message.
 * - The work waits for a network, and WorkManager retries it with an exponential backoff from 30 s.
 */
class WorkManagerHelpScheduler(private val queue: UniqueWorkQueue) : HelpNotifyScheduler {
    /** The real WorkManager. It is looked up at the first schedule, not when the app starts. */
    constructor(context: Context) : this(
        context.applicationContext.let { app ->
            UniqueWorkQueue { name, policy, request ->
                WorkManager.getInstance(app).enqueueUniqueWork(name, policy, request)
            }
        },
    )

    override fun schedule(requestId: String) {
        queue.enqueueUniqueWork(workName(requestId), ExistingWorkPolicy.KEEP, notifyRequest(requestId))
    }

    companion object {
        const val BACKOFF_SECONDS = 30L

        fun workName(requestId: String): String = "help-$requestId"

        fun notifyRequest(requestId: String): OneTimeWorkRequest = OneTimeWorkRequestBuilder<NotifyWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setInputData(workDataOf(NotifyWorker.KEY_HELP_ID to requestId))
            .build()
    }
}
