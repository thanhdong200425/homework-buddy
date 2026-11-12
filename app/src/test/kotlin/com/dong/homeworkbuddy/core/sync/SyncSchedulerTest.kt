package com.dong.homeworkbuddy.core.sync

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

// A real WorkManager needs Android, so the queue records its calls (same as WorkManagerHelpSchedulerTest).
@OptIn(ExperimentalCoroutinesApi::class)
class SyncSchedulerTest {
    private val unique = mutableListOf<Pair<String, ExistingWorkPolicy>>()
    private val uniqueRequests = mutableListOf<OneTimeWorkRequest>()
    private val periodic = mutableListOf<Pair<String, PeriodicWorkRequest>>()
    private val queue = object : SyncWorkQueue {
        override fun enqueueUnique(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest) {
            unique += name to policy
            uniqueRequests += request
        }

        override fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest) {
            assertEquals(ExistingPeriodicWorkPolicy.KEEP, policy)
            periodic += name to request
        }
    }
    private var pulls = 0
    private var syncs = 0
    private val runner = object : SyncRunner {
        override suspend fun sync(): AppResult<Unit> {
            syncs++
            return AppResult.Ok(Unit)
        }

        override suspend fun pull(): AppResult<Unit> {
            pulls++
            return AppResult.Ok(Unit)
        }
    }
    private val outbox = MutableStateFlow(0)

    private fun TestScope.scheduler() = SyncScheduler(outbox, queue, runner, backgroundScope)

    @Test
    fun startAddsThePeriodicWorkOnce() = runTest {
        val scheduler = scheduler()

        scheduler.start()
        scheduler.start()
        runCurrent()

        val (name, request) = periodic.single()
        assertEquals("sync-periodic", name)
        assertEquals(TimeUnit.MINUTES.toMillis(15), request.workSpec.intervalDuration)
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertTrue(request.workSpec.input.getBoolean(SyncWorker.KEY_PERIODIC, false))
        assertEquals(SyncWorker::class.java.name, request.workSpec.workerClassName)
    }

    @Test
    fun newOutboxRowsStartTheSyncWorkAbout2SecondsLater() = runTest {
        scheduler().start()
        runCurrent()
        assertTrue(unique.isEmpty())

        outbox.value = 3
        runCurrent()
        advanceTimeBy(1_999)
        runCurrent()
        assertTrue(unique.isEmpty())
        advanceTimeBy(1)
        runCurrent()

        assertEquals(listOf("sync" to ExistingWorkPolicy.KEEP), unique)
        val spec = uniqueRequests.single().workSpec
        assertEquals(SyncWorker::class.java.name, spec.workerClassName)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
    }

    @Test
    fun emptyOutboxStartsNothing() = runTest {
        scheduler().start()
        outbox.value = 0
        advanceTimeBy(10_000)
        runCurrent()

        assertTrue(unique.isEmpty())
    }

    @Test
    fun foregroundPullsEvery15SecondsUntilBackground() = runTest {
        val scheduler = scheduler()

        scheduler.onForeground()
        scheduler.onForeground() // a second call does not start a second loop
        runCurrent()
        assertEquals(1, pulls)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(2, pulls)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(3, pulls)

        scheduler.onBackground()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(3, pulls)

        scheduler.onForeground()
        runCurrent()
        assertEquals(4, pulls)
    }

    @Test
    fun syncNowPushesAndPulls() = runTest {
        assertEquals(AppResult.Ok(Unit), scheduler().syncNow())

        assertEquals(1, syncs)
    }
}
