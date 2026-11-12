package com.dong.homeworkbuddy.feature.review

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.ImagePrep
import com.dong.homeworkbuddy.feature.review.FakeLessonAi.Companion.extract
import com.dong.homeworkbuddy.feature.review.FakeLessonAi.Companion.item
import com.dong.homeworkbuddy.feature.review.FakeLessonAi.Companion.unreadable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Instant

// The fakes answer at once, and Main is an unconfined test dispatcher. So every action has finished
// when the call returns, and the tests can read uiState.value directly.
@OptIn(ExperimentalCoroutinesApi::class)
class AddLessonViewModelTest {
    private val repo = FakeLessonRepository()
    private val ai = FakeLessonAi()
    private var prepError: AppError? = null
    private val clock = FixedAppClock(Instant.parse("2026-11-11T09:30:00Z"))

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel(profileId: String = "kid-2") = AddLessonViewModel(
        profileId = profileId,
        repo = repo,
        ai = ai,
        imagePrep = ImagePrep { file -> prepError?.let { AppResult.Error(it) } ?: AppResult.Ok(imageOf(file)) },
        clock = clock,
    )

    /** Like ImagePreparer: the photo id is the file name without ".jpg". */
    private fun imageOf(file: File) = PreparedImage(file.nameWithoutExtension, byteArrayOf(1), width = 10, height = 10)

    private val AddLessonViewModel.step get() = uiState.value.step

    /** A view model with [count] page photos taken. */
    private fun withPages(count: Int = 2): AddLessonViewModel {
        val vm = newViewModel()
        repeat(count) { vm.onPage(File("cam$it.jpg")) }
        return vm
    }

    @Test
    fun startCreatesDraftAndShowsCapture() = runTest {
        val vm = newViewModel()

        val state = vm.uiState.value
        assertEquals("kid-2", state.profile?.id)
        assertEquals("l1", state.lessonId)
        assertEquals(AddLessonStep.Capture, state.step)
        assertEquals(LessonStatus.DRAFT, repo.stored("l1")?.status)
        assertEquals(clock.now(), repo.stored("l1")?.createdAt)
        assertFalse(state.busy)
    }

    @Test
    fun missingProfileShowsErrorAndMakesNoDraft() = runTest {
        val vm = newViewModel(profileId = "nobody")

        assertTrue(vm.uiState.value.error is AppError.Unexpected)
        assertNull(vm.uiState.value.lessonId)
        assertNull(repo.stored("l1"))

        vm.onPage(File("cam.jpg"))
        assertTrue(repo.savedPages.isEmpty())
    }

