package com.dong.homeworkbuddy.feature.review

import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

// Same idea as WorkManagerHelpSchedulerTest: record the one WorkManager call and check its arguments.
class WorkManagerLessonSchedulerTest {
    private data class Call(val name: String, val policy: ExistingWorkPolicy, val request: OneTimeWorkRequest)

    private val calls = mutableListOf<Call>()
    private val scheduler = WorkManagerLessonScheduler { name, policy, request -> calls += Call(name, policy, request) }

    @Test
    fun sameLessonTwiceUsesOneUniqueNameWithKeep() {
        scheduler.schedule("l1")
        scheduler.schedule("l1")

        assertEquals(listOf("lesson-l1", "lesson-l1"), calls.map { it.name })
        assertEquals(listOf(ExistingWorkPolicy.KEEP, ExistingWorkPolicy.KEEP), calls.map { it.policy })
    }

    @Test
    fun otherLessonGetsItsOwnWorkAndNotAHelpName() {
        scheduler.schedule("l1")
        scheduler.schedule("l2")

        assertNotEquals(calls[0].name, calls[1].name)
        assertEquals("l2", calls[1].request.workSpec.input.getString(LessonNotifyWorker.KEY_LESSON_ID))
        // A lesson id and a help id can be the same text, so the prefixes must differ.
        assertNotEquals("help-l1", calls[0].name)
    }

    @Test
    fun workWaitsForNetworkAndBacksOffFrom30Seconds() {
        scheduler.schedule("l1")

        val spec = calls.single().request.workSpec
        assertEquals(LessonNotifyWorker::class.java.name, spec.workerClassName)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(30_000L, spec.backoffDelayDuration)
    }
}
