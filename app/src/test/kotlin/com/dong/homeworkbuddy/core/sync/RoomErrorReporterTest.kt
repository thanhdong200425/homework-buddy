package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.data.dao.AppEventDao
import com.dong.homeworkbuddy.core.data.entities.AppEventEntity
import com.dong.homeworkbuddy.core.time.FixedAppClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class RoomErrorReporterTest {
    private class FakeDao : AppEventDao {
        val inserted = mutableListOf<AppEventEntity>()
        var error: Exception? = null

        override suspend fun insert(event: AppEventEntity) {
            error?.let { throw it }
            inserted += event
        }

        override suspend fun latest(limit: Int): List<AppEventEntity> = inserted.takeLast(limit).reversed()
    }

    private val dao = FakeDao()
    private val clock = FixedAppClock(Instant.parse("2026-11-12T03:00:00.123456Z"))
    private val reporter = RoomErrorReporter(dao, clock, appVersion = "0.2.0", newId = { "e1" })

    @Test
    fun savesOneEventWithVersionAndTime() = runTest {
        reporter.record(AppEventKind.NETWORK, "SocketTimeoutException", "p1")

        assertEquals(
            listOf(
                AppEventEntity(
                    id = "e1",
                    profileId = "p1",
                    kind = AppEventKind.NETWORK,
                    detail = "SocketTimeoutException",
                    appVersion = "0.2.0",
                    at = Instant.parse("2026-11-12T03:00:00.123Z"),
                ),
            ),
            dao.inserted,
        )
    }

    @Test
    fun longDetailIsCut() = runTest {
        reporter.record(AppEventKind.OTHER, "x".repeat(500), null)

        assertEquals(RoomErrorReporter.MAX_DETAIL, dao.inserted.single().detail.length)
    }

    @Test
    fun databaseErrorIsDropped() = runTest {
        dao.error = IllegalStateException("database is locked")

        // Must not throw.
        reporter.record(AppEventKind.CRASH, "NullPointerException", null)

        assertEquals(0, dao.inserted.size)
    }
}
