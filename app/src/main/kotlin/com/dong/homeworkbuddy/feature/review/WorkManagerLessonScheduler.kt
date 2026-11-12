package com.dong.homeworkbuddy.feature.review

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.dong.homeworkbuddy.feature.help.UniqueWorkQueue
import com.dong.homeworkbuddy.feature.help.WorkManagerHelpScheduler
import java.util.concurrent.TimeUnit

/**
 * Starts a [LessonNotifyWorker] for a lesson. Same rules as [WorkManagerHelpScheduler]:
 * - One unique work per lesson ("lesson-<id>") with KEEP, so the parent gets one message per lesson.
 * - The work waits for a network, and WorkManager retries it with an exponential backoff from 30 s.
 */
class WorkManagerLessonScheduler(private val queue: UniqueWorkQueue) : LessonNotifyScheduler {
    /** The real WorkManager. It is looked up at the first schedule, not when the app starts. */
    constructor(context: Context) : this(
        context.applicationContext.let { app ->
            UniqueWorkQueue { name, policy, request ->
                WorkManager.getInstance(app).enqueueUniqueWork(name, policy, request)
            }
        },
    )

    override fun schedule(lessonId: String) {
        queue.enqueueUniqueWork(workName(lessonId), ExistingWorkPolicy.KEEP, notifyRequest(lessonId))
    }

    companion object {
        fun workName(lessonId: String): String = "lesson-$lessonId"

        fun notifyRequest(lessonId: String): OneTimeWorkRequest = OneTimeWorkRequestBuilder<LessonNotifyWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WorkManagerHelpScheduler.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setInputData(workDataOf(LessonNotifyWorker.KEY_LESSON_ID to lessonId))
            .build()
    }
}
