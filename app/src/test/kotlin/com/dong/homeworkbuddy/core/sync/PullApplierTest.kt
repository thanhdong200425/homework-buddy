package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.feature.check.Outcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// The database part of each change kind is RoomSyncStore (androidTest). Here: what goes to the store,
// the cursor, and the PIN after the commit.
class PullApplierTest {
    private val store = FakeChangeStore(cursor = 10)
    private val pins = FakePinSink()
    private val reporter = FakeReporter()
    private val applier = PullApplier(store, pins, reporter)

    private val lesson = Change.LessonDecided(
        lessonId = "l1",
        status = DecidedStatus.READY,
        title = "Bài 1",
        subject = Subject.TIENG_VIET,
        reviewedAt = 1_000,
        items = listOf(
            ReviewItemDto("i1", "l1", "p1", 0, "Q", "A", "", "", "", ReviewOrigin.BOOK, 1, null, null, 1_000_000),
        ),
    )
    private val help = Change.HelpResolved(
        helpId = "h1",
        questionId = "q1",
        note = "",
        resolvedAt = 2_000,
        questionPatch = QuestionPatch(PatchStatus.CORRECT, Outcome.BY_PARENT, null, null, "Đúng", emptyList()),
    )
    private val profile = Change.ProfileUpdated("p1", "Bông", 3)

    @Test
    fun everyChangeKindAndTheCursorGoInOneApply() = runTest {
        val changes = listOf(entry(11, lesson), entry(12, help), entry(13, profile))

        applier.applyPull(PullAnswer(changes, 13))

        assertEquals(listOf(FakeChangeStore.Applied(changes, 13)), store.applied)
        assertEquals(13L, applier.cursor())
        assertTrue(pins.calls.isEmpty())
    }

    @Test
    fun emptyPullStillSavesTheNewCursor() = runTest {
        // The server looked at our own rows only (they are not sent back), so the cursor moves anyway.
        applier.applyPull(PullAnswer(emptyList(), 25))

        assertEquals(25L, store.cursor)
    }

    @Test
    fun decisionAnswerKeepsTheCursor() = runTest {
        applier.apply(entry(30, help))

        assertEquals(listOf(FakeChangeStore.Applied(listOf(entry(30, help)), null)), store.applied)
        assertEquals(10L, store.cursor)
    }

    @Test
    fun pinIsSetAfterTheCommitOnce() = runTest {
        var appliesBeforePin = -1
        pins.onSet = { appliesBeforePin = store.applied.size }
        val pin = entry(11, Change.PinSet("c2FsdA==", "aGFzaA==", 120_000), decisionId = "pin-1")

        applier.applyPull(PullAnswer(listOf(pin), 11))
        // The same row again (for example a retried pull): no second write.
        applier.applyPull(PullAnswer(listOf(pin), 11))

        assertEquals(listOf(FakePinSink.Call("c2FsdA==", "aGFzaA==", 120_000)), pins.calls)
        assertEquals(1, appliesBeforePin)
    }

    @Test
    fun pinWithoutSaltOrHashIsSkipped() = runTest {
        applier.applyPull(PullAnswer(listOf(entry(11, Change.PinSet(null, null, 120_000))), 11))
        applier.applyPull(PullAnswer(listOf(entry(12, Change.PinSet("c2FsdA==", null, 120_000))), 12))

        assertTrue(pins.calls.isEmpty())
    }

    @Test
    fun onlyTheNewestPinOfAPullIsSet() = runTest {
        applier.applyPull(
            PullAnswer(
                listOf(
                    entry(11, Change.PinSet("b2xk", "b2xk", 120_000)),
                    entry(12, profile),
                    entry(13, Change.PinSet("bmV3", "bmV3", 150_000)),
                ),
                13,
            ),
        )

        assertEquals(listOf(FakePinSink.Call("bmV3", "bmV3", 150_000)), pins.calls)
    }

    @Test
    fun pinThatCouldNotBeSavedIsTriedAgainAndReported() = runTest {
        pins.answer = AppResult.Error(AppError.Unexpected("pin store write failed"))
        val pin = entry(11, Change.PinSet("c2FsdA==", "aGFzaA==", 120_000))

        applier.applyPull(PullAnswer(listOf(pin), 11))
        pins.answer = AppResult.Ok(Unit)
        applier.apply(pin)

        assertEquals(2, pins.calls.size)
        assertEquals(listOf("OTHER:PullApplier:PIN_NOT_SAVED"), reporter.events)
    }

    @Test
    fun pullWithChangesMovesTheAppliedCountOnce() = runTest {
        applier.applyPull(PullAnswer(listOf(entry(11, lesson), entry(12, help), entry(13, profile)), 13))

        // One batch, not one per change: the open screen reads its data again once.
        assertEquals(1L, applier.appliedBatches.value)
    }

    @Test
    fun emptyPullDoesNotMoveTheAppliedCount() = runTest {
        // The foreground loop pulls every 15 s. Most pulls bring nothing, and then no screen reloads.
        applier.applyPull(PullAnswer(emptyList(), 25))
        applier.applyPull(PullAnswer(emptyList(), 25))

        assertEquals(0L, applier.appliedBatches.value)
    }

    @Test
    fun pullWhereEveryChangeWasSkippedDoesNotMoveTheAppliedCount() = runTest {
        store.failingKinds = listOf("LESSON_DECIDED", "PROFILE_UPDATED")

        applier.applyPull(PullAnswer(listOf(entry(11, lesson), entry(12, profile)), 12))

        assertEquals(0L, applier.appliedBatches.value)
    }

    @Test
    fun pullWhereSomeChangesWereSkippedMovesTheAppliedCount() = runTest {
        store.failingKinds = listOf("LESSON_DECIDED")

        applier.applyPull(PullAnswer(listOf(entry(11, lesson), entry(12, profile)), 12))

        assertEquals(1L, applier.appliedBatches.value)
    }

    @Test
    fun eachDecisionAnswerMovesTheAppliedCount() = runTest {
        applier.apply(entry(30, help))
        applier.apply(entry(31, profile))

        assertEquals(2L, applier.appliedBatches.value)
    }

    @Test
    fun skippedChangesAreReportedAfterTheCommit() = runTest {
        store.failingKinds = listOf("LESSON_DECIDED")

        applier.applyPull(PullAnswer(listOf(entry(11, lesson)), 11))

        assertEquals(listOf("OTHER:PullApplier:SKIPPED_LESSON_DECIDED"), reporter.events)
        assertEquals(11L, store.cursor)
    }
}
