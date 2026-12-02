package com.dong.homeworkbuddy.core.sync

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.AiCallLogEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.review.LessonStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The SQLite triggers that fill sync_outbox (core/sync/SyncTables.kt). Room's schema JSON has no
 * triggers, so these tests check the behavior on a real database. [AppDatabase.inMemory] runs the
 * onCreate callback, so this is also the "fresh install" case.
 */
@RunWith(AndroidJUnit4::class)
class SyncTriggersTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** A profile, a session, a question; then an empty outbox. */
    private suspend fun baseRows() {
        db.profileDao().insertAll(listOf(profile()))
        db.checkSessionDao().insert(session())
        db.questionDao().insertAll(listOf(question()))
        db.exec("DELETE FROM sync_outbox")
    }

    @Test
    fun freshInstallHasTheTriggersAndTheStateRow() = runBlocking {
        assertEquals(ALL_TRIGGER_NAMES.toSet(), db.syncTriggerNames())
        val state = db.syncDao().state()!!
        assertEquals(1, state.id)
        assertEquals(false, state.applying)
        assertEquals(0L, state.pullCursor)
        // A real UUID: the server checks it with z.uuid().
        assertEquals(state.installId, UUID.fromString(state.installId).toString())
    }

    @Test
    fun insertUpdateAndDeleteGoToTheOutbox() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.checkSessionDao().insert(session())
        val inserted = db.outboxEntry("check_sessions", "s1")!!
        assertEquals("U", inserted.op)

        db.checkSessionDao().complete("s1", Instant.ofEpochMilli(9_000))
        val updated = db.outboxEntry("check_sessions", "s1")!!
        assertEquals("U", updated.op)
        assertTrue(updated.seq > inserted.seq)

        db.exec("DELETE FROM check_sessions WHERE id = 's1'")
        val deleted = db.outboxEntry("check_sessions", "s1")!!
        assertEquals("D", deleted.op)
        assertTrue(deleted.seq > updated.seq)
        assertEquals(1, db.syncDao().outbox().count { it.tableName == "check_sessions" })
    }

    @Test
    fun sameQuestionUpdatedTwiceThroughTheDaoKeepsOneEntryWithANewSeq() = runBlocking {
        baseRows()

        // Room writes with UPDATE OR ABORT. With INSERT OR REPLACE in the trigger the second update would fail.
        db.questionDao().update(question(label = "Bài 1b"))
        val first = db.outboxEntry("questions", "q1")!!
        db.questionDao().update(question(label = "Bài 1c"))
        val second = db.outboxEntry("questions", "q1")!!

        assertEquals(listOf(Triple("questions", "q1", "U")), db.outboxKeys())
        assertTrue(second.seq > first.seq)
    }

    @Test
    fun nextSeqOnlyGrows() = runBlocking {
        baseRows()
        val before = db.syncDao().state()!!.nextSeq

        db.questionDao().update(question(label = "x"))
        db.exec("DELETE FROM sync_outbox")
        db.questionDao().update(question(label = "y"))

        assertTrue(db.outboxEntry("questions", "q1")!!.seq > before + 1)
    }

    @Test
    fun applyingQueuesNothing() = runBlocking {
        db.withWriteTransaction {
            db.syncDao().setApplying(true)
            db.profileDao().insertAll(listOf(profile()))
            db.checkSessionDao().insert(session())
            db.syncDao().setApplying(false)
        }

        assertTrue(db.outboxKeys().isEmpty())

        // After the transaction the triggers work again.
        db.questionDao().insertAll(listOf(question()))
        assertEquals(listOf(Triple("questions", "q1", "U")), db.outboxKeys())
    }

    @Test
    fun reopeningTheDatabaseResetsApplying() = runBlocking {
        val name = "sync-triggers-test.db"
        context.deleteDatabase(name)
        val file = AppDatabase.build(context, name)
        try {
            file.syncDao().setApplying(true) // as if the app died inside a PullApplier transaction
            assertEquals(true, file.syncDao().state()!!.applying)
        } finally {
            file.close()
        }

        val reopened = AppDatabase.build(context, name)
        try {
            assertEquals(false, reopened.syncDao().state()!!.applying)
            reopened.profileDao().insertAll(listOf(profile()))
            assertEquals(listOf(Triple("profiles", "p1", "U")), reopened.outboxKeys())
        } finally {
            reopened.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun profilesAreQueuedOnlyOnInsert() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        val inserted = db.outboxEntry("profiles", "p1")!!

        db.profileDao().update("p1", "Bông", 3)

        assertEquals(inserted, db.outboxEntry("profiles", "p1"))
    }

    @Test
    fun draftLessonIsNotQueued() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.exec("DELETE FROM sync_outbox")

        db.lessonDao().insert(lesson())
        db.lessonPageDao().insert(page("pg1"))
        db.lessonDao().update(lesson().copy(title = "Bài 1"))
        db.lessonDao().delete("l1")

        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun leavingDraftQueuesTheLessonAndItsPages() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson())
        db.lessonPageDao().insert(page("pg1"))
        db.lessonPageDao().insert(page("pg2"))
        db.exec("DELETE FROM sync_outbox")

        val submitted = lesson().copy(status = LessonStatus.PENDING_REVIEW, submittedAt = Instant.ofEpochMilli(4_000))
        db.lessonDao().update(submitted)

        assertEquals(
            setOf(Triple("lessons", "l1", "U"), Triple("lesson_pages", "pg1", "U"), Triple("lesson_pages", "pg2", "U")),
            db.outboxKeys().toSet(),
        )

        // A later change of the lesson queues the lesson again, not the pages.
        db.exec("DELETE FROM sync_outbox")
        db.lessonDao().update(lesson().copy(status = LessonStatus.PENDING_REVIEW, title = "Bài 1"))
        assertEquals(listOf(Triple("lessons", "l1", "U")), db.outboxKeys())
    }

    @Test
    fun reviewItemsAreQueuedOnlyForTheSchedule() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.exec("DELETE FROM sync_outbox")

        // The server makes the items: an insert or a text change is not sent.
        db.reviewItemDao().insertAll(listOf(item("i1"), item("i2", similarOf = "i1")))
        db.exec("UPDATE review_items SET question = 'Hỏi khác' WHERE id = 'i1'")
        // v6: similarOf is not a schedule column either.
        db.exec("UPDATE review_items SET similarOf = NULL WHERE id = 'i2'")
        assertTrue(db.outboxKeys().isEmpty())

        // v8: retiredByParent is server data, not a tablet change.
        db.exec("UPDATE review_items SET retiredByParent = 1 WHERE id = 'i2'")
        assertTrue(db.outboxKeys().isEmpty())

        db.reviewItemDao().updateSchedule("i1", 2, LocalDate.of(2026, 11, 14), true)

        assertEquals(listOf(Triple("review_items", "i1", "U")), db.outboxKeys())
    }

    @Test
    fun reviewItemsAreQueuedForEverWrongAndBonusDate() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1"), item("i2")))
        db.exec("DELETE FROM sync_outbox")

        db.exec("UPDATE review_items SET everWrong = 1 WHERE id = 'i1'")
        db.exec("UPDATE review_items SET bonusDate = 20410 WHERE id = 'i2'")

        assertEquals(
            listOf(Triple("review_items", "i1", "U"), Triple("review_items", "i2", "U")),
            db.outboxKeys().sortedBy { it.second },
        )
    }

    @Test
    fun reviewVariantsAreNotSynced() = runBlocking {
        db.reviewVariantDao().replaceForItem(
            "i1",
            listOf(ReviewVariantEntity("v1", "i1", 1, "Hỏi", "Đáp", "", "")),
        )

        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun questionCascadeQueuesAttemptDeletes() = runBlocking {
        baseRows()
        db.attemptDao().insert(attempt("a1"))
        db.attemptDao().insert(attempt("a2"))
        db.exec("DELETE FROM sync_outbox")

        // A new read replaces the questions; CASCADE deletes their attempts.
        db.questionDao().replaceForSession("s1", listOf(question(id = "q2")))

        assertEquals(
            setOf(
                Triple("questions", "q1", "D"),
                Triple("attempts", "a1", "D"),
                Triple("attempts", "a2", "D"),
                Triple("questions", "q2", "U"),
            ),
            db.outboxKeys().toSet(),
        )
    }

    @Test
    fun noDeleteEntriesForLessonPagesAndReviewItems() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.lessonPageDao().insert(page("pg1"))
        db.reviewItemDao().insertAll(listOf(item("i1")))
        db.exec("DELETE FROM sync_outbox")

        db.lessonDao().delete("l1")

        assertEquals(listOf(Triple("lessons", "l1", "D")), db.outboxKeys())
    }

    @Test
    fun aiCallLogsAreNotSyncedButAppEventsAre() = runBlocking {
        db.aiCallLogDao().insert(
            AiCallLogEntity(
                id = "log1",
                kind = AiCallKind.READ,
                model = "claude-haiku-5-5",
                inputTokens = 1,
                outputTokens = 1,
                costMicroUsd = 1,
                ok = true,
                errorKind = null,
                errorDetail = null,
                at = Instant.EPOCH,
                durationMs = 1,
                responseText = null,
            ),
        )
        RoomErrorReporter(db.appEventDao(), FixedAppClock(Instant.EPOCH), "0.2.0", newId = { "e1" })
            .record(AppEventKind.NETWORK, "SocketTimeoutException", null)

        assertEquals(listOf(Triple("app_events", "e1", "U")), db.outboxKeys())
    }

    @Test
    fun rewardGrantsAreNotSynced() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.exec("DELETE FROM sync_outbox")
        val seqBefore = db.syncDao().state()!!.nextSeq
        val dao = db.rewardGrantDao()

        // Every kind of write the app does on reward_grants, outside applying (like RoomRewardRepository).
        dao.insertIfNew(rewardGrant("g1"))
        dao.markSeen(listOf("g1"))
        dao.markUsed("g1", Instant.ofEpochMilli(12_000))
        db.exec("DELETE FROM reward_grants")

        assertTrue(db.outboxKeys().isEmpty())
        assertEquals(seqBefore, db.syncDao().state()!!.nextSeq)
        val triggers = db.rows("SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name = 'reward_grants'")
        assertTrue(triggers.isEmpty())
    }

    @Test
    fun outboxFlowSeesTriggerWrites() = runBlocking {
        // SyncScheduler watches this Flow. Room must see the rows that a trigger wrote.
        db.profileDao().insertAll(listOf(profile()))

        assertEquals(1, withTimeout(5_000) { db.syncDao().outboxCountFlow().first { it > 0 } })
    }
}
