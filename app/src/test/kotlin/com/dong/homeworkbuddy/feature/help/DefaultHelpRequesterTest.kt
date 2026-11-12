package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DefaultHelpRequesterTest {
    private val now = Instant.parse("2026-11-11T09:30:00Z")
    private val repo = FakeHelpRepository()
    private val requester = DefaultHelpRequester(repo = repo, clock = FixedAppClock(now))

    @Test
    fun savesOneOpenRequestAndNothingElse() = runTest {
        requester.requestHelp("kid-2", "s1", "q0", HelpReason.TOO_MANY_TRIES)

        assertEquals(
            listOf(FakeHelpRepository.Created("kid-2", "s1", "q0", HelpReason.TOO_MANY_TRIES, now)),
            repo.created,
        )
        val request = repo.request("h1")
        assertEquals(HelpStatus.OPEN, request.status)
        // No Telegram on the tablet any more: the server sends it after the sync.
        assertNull(request.notifyResult)
        assertTrue(repo.notified.isEmpty())
    }

    @Test
    fun pageRequestHasNoQuestion() = runTest {
        requester.requestHelp("kid-2", "s1", null, HelpReason.UNREADABLE)

        assertEquals(null, repo.created.single().questionId)
        assertEquals(listOf("h1"), repo.open().map { it.id })
    }

    @Test
    fun databaseErrorDoesNotThrow() = runTest {
        repo.createError = IllegalStateException("disk full")

        requester.requestHelp("kid-2", "s1", "q0", HelpReason.KID_ASKED)

        assertTrue(repo.created.isEmpty())
        assertTrue(repo.open().isEmpty())
    }
}