    @Test
    fun happyPathSavesTheServerItemsWithTheirIdsAndSends() = runTest {
        val vm = withPages(2)
        val first = item(id = "item-a")
        val second = item(
            question = "Cây bàng ở đâu?",
            quote = "Giữa sân trường",
            origin = ReviewOrigin.BOOK,
            id = "item-b",
        )
        ai.extracts.addLast(AppResult.Ok(extract(items = listOf(first, second))))

        vm.onPagesDone()

        assertEquals(listOf(FakeLessonAi.ExtractCall(pageCount = 2, grade = 2)), ai.extractCalls)
        // The lesson id goes to the server, which keeps the draft under this id.
        assertEquals(listOf("l1"), ai.extractLessonIds)
        // The pages go in order, with the photo ids of the saved files.
        val savedIds = vm.uiState.value.pages.map { it.nameWithoutExtension }
        assertEquals(savedIds, ai.extractPages.single().map { it.photoId })
        // Saved as the server sent them: same items, same ids, same order.
        assertEquals(listOf(first, second), repo.extractions.single().items)
        assertEquals(listOf("item-a", "item-b"), repo.extractions.single().items.map { it.id })
        assertEquals(LessonStatus.PENDING_REVIEW, repo.stored("l1")?.status)
        assertEquals(AddLessonStep.Sent("Bài 1: Cây bàng", itemCount = 2, extracted = true), vm.step)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun theTabletDoesNotGroundAgain() = runTest {
        // The server grounds. An item that the tablet's old check would drop is still saved.
        val vm = withPages(1)
        val serverKept = item(
            question = "Cây bàng bao nhiêu tuổi?",
            quote = "Cây bàng đã một trăm tuổi.",
            id = "item-c",
        )
        ai.extracts.addLast(AppResult.Ok(extract(items = listOf(serverKept))))

        vm.onPagesDone()

        assertEquals(listOf(serverKept), repo.extractions.single().items)
        assertEquals(AddLessonStep.Sent("Bài 1: Cây bàng", itemCount = 1, extracted = true), vm.step)
    }

    @Test
    fun stepsGoCaptureReadingSent() = runTest {
        val vm = withPages(1)
        // The gate keeps the step on Reading until the test opens it, so StateFlow cannot skip it.
        ai.extractGate = CompletableDeferred()
        ai.extracts.addLast(AppResult.Ok(extract()))

        vm.uiState.test {
            assertEquals(AddLessonStep.Capture, awaitItem().step)
            vm.onPagesDone()
            // busy and step change in separate updates, so skip the states where only busy changed.
            assertEquals(AddLessonStep.Reading, awaitStep { it != AddLessonStep.Capture })
            ai.extractGate?.complete(Unit)
            assertTrue(awaitStep { it != AddLessonStep.Reading } is AddLessonStep.Sent)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<AddLessonUiState>.awaitStep(until: (AddLessonStep) -> Boolean): AddLessonStep {
        while (true) {
            val step = awaitItem().step
            if (until(step)) return step
        }
    }

    @Test
    fun noPagesDoesNotRead() = runTest {
        val vm = newViewModel()

        vm.onPagesDone()

        assertEquals(AddLessonStep.Capture, vm.step)
        assertTrue(ai.extractCalls.isEmpty())
    }

    @Test
    fun atMostFourPages() = runTest {
        val vm = withPages(5)

        assertEquals(AddLessonLimits.MAX_PAGES, vm.uiState.value.pages.size)
        assertEquals(AddLessonLimits.MAX_PAGES, repo.savedPages.size)
    }

    @Test
    fun removePageDeletesThatPageOnly() = runTest {
        val vm = withPages(3)
        val pages = vm.uiState.value.pages

        vm.onRemovePage(1)
        vm.onRemovePage(7) // a wrong index changes nothing

        assertEquals(listOf(pages[0], pages[2]), vm.uiState.value.pages)
        assertEquals(listOf("l1" to 1), repo.removedPages)
    }

    @Test
    fun pageSaveErrorShowsErrorAndKeepsPages() = runTest {
        val vm = withPages(1)
        repo.pageError = AppError.Unexpected("disk full")

        vm.onPage(File("cam9.jpg"))

        assertEquals(AppError.Unexpected("disk full"), vm.uiState.value.error)
        assertEquals(1, vm.uiState.value.pages.size)
        vm.onDismissError()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun unreadableClearsPagesThenNewPhotoGoesBackToCapture() = runTest {
        val vm = withPages(2)
        ai.extracts.addLast(AppResult.Ok(unreadable()))

        vm.onPagesDone()

        assertEquals(AddLessonStep.Unreadable(attempts = 1), vm.step)
        assertTrue(vm.uiState.value.pages.isEmpty())
        assertEquals(listOf("l1"), repo.clearedPages)
        assertEquals(LessonStatus.DRAFT, repo.stored("l1")?.status)

        vm.onPage(File("again.jpg"))

        assertEquals(AddLessonStep.Capture, vm.step)
        assertEquals(1, vm.uiState.value.pages.size)
    }

    @Test
    fun blankSourceTextCountsAsUnreadable() = runTest {
        val vm = withPages(1)
        ai.extracts.addLast(AppResult.Ok(extract(sourceText = "  ")))

        vm.onPagesDone()

        assertEquals(AddLessonStep.Unreadable(attempts = 1), vm.step)
        assertTrue(repo.extractions.isEmpty())
    }

    @Test
    fun unreadableTwiceSendsPhotosWithoutAiContent() = runTest {
        val vm = withPages(1)
        ai.extracts.addLast(AppResult.Ok(unreadable()))
        ai.extracts.addLast(AppResult.Ok(unreadable()))
        vm.onPagesDone()
        vm.onPage(File("again.jpg"))

        vm.onPagesDone()

        assertEquals(AddLessonStep.Sent(title = "", itemCount = 0, extracted = false), vm.step)
        assertEquals(listOf("l1"), repo.unreadSubmits)
        // The last photos stay: the parent looks at them. Only the first try was cleared.
        assertEquals(listOf("l1"), repo.clearedPages)
        assertEquals(1, repo.stored("l1")?.pages?.size)
        assertEquals(LessonStatus.PENDING_REVIEW, repo.stored("l1")?.status)
    }

    @Test
    fun readErrorThenRetryWorks() = runTest {
        val vm = withPages(1)
        ai.extracts.addLast(AppResult.Error(AppError.Network))
        ai.extracts.addLast(AppResult.Ok(extract()))

        vm.onPagesDone()
        assertEquals(AddLessonStep.ReadFailed(AppError.Network), vm.step)
        assertEquals(LessonStatus.DRAFT, repo.stored("l1")?.status)

        vm.onRetry()

        assertTrue(vm.step is AddLessonStep.Sent)
        assertEquals(2, ai.extractCalls.size)
        assertEquals(listOf("l1", "l1"), ai.extractLessonIds)
    }

    @Test
    fun photoPrepErrorIsReadFailedWithoutAiCall() = runTest {
        val vm = withPages(1)
        prepError = AppError.Unexpected("cannot prepare photo")

        vm.onPagesDone()

        assertEquals(AddLessonStep.ReadFailed(AppError.Unexpected("cannot prepare photo")), vm.step)
        assertTrue(ai.extractCalls.isEmpty())
    }

    @Test
    fun readFailedThenSendWithoutReading() = runTest {
        val vm = withPages(2)
        ai.extracts.addLast(AppResult.Error(AppError.ServerBusy))
        vm.onPagesDone()

        vm.onSendWithoutReading()

        assertEquals(AddLessonStep.Sent(title = "", itemCount = 0, extracted = false), vm.step)
        assertEquals(2, repo.stored("l1")?.pages?.size)
        assertEquals(LessonStatus.PENDING_REVIEW, repo.stored("l1")?.status)
    }

    @Test
    fun retryAndSendAreIgnoredOutsideReadFailed() = runTest {
        val vm = withPages(1)

        vm.onRetry()
        vm.onSendWithoutReading()

        assertEquals(AddLessonStep.Capture, vm.step)
        assertTrue(ai.extractCalls.isEmpty())
        assertTrue(repo.unreadSubmits.isEmpty())
    }

    @Test
    fun doubleTapOnDoneReadsOnce() = runTest {
        val vm = withPages(1)
        ai.extractGate = CompletableDeferred()
        ai.extracts.addLast(AppResult.Ok(extract()))

        vm.onPagesDone()
        assertTrue(vm.uiState.value.busy)
        vm.onPagesDone()
        ai.extractGate?.complete(Unit)

        assertEquals(1, ai.extractCalls.size)
        assertEquals(1, repo.extractions.size)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun cancelDeletesTheDraft() = runTest {
        val vm = withPages(2)

        vm.onCancel()

        assertEquals(listOf("l1"), repo.deletedDrafts)
        assertNull(repo.stored("l1"))
        assertNull(vm.uiState.value.lessonId)
        // Nothing works after cancel.
        vm.onPage(File("late.jpg"))
        assertEquals(2, repo.savedPages.size)
    }

    @Test
    fun cancelWhileReadingStopsTheReadAndDeletesTheDraft() = runTest {
        val vm = withPages(1)
        ai.extractGate = CompletableDeferred()
        ai.extracts.addLast(AppResult.Ok(extract()))
        vm.onPagesDone()
        assertEquals(AddLessonStep.Reading, vm.step)

        vm.onCancel()
        ai.extractGate?.complete(Unit)

        assertEquals(listOf("l1"), repo.deletedDrafts)
        assertTrue(repo.extractions.isEmpty())
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun cancelAfterSentDoesNothing() = runTest {
        val vm = withPages(1)
        ai.extracts.addLast(AppResult.Ok(extract()))
        vm.onPagesDone()

        vm.onCancel()

        assertTrue(repo.deletedDrafts.isEmpty())
        assertEquals(LessonStatus.PENDING_REVIEW, repo.stored("l1")?.status)
        assertTrue(vm.step is AddLessonStep.Sent)
    }
}
