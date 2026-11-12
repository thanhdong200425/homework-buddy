package com.dong.homeworkbuddy.feature.character

import java.time.Instant

/**
 * A [StreakSource] for tests.
 * - [times] is called on every read. Tests pass a lambda that reads the fake repository, so a session
 *   saved by the ViewModel is in the list only if it was saved before the read.
 * - When [error] is set, every read throws it.
 */
class FakeStreakSource(private val times: () -> List<Instant> = { emptyList() }) : StreakSource {
    var error: Throwable? = null

    /** The profile id of every read, in order. */
    val calls = mutableListOf<String>()

    override suspend fun completedTimes(profileId: String): List<Instant> {
        calls += profileId
        error?.let { throw it }
        return times()
    }
}
