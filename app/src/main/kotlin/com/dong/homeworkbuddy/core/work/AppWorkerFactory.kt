package com.dong.homeworkbuddy.core.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.help.HelpRepository
import com.dong.homeworkbuddy.feature.help.NotifyWorker
import com.dong.homeworkbuddy.feature.help.TelegramSender
import com.dong.homeworkbuddy.feature.review.LessonNotifyWorker
import com.dong.homeworkbuddy.feature.review.LessonRepository

/**
 * Creates the app's workers with their dependencies (WorkManager can only call an empty constructor).
 *
 * - The dependencies are lambdas. Why: WorkManager builds this factory when the app starts, but the
 *   database and the HTTP client should only be created when a worker really runs.
 * - It does not import AppContainer, so tests can pass fakes.
 * - An unknown worker returns null: WorkManager then uses its default factory.
 */
class AppWorkerFactory(
    private val helpRepository: () -> HelpRepository,
    private val lessonRepository: () -> LessonRepository,
    private val telegram: () -> TelegramSender,
    private val clock: () -> AppClock,
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        NotifyWorker::class.java.name ->
            NotifyWorker(appContext, workerParameters, helpRepository(), telegram(), clock())

        LessonNotifyWorker::class.java.name ->
            LessonNotifyWorker(appContext, workerParameters, lessonRepository(), telegram(), clock())

        else -> null
    }
}
