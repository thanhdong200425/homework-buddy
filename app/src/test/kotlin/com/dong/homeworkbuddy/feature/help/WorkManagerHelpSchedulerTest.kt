package com.dong.homeworkbuddy.feature.help

import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

// A real WorkManager needs Android (its database is SQLite), and this project has no Robolectric.
// So the test records the one WorkManager call and checks its arguments. KEEP + one name per request
// is what makes WorkManager keep a single work for a request.
class WorkManagerHelpSchedulerTest {
    private data class Call(val name: String, val policy: ExistingWorkPolicy, val request: OneTimeWorkRequest)

    private val calls = mutableListOf<Call>()
    private val scheduler = WorkManagerHelpScheduler { name, policy, request -> calls += Call(name, policy, request) }

    @Test
    fun sameRequestTwiceUsesOneUniqueNameWithKeep() {
        scheduler.schedule("h1")
        scheduler.schedule("h1")

        assertEquals(listOf("help-h1", "help-h1"), calls.map { it.name })
        assertEquals(listOf(ExistingWorkPolicy.KEEP, ExistingWorkPolicy.KEEP), calls.map { it.policy })
    }

    @Test
    fun otherRequestGetsItsOwnWork() {
        scheduler.schedule("h1")
        scheduler.schedule("h2")

        assertNotEquals(calls[0].name, calls[1].name)
        assertEquals("h2", calls[1].request.workSpec.input.getString(NotifyWorker.KEY_HELP_ID))
    }

    @Test
    fun workWaitsForNetworkAndBacksOffFrom30Seconds() {
        scheduler.schedule("h1")

        val spec = calls.single().request.workSpec
        assertEquals(NotifyWorker::class.java.name, spec.workerClassName)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(30_000L, spec.backoffDelayDuration)
        assertEquals("h1", spec.input.getString(NotifyWorker.KEY_HELP_ID))
    }
}
