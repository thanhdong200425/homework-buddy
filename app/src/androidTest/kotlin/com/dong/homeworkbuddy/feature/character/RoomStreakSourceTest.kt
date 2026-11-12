package com.dong.homeworkbuddy.feature.character

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.CheckSessionEntity
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewSessionEntity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class RoomStreakSourceTest {
    private lateinit var db: AppDatabase
    private lateinit var source: RoomStreakSource

    @Before
    fun setUp() = runBlocking {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        source = RoomStreakSource(db)
        db.profileDao().insertAll(listOf(ProfileEntity(KID2, "Mèo", 2), ProfileEntity(KID4, "Cún", 4)))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun noSessions_isEmpty() = runTest {
        assertTrue(source.completedTimes(KID2).isEmpty())
        assertTrue(source.completedTimes("missing").isEmpty())
    }

    @Test
    fun finishedSessionsOfBothTables_onlyOfThisChild() = runTest {
        // Kid 2: two finished check sessions, one open check session, one finished and one open review session.
        checkSession("c1", KID2, completedAt = at("2026-11-09T09:00:00Z"))
        checkSession("c2", KID2, completedAt = at("2026-11-11T01:00:00.123Z"))
        checkSession("c3", KID2, completedAt = null)
        reviewSession("r1", KID2, completedAt = at("2026-11-10T09:30:00Z"))
        reviewSession("r2", KID2, completedAt = null)
        // Kid 4: one of each table. They must not count for kid 2.
        checkSession("c4", KID4, completedAt = at("2026-11-08T09:00:00Z"))
        reviewSession("r4", KID4, completedAt = at("2026-11-07T09:00:00Z"))

        // The contract allows any order, so compare sorted lists.
        assertEquals(
            listOf(at("2026-11-09T09:00:00Z"), at("2026-11-10T09:30:00Z"), at("2026-11-11T01:00:00.123Z")),
            source.completedTimes(KID2).sorted(),
        )
        assertEquals(
            listOf(at("2026-11-07T09:00:00Z"), at("2026-11-08T09:00:00Z")),
            source.completedTimes(KID4).sorted(),
        )
    }

    @Test
    fun onlyReviewSessions_areCounted() = runTest {
        reviewSession("r1", KID2, completedAt = at("2026-11-10T09:30:00Z"))

        assertEquals(listOf(at("2026-11-10T09:30:00Z")), source.completedTimes(KID2))
    }

    @Test
    fun sameTimeInBothTables_isKeptTwice() = runTest {
        // Two sessions are two sessions. Streaks.celebration counts them, so the source must not merge them.
        checkSession("c1", KID2, completedAt = at("2026-11-11T09:00:00Z"))
        reviewSession("r1", KID2, completedAt = at("2026-11-11T09:00:00Z"))

        assertEquals(2, source.completedTimes(KID2).size)
    }

    private suspend fun checkSession(id: String, profileId: String, completedAt: Instant?) {
        db.checkSessionDao().insert(CheckSessionEntity(id, profileId, startedAt = START, completedAt = completedAt))
    }

    private suspend fun reviewSession(id: String, profileId: String, completedAt: Instant?) {
        db.reviewSessionDao().insert(ReviewSessionEntity(id, profileId, startedAt = START, completedAt = completedAt))
    }

    private fun at(text: String): Instant = Instant.parse(text)

    private companion object {
        const val KID2 = "kid-2"
        const val KID4 = "kid-4"
        val START: Instant = Instant.parse("2026-11-01T00:00:00Z")
    }
}
