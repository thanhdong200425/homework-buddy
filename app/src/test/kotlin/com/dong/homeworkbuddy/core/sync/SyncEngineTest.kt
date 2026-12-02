package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// The SyncWorker logic with fakes. The "one read transaction" part is RoomSyncStore (androidTest).
class SyncEngineTest {
    private val store = FakeOutboxStore()
    private val remote = FakeSyncRemote()
    private val uploads = FakePhotoUploads()
    private val jpegs = FakeJpegSource(broken = setOf("broken.jpg"))
    private val reporter = FakeReporter()
    private val changes = FakeChangeStore()
    private val pins = FakePinSink()
    private val filesDir = File("files")

    private val applier = PullApplier(changes, pins, reporter)

    private val engine = SyncEngine(
        store = store,
        remote = remote,
        uploads = uploads,
        jpegs = jpegs,
        filesDir = filesDir,
        applier = applier,
        reporter = reporter,
        appVersion = "0.1.0",
    )

    @Test
    fun pushSendsInstallIdAndVersionThenPulls() = runTest {
        store.change("profiles", "p1")

        assertEquals(AppResult.Ok(Unit), engine.sync())

        assertEquals(listOf("push", "pull:0"), remote.events)
        val push = remote.pushes.single()
        assertEquals("install-1", push.installId)
        assertEquals("0.1.0", push.appVersion)
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun reviewQueueRestore_isAskedUntilTheServerSendsTheSnapshot_thenNeverAgain() = runTest {
        val state = ReviewQueueState("ri-1", retired = true, skipRevision = 0, skippedRevision = 0)
        // First sync: a full page (no snapshot yet), then the last page with the snapshot.
        val page = List(SyncEngine.PULL_PAGE) { entry(it + 1L, Change.ProfileUpdated("p1", "N$it", 2)) }
        remote.pulls.addLast(AppResult.Ok(PullAnswer(page, 200)))
        remote.pulls.addLast(AppResult.Ok(PullAnswer(emptyList(), 200, reviewQueue = listOf(state))))

        assertEquals(AppResult.Ok(Unit), engine.sync())
        assertEquals(listOf(state), changes.reviewQueue)
        assertEquals(listOf(true, true), remote.restoreFlags)

        // Second sync: the snapshot is stored, so the normal pull (reviewQueue=1) only.
        assertEquals(AppResult.Ok(Unit), engine.sync())
        assertEquals(listOf(true, true, false), remote.restoreFlags)
    }

    @Test
    fun variantsRestore_isAskedUntilTheServerSendsTheList_thenNeverAgain() = runTest {
        val variant = ReviewVariantDto("v1", "ri-1", 1, "Hỏi", "Đáp", "Gợi ý", "Tiêu chí")
        // The first answer has no list (an older server, or not the last page): ask again next time.
        remote.pulls.addLast(AppResult.Ok(PullAnswer(emptyList(), 0)))

        assertEquals(AppResult.Ok(Unit), engine.sync())
        assertEquals(listOf(true), remote.variantRestoreFlags)

        remote.pulls.addLast(AppResult.Ok(PullAnswer(emptyList(), 0, reviewVariants = listOf(variant))))
        assertEquals(AppResult.Ok(Unit), engine.sync())
        assertEquals(listOf(variant), changes.reviewVariants)
        assertEquals(listOf(true, true), remote.variantRestoreFlags)

        // Stored: the normal pull (variants=1) only.
        assertEquals(AppResult.Ok(Unit), engine.sync())
        assertEquals(listOf(true, true, false), remote.variantRestoreFlags)
    }

    @Test
    fun emptyOutboxOnlyPulls() = runTest {
        assertEquals(AppResult.Ok(Unit), engine.sync())

        assertEquals(listOf("pull:0"), remote.events)
    }

    @Test
    fun onlyAckedEntriesAreDeleted() = runTest {
        store.change("questions", "q1")
        store.change("questions", "q2")
        store.change("attempts", "a1")
        // The server stores q1 and a1, and does not ack q2 (for example a row its zod check refused).
        remote.pushAnswer = { request ->
            AppResult.Ok(PushAnswer(request.rows.filter { it.id != "q2" }.map { ackKey(it.table, it.id, it.seq) }))
        }

        engine.sync()

        assertEquals(listOf("q2"), store.entries.map { it.id })
    }

    @Test
    fun entryChangedDuringThePushIsKeptWithItsNewSeq() = runTest {
        store.change("questions", "q1")
        var newSeq = -1L
        remote.duringPush = {
            // The child changes the same question while the first push is on the way.
            if (remote.pushes.size ==
                1
            ) {
                newSeq = store.change("questions", "q1", FakeOutboxStore.rowOf("q1", "label" to "new"))
            }
        }
        remote.pushAnswer = { request ->
            // The server acks what it got. For the first push that is the old seq.
            AppResult.Ok(PushAnswer(request.rows.map { ackKey(it.table, it.id, it.seq) }))
        }

        engine.sync()

        // The first push sent seq 1. Its ack did not delete the newer entry, so a second push sent it.
        assertEquals(listOf(1L, newSeq), remote.pushes.map { it.rows.single().seq })
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun entryChangedDuringPushStaysWhenTheRunEnds() = runTest {
        store.change("questions", "q1")
        remote.duringPush = { if (remote.pushes.size == 1) store.change("questions", "q1") }
        // Network error on the second push: the new entry must still be there for the next run.
        remote.pushAnswer = { request ->
            if (remote.pushes.size == 1) {
                AppResult.Ok(PushAnswer(request.rows.map { ackKey(it.table, it.id, it.seq) }))
            } else {
                AppResult.Error(AppError.Network)
            }
        }

        engine.sync()

        assertEquals(listOf(2L), store.entries.map { it.seq })
    }

    @Test
    fun photosAreUploadedBeforeTheirRowsArePushed() = runTest {
        store.change("photos", "ph1", FakeOutboxStore.rowOf("ph1", "path" to "photos/s1/ph1.jpg"))
        store.change("lesson_pages", "pg1", FakeOutboxStore.rowOf("pg1", "path" to "lessons/l1/pg1.jpg"))
        store.change("photos", "ph2", FakeOutboxStore.rowOf("ph2", "path" to "photos/s1/ph2.jpg"))
        uploads.uploaded += "ph2" // HomeworkAi uploaded it before the AI call

        engine.sync()

        assertEquals(listOf("photo:ph1", "photo:pg1", "push", "pull:0"), remote.events)
        assertEquals(listOf(File(filesDir, "photos/s1/ph1.jpg"), File(filesDir, "lessons/l1/pg1.jpg")), jpegs.files)
        assertEquals(setOf("ph1", "pg1", "ph2"), uploads.uploaded)
    }

    @Test
    fun failedPhotoUploadStopsBeforeThePush() = runTest {
        store.change("photos", "ph1", FakeOutboxStore.rowOf("ph1", "path" to "photos/s1/ph1.jpg"))
        remote.photoErrors["ph1"] = AppError.Network

        assertEquals(AppResult.Error(AppError.Network), engine.sync())

        assertEquals(listOf("photo:ph1"), remote.events)
        assertEquals(1, store.entries.size)
        assertTrue(uploads.uploaded.isEmpty())
    }

    @Test
    fun brokenOrRejectedPhotoIsReportedAndItsRowIsPushedAnyway() = runTest {
        store.change("photos", "ph1", FakeOutboxStore.rowOf("ph1", "path" to "photos/s1/broken.jpg"))
        store.change("photos", "ph2", FakeOutboxStore.rowOf("ph2", "path" to "photos/s1/ph2.jpg"))
        remote.photoErrors["ph2"] = AppError.Rejected("INVALID_BODY", "{}")

        assertEquals(AppResult.Ok(Unit), engine.sync())

        assertEquals(listOf("photo:ph2", "push", "pull:0"), remote.events)
        assertEquals(
            listOf("PHOTO_SAVE:SyncEngine:PHOTO_UNREADABLE", "PHOTO_SAVE:SyncEngine:PHOTO_REJECTED"),
            reporter.events,
        )
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun deletedPhotoRowIsNotUploaded() = runTest {
        store.change("photos", "ph1", op = "D")

        engine.sync()

        assertEquals(listOf("push", "pull:0"), remote.events)
    }

    @Test
    fun batchesHaveAtMost100Rows() = runTest {
        repeat(250) { store.change("attempts", "a$it") }

        engine.sync()

        assertEquals(listOf(100, 100, 50), remote.pushes.map { it.rows.size })
        assertTrue(store.readLimits.all { it == 100 })
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun batchesFitIn128Kilobytes() = runTest {
        // 10 rows of about 30 KB: at most 4 fit in one body.
        val text = "ă".repeat(15_000) // 2 bytes each in UTF-8
        repeat(10) { store.change("questions", "q$it", FakeOutboxStore.rowOf("q$it", "taskText" to text)) }

        engine.sync()

        assertEquals(listOf(4, 4, 2), remote.pushes.map { it.rows.size })
        for (push in remote.pushes) {
            val bytes = SyncJson.encodeToString(PushRequest.serializer(), push).toByteArray(Charsets.UTF_8).size
            assertTrue("body has $bytes bytes", bytes <= SyncEngine.MAX_BODY_BYTES)
        }
    }

    @Test
    fun rowTooBigAloneIsSkippedAndReported() = runTest {
        store.change("lessons", "big", FakeOutboxStore.rowOf("big", "sourceText" to "x".repeat(200_000)))
        store.change("questions", "q1")

        engine.sync()

        assertEquals(listOf(listOf("q1")), remote.pushes.map { push -> push.rows.map { it.id } })
        assertEquals(listOf("big"), store.entries.map { it.id })
        assertTrue(reporter.events.contains("OTHER:SyncEngine:ROW_TOO_BIG_lessons"))
    }

    @Test
    fun parentsArePushedBeforeChildren() = runTest {
        store.change("attempts", "a1")
        store.change("questions", "q1")
        store.change("check_sessions", "s1")
        store.change("profiles", "p1")

        engine.sync()

        assertEquals(listOf("p1", "s1", "q1", "a1"), remote.pushes.single().rows.map { it.id })
    }

    @Test
    fun noAckAtAllStopsTheLoop() = runTest {
        store.change("questions", "q1")
        remote.pushAnswer = { AppResult.Ok(PushAnswer(emptyList())) }

        assertEquals(AppResult.Ok(Unit), engine.sync())

        assertEquals(1, remote.pushes.size)
        assertEquals(1, store.entries.size)
    }

    @Test
    fun networkErrorOnPushSkipsThePull() = runTest {
        store.change("questions", "q1")
        remote.pushAnswer = { AppResult.Error(AppError.Network) }

        assertEquals(AppResult.Error(AppError.Network), engine.sync())

        assertEquals(listOf("push"), remote.events)
        assertEquals(1, store.entries.size)
    }

    @Test
    fun rejectedPushStillPulls() = runTest {
        store.change("questions", "q1")
        remote.pushAnswer = { AppResult.Error(AppError.Rejected("INVALID_BODY", "{}")) }

        val result = engine.sync()

        assertEquals(AppResult.Error(AppError.Rejected("INVALID_BODY", "{}")), result)
        assertEquals(listOf("push", "pull:0"), remote.events)
    }

    @Test
    fun rowsSavedDuringThePullArePushedInTheSameRun() = runTest {
        remote.pulls.addLast(AppResult.Ok(PullAnswer(emptyList(), 3)))
        // The pull "takes a while" and the child saves an attempt meanwhile.
        val pullWithChange = object : SyncRemote by remote {
            override suspend fun pull(
                after: Long,
                restoreReviewQueue: Boolean,
                restoreVariants: Boolean,
            ): AppResult<PullAnswer> {
                store.change("attempts", "a1")
                return remote.pull(after, restoreReviewQueue, restoreVariants)
            }
        }
        val engine =
            SyncEngine(
                store,
                pullWithChange,
                uploads,
                jpegs,
                filesDir,
                PullApplier(changes, pins, reporter),
                reporter,
                "v",
            )

        engine.sync()

        assertEquals(listOf("pull:0", "push"), remote.events)
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun pullAppliesAndSavesTheCursor() = runTest {
        changes.cursor = 5
        val change = entry(6, Change.ProfileUpdated("p1", "Bông", 3))
        remote.pulls.addLast(AppResult.Ok(PullAnswer(listOf(change), 6)))

        assertEquals(AppResult.Ok(Unit), engine.pull())

        assertEquals(listOf("pull:5"), remote.events)
        assertEquals(listOf(FakeChangeStore.Applied(listOf(change), 6)), changes.applied)
        assertEquals(6L, changes.cursor)
    }

    @Test
    fun fullPullPageIsFollowedByAnotherPull() = runTest {
        val page = List(SyncEngine.PULL_PAGE) { entry(it + 1L, Change.ProfileUpdated("p1", "N$it", 2)) }
        remote.pulls.addLast(AppResult.Ok(PullAnswer(page, 200)))
        remote.pulls.addLast(AppResult.Ok(PullAnswer(emptyList(), 210)))

        engine.pull()

        assertEquals(listOf("pull:0", "pull:200"), remote.events)
        assertEquals(210L, changes.cursor)
    }

    @Test
    fun onlyPullPagesWithChangesMoveTheAppliedCount() = runTest {
        // The foreground loop: a pull with a rename from the web, then two pulls with nothing new.
        remote.pulls.addLast(AppResult.Ok(PullAnswer(listOf(entry(1, Change.ProfileUpdated("p1", "Bin", 4))), 1)))

        engine.pull()
        engine.pull()
        engine.sync()

        assertEquals(listOf("pull:0", "pull:1", "pull:1"), remote.events)
        assertEquals(1L, applier.appliedBatches.value)
    }

    @Test
    fun pullErrorKeepsTheCursor() = runTest {
        changes.cursor = 4
        remote.pulls.addLast(AppResult.Error(AppError.ServerBusy))

        assertEquals(AppResult.Error(AppError.ServerBusy), engine.pull())

        assertTrue(changes.applied.isEmpty())
        assertEquals(4L, changes.cursor)
    }
}
