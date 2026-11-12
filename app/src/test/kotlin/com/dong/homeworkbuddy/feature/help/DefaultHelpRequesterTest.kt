package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DefaultHelpRequesterTest {
    private val now = Instant.parse("2026-11-11T09:30:00Z")
    private val repo = FakeHelpRepository()
    private val scheduled = mutableListOf<String>()
    private var scheduleError: Exception? = null
    private val requester = DefaultHelpRequester(
        repo = repo,
        scheduler = HelpNotifyScheduler { id ->
            scheduleError?.let { throw it }
            scheduled += id
        },
        clock = FixedAppClock(now),
    )

    @Test
    fun savesRequestThenSchedulesItsMessage() = runTest {
        requester.requestHelp("kid-2", "s1", "q0", HelpReason.TOO_MANY_TRIES)

        assertEquals(
            listOf(FakeHelpRepository.Created("kid-2", "s1", "q0", HelpReason.TOO_MANY_TRIES, now)),
            repo.created,
        )
        assertEquals(listOf("h1"), scheduled)
        assertEquals(HelpStatus.OPEN, repo.request("h1").status)
    }

    @Test
    fun pageRequestHasNoQuestion() = runTest {
        requester.requestHelp("kid-2", "s1", null, HelpReason.UNREADABLE)

        assertEquals(null, repo.created.single().questionId)
        assertEquals(listOf("h1"), scheduled)
    }

    @Test
    fun databaseErrorDoesNotThrowAndSchedulesNothing() = runTest {
        repo.createError = IllegalStateException("disk full")

        requester.requestHelp("kid-2", "s1", "q0", HelpReason.KID_ASKED)

        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun schedulerErrorDoesNotThrowAndKeepsTheRequest() = runTest {
        scheduleError = IllegalStateException("WorkManager is not initialized")

        requester.requestHelp("kid-2", "s1", "q0", HelpReason.KID_ASKED)

        // The parent still sees the request in parent mode.
        assertEquals(listOf("h1"), repo.open().map { it.id })
    }
}
