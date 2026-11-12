package com.dong.homeworkbuddy.core.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.dong.homeworkbuddy.core.sync.SyncRunner
import com.dong.homeworkbuddy.core.sync.SyncWorker

/**
 * Creates the app's workers with their dependencies (WorkManager can only call an empty constructor).
 *
 * - The dependency is a lambda. Why: WorkManager builds this factory when the app starts, but the
 *   database and the HTTP client should only be created when a worker really runs.
 * - It does not import AppContainer, so tests can pass fakes.
 * - An unknown worker returns null: WorkManager then uses its default factory.
 * - v2: the only worker is SyncWorker. Telegram is sent by the server, not by the tablet.
 */
class AppWorkerFactory(private val syncRunner: () -> SyncRunner) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        SyncWorker::class.java.name -> SyncWorker(appContext, workerParameters, syncRunner())
        else -> null
    }
}
