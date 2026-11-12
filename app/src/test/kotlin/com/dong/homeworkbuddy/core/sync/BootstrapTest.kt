package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BootstrapTest {
    private class FakeStore(var profiles: Boolean = false) : BootstrapStore {
        val restored = mutableListOf<BootstrapAnswer>()

        override suspend fun hasProfiles(): Boolean = profiles

        override suspend fun restore(answer: BootstrapAnswer): Boolean {
            restored += answer
            profiles = true
            return true
        }
    }

    private val store = FakeStore()
    private var calls = 0
    private var answer: AppResult<BootstrapAnswer> = AppResult.Ok(
        BootstrapAnswer(emptyList(), emptyList(), emptyList(), 0),
    )
    private val bootstrap = Bootstrap(
        remote = {
            calls++
            answer
        },
        store = store,
    )
    private var seeded = 0
    private val seed: suspend () -> Unit = { seeded++ }

    private val serverData = BootstrapAnswer(
        profiles = listOf(BootstrapProfile("p1", "Na", 2), BootstrapProfile("p2", "Bin", 4)),
        lessons = listOf(BootstrapLesson("l1", "p1", Subject.TOAN, "Bài 1", "Văn bản", true, 1, 2, 3)),
        items = listOf(
            ReviewItemDto("i1", "l1", "p1", 0, "Q", "A", "", "", "", ReviewOrigin.BOOK, 2, 20_405, true, 3_000),
        ),
        cursor = 77,
    )

    @Test
    fun serverWithProfilesRestoresThemAndDoesNotSeed() = runTest {
        answer = AppResult.Ok(serverData)

        bootstrap.ensureProfiles(seed)

        assertEquals(listOf(serverData), store.restored)
        assertEquals(0, seeded)
    }

    @Test
    fun emptyServerSeedsLikeBefore() = runTest {
        bootstrap.ensureProfiles(seed)

        assertEquals(1, seeded)
        assertTrue(store.restored.isEmpty())
    }

    @Test
    fun networkErrorOnTheFirstStartDoesNotSeedAndReturnsTheError() = runTest {
        // Seeding here made new ids, and the server ended with 4 children (v2 P2 test).
        answer = AppResult.Error(AppError.Network)

        val result = bootstrap.ensureProfiles(seed)

        assertEquals(AppResult.Error(AppError.Network), result)
        assertEquals(0, seeded)
        assertTrue(store.restored.isEmpty())
    }

    @Test
    fun serverErrorDoesNotSeed() = runTest {
        answer = AppResult.Error(AppError.ServerBusy)

        val result = bootstrap.ensureProfiles(seed)

        assertTrue(result is AppResult.Error)
        assertEquals(0, seeded)
    }

    @Test
    fun noServerConfiguredSeeds() = runTest {
        answer = AppResult.Error(AppError.MissingConfig)

        val result = bootstrap.ensureProfiles(seed)

        assertEquals(AppResult.Ok(Unit), result)
        assertEquals(1, seeded)
    }

    @Test
    fun profilesOnTheTabletMakeNoRequest() = runTest {
        store.profiles = true

        bootstrap.ensureProfiles(seed)

        assertEquals(0, calls)
        assertEquals(0, seeded)
    }
}
