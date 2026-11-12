package com.dong.homeworkbuddy.core.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.work.ListenableWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

// The worker gets a context but never uses it. So a plain ContextWrapper is enough, and no Robolectric is needed.
class SyncWorkerTest {
    private val context: Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }
    private var answer: AppResult<Unit> = AppResult.Ok(Unit)
    private var syncs = 0
    private val runner = object : SyncRunner {
        override suspend fun sync(): AppResult<Unit> {
            syncs++
            return answer
        }

        override suspend fun pull(): AppResult<Unit> = error("the worker always runs a full sync")
    }
    private val factory = object : WorkerFactory() {
        override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
        ): ListenableWorker = SyncWorker(appContext, workerParameters, runner)
    }

    private suspend fun run(periodic: Boolean = false, attempt: Int = 0): Result {
        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setWorkerFactory(factory)
            .setInputData(workDataOf(SyncWorker.KEY_PERIODIC to periodic))
            .setRunAttemptCount(attempt)
            .build()
        return worker.doWork()
    }

    @Test
    fun okIsSuccess() = runTest {
        assertEquals(Result.success(), run())
        assertEquals(1, syncs)
    }

    @Test
    fun networkErrorIsRetriedUpToTheLastTry() = runTest {
        answer = AppResult.Error(AppError.Network)

        assertEquals(Result.retry(), run(attempt = 0))
        assertEquals(Result.retry(), run(attempt = SyncWorker.MAX_TRIES - 2))
        assertEquals(Result.failure(), run(attempt = SyncWorker.MAX_TRIES - 1))
    }

    @Test
    fun otherErrorIsFailure() = runTest {
        answer = AppResult.Error(AppError.Rejected("INVALID_BODY", "{}"))

        assertEquals(Result.failure(), run())
    }

    @Test
    fun periodicWorkNeverRetries() = runTest {
        answer = AppResult.Error(AppError.Network)

        assertEquals(Result.success(), run(periodic = true))
    }
}
