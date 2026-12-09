package com.dong.homeworkbuddy.feature.check

import app.cash.turbine.test
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.testHomeworkAi
import com.dong.homeworkbuddy.core.ai.testImage
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.remote.FakeBackend
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.character.FakeStreakSource
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.parent.PinCheck
import kotlinx.coroutines.CancellationException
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
class CheckFlowViewModelTest {
    private data class HelpCall(val profileId: String, val questionId: String?, val reason: HelpReason)

    private val image = testImage()
    private val fakeAi = FakeBackend()
    private val repo = FakeCheckRepository()
    private val helpCalls = mutableListOf<HelpCall>()
    private var prepError: AppError? = null
    private val clock = FixedAppClock(Instant.parse("2026-11-11T09:30:00Z"))

    /** What the parent PIN check answers, and the PINs it was asked about. */
    private var pinResult: PinCheck = PinCheck.Ok
    private val pinsChecked = mutableListOf<String>()

    /** Finished sessions from before this test's session. */
    private val earlierSessions = mutableListOf<Instant>()

    // Reads the fake repository, so the session is in the list only after completeSession saved it.
    private val streak = FakeStreakSource { earlierSessions + repo.sessions.mapNotNull { it.completedAt } }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel() = CheckFlowViewModel(
        profileId = "kid-2",
        repo = repo,
        ai = testHomeworkAi(fakeAi),
        imagePrep = ImagePrep { prepError?.let { AppResult.Error(it) } ?: AppResult.Ok(image) },
        help = HelpRequester { profileId, _, questionId, reason ->
            helpCalls += HelpCall(profileId, questionId, reason)
        },
        clock = clock,
        streak = streak,
        verifyParentPin = { pin ->
            pinsChecked += pin
            pinResult
        },
    )

    /** Takes one task photo and one answer photo, then reads them. Claude answers [readAnswer]. */
    private fun readPage(readAnswer: Any): CheckFlowViewModel {
        val vm = newViewModel()
        vm.onTaskPhoto(File("task.jpg"))
        vm.onTaskDone()
        vm.onAnswerPhoto(File("answer.jpg"))
        fakeAi.enqueue(readAnswer)
        vm.onAnswerDone()
        return vm
    }

    /** Reads one wrong reading question and grades it INCORRECT, then opens its fix. */
    private fun openReadingFix(): CheckFlowViewModel {
        val vm = readPage(readJson(textQuestion("Câu 1", "READING", "Vì sao Lan vui?", "Vì Lan đi chơi")))
        fakeAi.enqueue(gradeJson("INCORRECT", "Em đọc lại đoạn cuối nhé.", listOf("Gợi ý 1", "Gợi ý 2", "Gợi ý 3")))
        vm.onConfirmCorrect("q0")
        vm.onOpenFix("q0")
        return vm
    }

    private val CheckFlowViewModel.step get() = uiState.value.step

    private fun CheckFlowViewModel.question(id: String) = uiState.value.questions.first { it.id == id }

    private fun kinds() = fakeAi.requests.map { it.kind }

    // ---------- Happy path ----------

    @Test
    fun mathPageHappyPath() = runTest {
        val vm = readPage(
            readJson(
                mathQuestion("Bài 1a", "27", "+", "18", "45"),
                mathQuestion("Bài 1b", "45", "-", "17", "32"),
            ),
        )

        assertEquals("kid-2", vm.uiState.value.profile?.id)
        assertEquals(listOf(PhotoKind.TASK, PhotoKind.ANSWER), repo.savedPhotos.map { it.kind })
        assertEquals(1, vm.uiState.value.taskPhotos.size)
        assertEquals(CheckStep.Confirm("q0"), vm.step)
        assertEquals(listOf(QuestionStatus.READ, QuestionStatus.READ), vm.uiState.value.questions.map { it.status })
        assertEquals(2, fakeAi.requests.single().imageCount)

        vm.onConfirmCorrect("q0")
        assertEquals(CheckStep.Confirm("q1"), vm.step)
        vm.onConfirmCorrect("q1")

        // Math is graded by code: no grade request to Claude.
        assertEquals(listOf(AiCallKind.READ), kinds())
        assertEquals(CheckStep.Results, vm.step)
        assertFalse(vm.uiState.value.busy)
        val right = vm.question("q0")
        assertEquals(QuestionStatus.CORRECT, right.status)
        assertEquals(Outcome.FIRST_TRY, right.outcome)
        assertEquals("27 + 18 = 45", right.confirmedAnswer)
        assertEquals("Đúng rồi! Em tính giỏi lắm.", right.messageForKid)
        assertFalse(right.readFixedByKid)
        val wrong = vm.question("q1")
        assertEquals(QuestionStatus.INCORRECT, wrong.status)
        assertEquals(1, wrong.helpLevel)
        assertEquals(3, wrong.hints.size)
        assertEquals("Chưa đúng, em xem lại nhé.", wrong.messageForKid)

        vm.onOpenFix("q1")
        assertEquals(CheckStep.Fix("q1"), vm.step)
        vm.onMathFix("q1", "28")

        val fixed = vm.question("q1")
        assertEquals(QuestionStatus.CORRECT, fixed.status)
        assertEquals(Outcome.AFTER_HINT, fixed.outcome)
        assertEquals("45 - 17 = 28", fixed.confirmedAnswer)
        assertEquals(CheckStep.Results, vm.step)
        assertEquals(
            listOf(FakeCheckRepository.SavedAttempt("q1", "45 - 17 = 28", AttemptSource.KEYPAD, correct = true)),
            repo.attempts,
        )
        assertEquals(fixed, repo.question("q1"))

        vm.onFinish()
        assertEquals(
            CheckStep.Summary(SessionSummary(total = 2, firstTry = 1, afterHint = 1, afterGuidance = 0, needsHelp = 0)),
            vm.step,
        )
        assertEquals(clock.instant, repo.sessions.single().completedAt)
        assertTrue(helpCalls.isEmpty())
    }

    @Test
    fun answerDoneNeedsAnAnswerPhotoAndRemovedPhotosLeaveTheList() = runTest {
        val vm = newViewModel()
        vm.onTaskDone()
        assertEquals(CheckStep.CaptureAnswer, vm.step)

        vm.onAnswerDone()
        assertEquals(CheckStep.CaptureAnswer, vm.step)

        vm.onAnswerPhoto(File("a1.jpg"))
        vm.onAnswerPhoto(File("a2.jpg"))
        vm.onRemovePhoto(PhotoKind.ANSWER, 0)
        assertEquals(listOf(File("photos/s1/photo2.jpg")), vm.uiState.value.answerPhotos)
        assertTrue(fakeAi.requests.isEmpty())
    }

    @Test
    fun photoSaveErrorIsShownAndThePhotoIsNotAdded() = runTest {
        repo.photoError = AppError.Unexpected("disk full")
        val vm = newViewModel()

        vm.onTaskPhoto(File("task.jpg"))

        assertEquals(AppError.Unexpected("disk full"), vm.uiState.value.error)
        assertTrue(vm.uiState.value.taskPhotos.isEmpty())
        assertEquals(CheckStep.CaptureTask, vm.step)
    }

    // ---------- Confirm ----------

    @Test
    fun editMathOnConfirmSetsReadFixedByKid() = runTest {
        val vm = readPage(
            readJson(
                mathQuestion("Bài 1", "27", "+", "18", "35"),
                mathQuestion("Bài 2", "45", "<", "38", "", type = "COMPARE", blank = "OP"),
            ),
        )

        vm.onConfirmEditMath("q0", MathItem("27", "+", "18", "45", MathBlank.RESULT))

        val edited = vm.question("q0")
        assertTrue(edited.readFixedByKid)
        assertEquals("27 + 18 = 45", edited.confirmedAnswer)
        assertEquals(MathItem("27", "+", "18", "45", MathBlank.RESULT), edited.confirmedMath)
        assertEquals(QuestionStatus.CONFIRMED, edited.status)
        assertEquals(CheckStep.Confirm("q1"), vm.step)

        vm.onConfirmEditMath("q1", MathItem("45", ">", "38", "", MathBlank.OP))

        assertEquals("45 > 38", vm.question("q1").confirmedAnswer)
        assertEquals(CheckStep.Results, vm.step)
        val statuses = vm.uiState.value.questions.map { it.status }
        assertEquals(listOf(QuestionStatus.CORRECT, QuestionStatus.CORRECT), statuses)
    }

    @Test
    fun doubleTapOnConfirmConfirmsOnlyOneQuestion() = runTest {
        val vm = readPage(
            readJson(mathQuestion("Bài 1", "2", "+", "3", "5"), mathQuestion("Bài 2", "4", "+", "4", "8")),
        )

        vm.onConfirmCorrect("q0")
        vm.onConfirmCorrect("q0")

        assertEquals(CheckStep.Confirm("q1"), vm.step)
        assertEquals(QuestionStatus.READ, vm.question("q1").status)
    }

    @Test
    fun retakeOnConfirmReadsAgainAndAnErrorStaysOnRetake() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "35")))

        vm.onRetake("q0")
        assertEquals(CheckStep.RetakeOne("q0"), vm.step)
        fakeAi.enqueue(AppError.Network)
        vm.onRetakePhoto("q0", File("retake1.jpg"))

        assertEquals(CheckStep.RetakeOne("q0"), vm.step)
        assertEquals(AppError.Network, vm.uiState.value.error)

        fakeAi.enqueue(readJson(mathQuestion("Bài 1", "27", "+", "18", "45")))
        vm.onRetakePhoto("q0", File("retake2.jpg"))

        assertEquals(CheckStep.Confirm("q0"), vm.step)
        assertNull(vm.uiState.value.error)
        val reread = vm.question("q0")
        assertEquals("27 + 18 = 45", reread.readAnswer)
        assertEquals("45", reread.math.result)
        assertTrue(reread.readFixedByKid)
        assertEquals(QuestionStatus.READ, reread.status)
        assertEquals(PhotoKind.FIX, repo.savedPhotos.last().kind)
        val request = fakeAi.requests.last()
        assertEquals(AiCallKind.READ_SINGLE, request.kind)
        assertEquals(1, request.imageCount)
        assertTrue(request.text.contains("Bài 1"))
    }

    @Test
    fun callParentOnConfirmMarksNeedsHelpAndMovesOn() = runTest {
        val vm = readPage(
            readJson(mathQuestion("Bài 1", "2", "+", "3", "5"), mathQuestion("Bài 2", "4", "+", "4", "8")),
        )

        vm.onCallParent("q0")

        assertEquals(QuestionStatus.NEEDS_HELP, vm.question("q0").status)
        assertEquals(listOf(HelpCall("kid-2", "q0", HelpReason.KID_ASKED)), helpCalls)
        assertEquals(CheckStep.Confirm("q1"), vm.step)
        vm.events.test {
            assertEquals(CheckEvent.ShowHelpPopup("q0"), awaitItem())
            expectNoEvents()
        }

        vm.onConfirmCorrect("q1")

        assertEquals(CheckStep.Results, vm.step)
        assertEquals(QuestionStatus.NEEDS_HELP, vm.question("q0").status)
    }

    // ---------- Reading errors ----------

    @Test
    fun readErrorThenRetryReadsAgain() = runTest {
        val vm = readPage(AppError.Network)

        assertEquals(CheckStep.ReadFailed(AppError.Network), vm.step)
        assertFalse(vm.uiState.value.busy)

        fakeAi.enqueue(readJson(mathQuestion("Bài 1", "2", "+", "3", "5")))
        vm.onRetryRead()

        assertEquals(CheckStep.Confirm("q0"), vm.step)
        assertEquals(listOf(AiCallKind.READ, AiCallKind.READ), kinds())
        assertEquals(2, fakeAi.requests.last().imageCount)
    }

    @Test
    fun imagePrepErrorFailsTheReadWithoutCallingClaude() = runTest {
        prepError = AppError.Unexpected("bad jpeg")

        val vm = readPage(readJson(mathQuestion("Bài 1", "2", "+", "3", "5")))

        assertEquals(CheckStep.ReadFailed(AppError.Unexpected("bad jpeg")), vm.step)
        assertTrue(fakeAi.requests.isEmpty())
    }

    @Test
    fun unreadableTwiceAsksForHelp() = runTest {
        val vm = readPage(readJson(quality = "UNREADABLE"))

        assertEquals(CheckStep.Unreadable(1), vm.step)
        assertTrue(vm.uiState.value.answerPhotos.isEmpty())
        assertEquals(1, vm.uiState.value.taskPhotos.size)
        assertTrue(helpCalls.isEmpty())

        // The Unreadable screen is the answer camera again.
        vm.onAnswerPhoto(File("answer2.jpg"))
        assertEquals(1, vm.uiState.value.answerPhotos.size)
        fakeAi.enqueue(readJson()) // clear, but no question found
        vm.onAnswerDone()

        assertEquals(CheckStep.Unreadable(2), vm.step)
        assertEquals(listOf(HelpCall("kid-2", null, HelpReason.UNREADABLE)), helpCalls)
        vm.events.test {
            assertEquals(CheckEvent.ShowHelpPopup(null), awaitItem())
            expectNoEvents()
        }

        // "Gọi anh/chị" after that shows the popup again, but does not send a second request.
        vm.onCallParent(null)
        assertEquals(1, helpCalls.size)
        assertEquals(CheckStep.Unreadable(2), vm.step)
    }

    // ---------- Grading ----------

    @Test
    fun cannotGradeNeedsHelp() = runTest {
        val vm = readPage(readJson(textQuestion("Câu 1", "OTHER", "Nối hình với tên", "hình tròn - quả bóng")))
        fakeAi.enqueue(gradeJson("CANNOT_GRADE", reason = "Cần xem hình"))

        vm.onConfirmCorrect("q0")

        val question = vm.question("q0")
        assertEquals(QuestionStatus.NEEDS_HELP, question.status)
        assertNull(question.outcome)
        assertEquals(CheckStep.Results, vm.step)
        assertEquals(listOf(HelpCall("kid-2", "q0", HelpReason.CANNOT_GRADE)), helpCalls)
        vm.events.test {
            assertEquals(CheckEvent.ShowHelpPopup("q0"), awaitItem())
            expectNoEvents()
        }

        vm.onFinish()
        assertEquals(CheckStep.Summary(SessionSummary(1, 0, 0, 0, needsHelp = 1)), vm.step)
    }

    @Test
    fun aiErrorDuringGradingThenRetryDoesNotGradeAgain() = runTest {
        val vm = readPage(
            readJson(
                textQuestion("Câu 1", "READING", "Bạn nhỏ tên là gì?", "Bạn tên là Lan"),
                textQuestion("Câu 2", "READING", "Lan đi đâu?", "Lan đi học"),
                passage = "Lan đi học.",
            ),
        )
        fakeAi.enqueue(gradeJson("CORRECT", "Đúng rồi, em tìm đúng tên bạn."))
        fakeAi.enqueue(AppError.ServerBusy)
        vm.onConfirmCorrect("q0")
        vm.onConfirmCorrect("q1")

        assertEquals(CheckStep.Grading, vm.step)
        assertEquals(AppError.ServerBusy, vm.uiState.value.error)
        assertEquals(QuestionStatus.CORRECT, vm.question("q0").status)
        assertEquals(QuestionStatus.CONFIRMED, vm.question("q1").status)

        fakeAi.enqueue(gradeJson("CORRECT", "Giỏi lắm."))
        vm.onRetryGrade()

        assertEquals(CheckStep.Results, vm.step)
        assertNull(vm.uiState.value.error)
        assertEquals(QuestionStatus.CORRECT, vm.question("q1").status)
        // Read, q0, q1 (failed), q1 again. q0 was not graded a second time.
        assertEquals(listOf(AiCallKind.READ, AiCallKind.GRADE, AiCallKind.GRADE, AiCallKind.GRADE), kinds())
        assertTrue(fakeAi.requests.last().text.contains("Lan đi đâu?"))
    }

    @Test
    fun callParentOnGradingErrorSendsTheRestToTheParentAndShowsResults() = runTest {
        val vm = readPage(
            readJson(
                textQuestion("Câu 1", "READING", "Bạn nhỏ tên là gì?", "Bạn tên là Lan"),
                textQuestion("Câu 2", "READING", "Lan đi đâu?", "Lan đi học"),
                passage = "Lan đi học.",
            ),
        )
        fakeAi.enqueue(gradeJson("CORRECT", "Đúng rồi."))
        fakeAi.enqueue(AppError.Network)
        vm.onConfirmCorrect("q0")
        vm.onConfirmCorrect("q1")
        assertEquals(AppError.Network, vm.uiState.value.error)

        vm.onCallParent(null)

        assertEquals(CheckStep.Results, vm.step)
        assertNull(vm.uiState.value.error)
        assertEquals(QuestionStatus.CORRECT, vm.question("q0").status)
        assertEquals(QuestionStatus.NEEDS_HELP, vm.question("q1").status)
        assertEquals(listOf(HelpCall("kid-2", null, HelpReason.CANNOT_GRADE)), helpCalls)
    }

    @Test
    fun cancelRetakeGoesBackToConfirmAndRetakePhotoIsKeptPerQuestion() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "35")))

        vm.onRetake("q0")
        vm.onCancelRetake("q0")
        assertEquals(CheckStep.Confirm("q0"), vm.step)
        assertTrue(vm.uiState.value.fixPhotos.isEmpty())

        vm.onRetake("q0")
        fakeAi.enqueue(readJson(mathQuestion("Bài 1", "27", "+", "18", "45")))
        vm.onRetakePhoto("q0", File("retake.jpg"))

        assertEquals(CheckStep.Confirm("q0"), vm.step)
        assertEquals(repo.savedPhotos.last().saved, vm.uiState.value.fixPhotos["q0"])
    }

    @Test
    fun dismissErrorClearsIt() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "35")))
        vm.onRetake("q0")
        fakeAi.enqueue(AppError.Network)
        vm.onRetakePhoto("q0", File("retake.jpg"))
        assertEquals(AppError.Network, vm.uiState.value.error)

        vm.onDismissError()

        assertNull(vm.uiState.value.error)
    }

    @Test
    fun readingQuestionIsGradedByAiWithHints() = runTest {
        val vm = readPage(
            readJson(
                textQuestion("Câu 1", "READING", "Vì sao Lan vui?", "Vì Lan được đi chơi"),
                passage = "Hôm nay Lan được điểm 10 nên Lan rất vui.",
            ),
        )
        val hints = listOf("Em đọc lại câu cuối nhé.", "Lan được gì hôm nay?", "Ví dụ: ...")
        fakeAi.enqueue(gradeJson("INCORRECT", "Em xem lại lý do nhé.", hints))

        vm.onConfirmCorrect("q0")

        val question = vm.question("q0")
        assertEquals(QuestionStatus.INCORRECT, question.status)
        assertEquals(hints, question.hints)
        assertEquals(1, question.helpLevel)
        assertEquals("Em xem lại lý do nhé.", question.messageForKid)
        val request = fakeAi.requests.last()
        assertEquals(AiCallKind.GRADE, request.kind)
        assertEquals(0, request.imageCount)
        assertTrue(request.text.contains("Vì Lan được đi chơi"))
        assertTrue(request.text.contains("Hôm nay Lan được điểm 10"))

        repeat(3) { vm.onMoreHint("q0") }

        assertEquals(3, vm.question("q0").helpLevel)
        assertEquals(3, repo.question("q0").helpLevel)
    }

    @Test
    fun mathTheCodeCannotCheckIsGradedByAi() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 3", "7", ":", "2", "3 dư 1")))
        fakeAi.enqueue(gradeJson("CORRECT", "Đúng rồi, 7 chia 2 được 3 dư 1."))

        vm.onConfirmCorrect("q0")

        assertEquals(QuestionStatus.CORRECT, vm.question("q0").status)
        assertEquals(listOf(AiCallKind.READ, AiCallKind.GRADE), kinds())
    }

    // ---------- Fix ----------

    @Test
    fun fixReadingByRetakeThenCorrect() = runTest {
        val vm = openReadingFix()

        vm.onRetake("q0")
        assertEquals(CheckStep.RetakeOne("q0"), vm.step)
        fakeAi.enqueue(readJson(textQuestion("Câu 1", "READING", "Vì sao Lan vui?", "Vì Lan được điểm 10")))
        vm.onRetakePhoto("q0", File("fix.jpg"))

        assertEquals(CheckStep.Confirm("q0"), vm.step)
        val reread = vm.question("q0")
        assertEquals("Vì Lan được điểm 10", reread.readAnswer)
        assertEquals(QuestionStatus.READ, reread.status)
        // The child changed the answer. The app did not read it wrong.
        assertFalse(reread.readFixedByKid)

        fakeAi.enqueue(gradeJson("CORRECT", "Đúng rồi!"))
        vm.onConfirmCorrect("q0")

        val question = vm.question("q0")
        assertEquals(QuestionStatus.CORRECT, question.status)
        assertEquals(Outcome.AFTER_HINT, question.outcome)
        assertEquals(CheckStep.Results, vm.step)
        assertEquals(listOf(AiCallKind.READ, AiCallKind.GRADE, AiCallKind.READ_SINGLE, AiCallKind.GRADE), kinds())
        assertEquals(
            listOf(FakeCheckRepository.SavedAttempt("q0", "Vì Lan được điểm 10", AttemptSource.PHOTO, correct = true)),
            repo.attempts,
        )
    }

    @Test
    fun fixByRetakeStillWrongGoesBackToFixWithMoreHelp() = runTest {
        val vm = openReadingFix()
        vm.onRetake("q0")
        fakeAi.enqueue(readJson(textQuestion("Câu 1", "READING", "Vì sao Lan vui?", "Vì trời mưa")))
        vm.onRetakePhoto("q0", File("fix.jpg"))
        fakeAi.enqueue(gradeJson("INCORRECT", "Chưa đúng, em đọc lại nhé.", listOf("A", "B", "C")))

        vm.onConfirmCorrect("q0")

        val question = vm.question("q0")
        assertEquals(QuestionStatus.INCORRECT, question.status)
        assertEquals(1, question.wrongAttempts)
        assertEquals(2, question.helpLevel)
        assertEquals(listOf("A", "B", "C"), question.hints)
        assertEquals(CheckStep.Fix("q0"), vm.step)
    }

    @Test
    fun leavingAFixRetakeUndoesTheNewRead() = runTest {
        val vm = openReadingFix()
        val before = vm.question("q0")
        vm.onRetake("q0")
        fakeAi.enqueue(readJson(textQuestion("Câu 1", "READING", "Vì sao Lan vui?", "Vì trời mưa")))
        vm.onRetakePhoto("q0", File("fix.jpg"))

        vm.onBackToResults()

        assertEquals(CheckStep.Results, vm.step)
        assertEquals(before, vm.question("q0"))
        assertEquals(before, repo.question("q0"))
    }

    @Test
    fun threeWrongMathFixesThenCallParentIsTooManyTries() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "35")))
        vm.onConfirmCorrect("q0")
        vm.onOpenFix("q0")

        vm.onMathFix("q0", "") // nothing typed: no attempt
        assertTrue(repo.attempts.isEmpty())

        vm.onMathFix("q0", "35")
        var question = vm.question("q0")
        assertEquals(1, question.wrongAttempts)
        assertEquals(2, question.helpLevel)
        assertNull(vm.uiState.value.error)
        assertEquals(CheckStep.Fix("q0"), vm.step)

        vm.onMathFix("q0", "55")
        vm.onMathFix("q0", "44")
        question = vm.question("q0")
        assertEquals(QuestionStatus.INCORRECT, question.status)
        assertEquals(3, question.wrongAttempts)
        assertEquals(3, question.helpLevel)
        assertEquals(List(3) { false }, repo.attempts.map { it.correct })
        assertTrue(repo.attempts.all { it.source == AttemptSource.KEYPAD })

        vm.onCallParent("q0")

        question = vm.question("q0")
        assertEquals(QuestionStatus.NEEDS_HELP, question.status)
        assertNull(question.outcome)
        assertEquals(listOf(HelpCall("kid-2", "q0", HelpReason.TOO_MANY_TRIES)), helpCalls)
        assertEquals(CheckStep.Results, vm.step)
        vm.events.test {
            assertEquals(CheckEvent.ShowHelpPopup("q0"), awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun mathFixAfterMoreHelpIsAfterGuidance() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "6", "×", "7", "48")))
        vm.onConfirmCorrect("q0")
        vm.onOpenFix("q0")
        vm.onMoreHint("q0")

        vm.onMathFix("q0", "42")

        assertEquals(Outcome.AFTER_GUIDANCE, vm.question("q0").outcome)
        assertEquals(CheckStep.Summary(SessionSummary(1, 0, 0, afterGuidance = 1, needsHelp = 0)), vm.finish())
    }

    // ---------- Typed fix the code cannot check (Todoist: "21+19 = 40, ấn Kiểm tra thì lỗi") ----------

    /** "21 cm + 19 cm = 30": the code cannot check units, so AI grades it. AI says INCORRECT, then Fix opens. */
    private fun openFixTheCodeCannotCheck(): CheckFlowViewModel {
        val vm = readPage(readJson(mathQuestion("Bài 2", "21 cm", "+", "19 cm", "30")))
        fakeAi.enqueue(gradeJson("INCORRECT", "Em cộng lại nhé.", listOf("G1", "G2", "G3")))
        vm.onConfirmCorrect("q0")
        vm.onOpenFix("q0")
        assertEquals(CheckStep.Fix("q0"), vm.step)
        return vm
    }

    @Test
    fun mathFixTheCodeCannotCheckIsGradedByAi() = runTest {
        val vm = openFixTheCodeCannotCheck()
        fakeAi.enqueue(gradeJson("CORRECT", "Đúng rồi, 40 cm."))

        vm.onMathFix("q0", "40")

        // Before the fix, nothing happened here: no attempt, no answer, the child was stuck on Fix.
        val question = vm.question("q0")
        assertEquals(QuestionStatus.CORRECT, question.status)
        assertEquals(Outcome.AFTER_HINT, question.outcome)
        assertEquals("21 cm + 19 cm = 40", question.confirmedAnswer)
        assertEquals("Đúng rồi, 40 cm.", question.messageForKid)
        assertEquals(CheckStep.Results, vm.step)
        assertEquals(listOf(AiCallKind.READ, AiCallKind.GRADE, AiCallKind.GRADE), kinds())
        assertEquals(
            listOf(FakeCheckRepository.SavedAttempt("q0", "21 cm + 19 cm = 40", AttemptSource.KEYPAD, correct = true)),
            repo.attempts,
        )
        assertEquals(question, repo.question("q0"))
    }

    @Test
    fun mathFixTheCodeCannotCheckStillWrongStaysOnFix() = runTest {
        val vm = openFixTheCodeCannotCheck()
        fakeAi.enqueue(gradeJson("INCORRECT", "Chưa đúng, em cộng hàng chục nhé.", listOf("A", "B", "C")))

        vm.onMathFix("q0", "41")

        val question = vm.question("q0")
        assertEquals(QuestionStatus.INCORRECT, question.status)
        assertEquals(1, question.wrongAttempts)
        assertEquals(2, question.helpLevel)
        assertEquals(listOf("A", "B", "C"), question.hints)
        assertEquals("Chưa đúng, em cộng hàng chục nhé.", question.messageForKid)
        assertEquals(CheckStep.Fix("q0"), vm.step)
        assertEquals(listOf(false), repo.attempts.map { it.correct })
    }

    @Test
    fun mathFixAiErrorShowsAnErrorAndStaysOnFix() = runTest {
        val vm = openFixTheCodeCannotCheck()
        val before = vm.question("q0")
        fakeAi.enqueue(AppError.Network)

        vm.onMathFix("q0", "40")

        assertEquals(AppError.Network, vm.uiState.value.error)
        assertEquals(CheckStep.Fix("q0"), vm.step)
        assertEquals(before, vm.question("q0"))
        assertTrue(repo.attempts.isEmpty())
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun mathFixAiCannotGradeGoesToTheParent() = runTest {
        val vm = openFixTheCodeCannotCheck()
        fakeAi.enqueue(gradeJson("CANNOT_GRADE", reason = "Cần xem hình"))

        vm.onMathFix("q0", "40")

        assertEquals(QuestionStatus.NEEDS_HELP, vm.question("q0").status)
        assertEquals(listOf(HelpCall("kid-2", "q0", HelpReason.CANNOT_GRADE)), helpCalls)
        assertEquals(listOf<Boolean?>(null), repo.attempts.map { it.correct })
        assertEquals(CheckStep.Results, vm.step)
    }

    // ---------- "App đọc sai bài em" (Todoist: no undo after the check of each question) ----------

    /** The child wrote 45, the app read 35, and the child tapped "Đúng rồi" by mistake. Now on Fix. */
    private fun openMisreadFix(): CheckFlowViewModel {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "35")))
        vm.onConfirmCorrect("q0")
        vm.onOpenFix("q0")
        assertEquals(QuestionStatus.INCORRECT, vm.question("q0").status)
        return vm
    }

    @Test
    fun reopenWithTheRightPinGoesBackToConfirmAndGradesAsAFirstTry() = runTest {
        val vm = openMisreadFix()

        vm.onReopenRead("q0", "2468")

        assertEquals(listOf("2468"), pinsChecked)
        assertEquals(CheckStep.Confirm("q0"), vm.step)
        val reopened = vm.question("q0")
        assertEquals(QuestionStatus.READ, reopened.status)
        assertEquals(0, reopened.helpLevel)
        assertEquals(0, reopened.wrongAttempts)
        assertTrue(reopened.hints.isEmpty())
        assertEquals(reopened, repo.question("q0"))
        assertNull(vm.uiState.value.pinMessage)

        vm.onConfirmEditMath("q0", MathItem("27", "+", "18", "45", MathBlank.RESULT))

        val graded = vm.question("q0")
        assertEquals(QuestionStatus.CORRECT, graded.status)
        assertEquals(Outcome.FIRST_TRY, graded.outcome)
        assertTrue(graded.readFixedByKid)
        assertEquals(CheckStep.Results, vm.step)
        // A first grading: no fix attempt is saved.
        assertTrue(repo.attempts.isEmpty())
        assertEquals(
            CheckStep.Summary(SessionSummary(total = 1, firstTry = 1, afterHint = 0, afterGuidance = 0, needsHelp = 0)),
            vm.finish(),
        )
    }

    @Test
    fun reopenThenStillWrongIsAFirstGradingThenANormalFix() = runTest {
        val vm = openMisreadFix()
        vm.onMathFix("q0", "44") // one wrong try before the parent comes
        assertEquals(1, vm.question("q0").wrongAttempts)
        repo.attempts.clear()

        vm.onReopenRead("q0", "2468")
        vm.onConfirmCorrect("q0") // the same read again: still 35

        var question = vm.question("q0")
        assertEquals(QuestionStatus.INCORRECT, question.status)
        assertEquals(1, question.helpLevel)
        assertEquals(0, question.wrongAttempts)
        assertEquals("27 + 18 = 35", question.confirmedAnswer)
        assertTrue(repo.attempts.isEmpty())
        assertEquals(CheckStep.Fix("q0"), vm.step)

        // After that grading, the question is a normal fix again.
        vm.onMathFix("q0", "45")
        question = vm.question("q0")
        assertEquals(QuestionStatus.CORRECT, question.status)
        assertEquals(Outcome.AFTER_HINT, question.outcome)
        assertEquals(listOf(true), repo.attempts.map { it.correct })
    }

    @Test
    fun reopenRetakeThenBackPutsTheOldResultBack() = runTest {
        val vm = openMisreadFix()
        val before = vm.question("q0")
        vm.onReopenRead("q0", "2468")
        vm.onRetake("q0")
        assertEquals(CheckStep.RetakeOne("q0"), vm.step)

        vm.onCancelRetake("q0")

        assertEquals(CheckStep.Results, vm.step)
        assertEquals(before, vm.question("q0"))
        assertEquals(before, repo.question("q0"))
    }

    @Test
    fun reopenWithAWrongPinStaysOnFix() = runTest {
        val vm = openMisreadFix()
        val before = vm.question("q0")
        pinResult = PinCheck.Wrong

        vm.onReopenRead("q0", "1111")

        assertEquals("Sai mã PIN.", vm.uiState.value.pinMessage)
        assertEquals(CheckStep.Fix("q0"), vm.step)
        assertEquals(before, vm.question("q0"))
        assertEquals(before, repo.question("q0"))

        vm.onDismissPinMessage()
        assertNull(vm.uiState.value.pinMessage)
    }

    @Test
    fun reopenWithoutAPinOrWhenLockedIsBlocked() = runTest {
        val vm = openMisreadFix()

        pinResult = PinCheck.NoPin
        vm.onReopenRead("q0", "2468")
        assertEquals("Anh/chị cần đặt mã PIN trong chế độ anh/chị trước.", vm.uiState.value.pinMessage)
        assertEquals(CheckStep.Fix("q0"), vm.step)

        pinResult = PinCheck.Locked(clock.instant.plusSeconds(60))
        vm.onReopenRead("q0", "2468")
        assertEquals("Sai quá nhiều lần. Anh/chị thử lại sau ít phút.", vm.uiState.value.pinMessage)
        assertEquals(QuestionStatus.INCORRECT, vm.question("q0").status)
    }

    @Test
    fun reopenOnlyWorksOnTheFixOfAnIncorrectQuestion() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "45")))
        vm.onConfirmCorrect("q0") // CORRECT, on Results

        vm.onReopenRead("q0", "2468")

        assertTrue(pinsChecked.isEmpty())
        assertEquals(CheckStep.Results, vm.step)
        assertEquals(QuestionStatus.CORRECT, vm.question("q0").status)
    }

    // ---------- Streak celebration (M4) ----------

    // The clock is Wed Nov 11, 16:30 in Vietnam. Earlier sessions: Thu Nov 5 to Tue Nov 10 (Fri 6 to Mon 9
    // has an empty weekend). With today this is 5 weekdays: a milestone.
    private val fiveDayStreakBefore = listOf(
        "2026-11-05T09:00:00Z",
        "2026-11-06T09:00:00Z",
        "2026-11-09T09:00:00Z",
        "2026-11-10T09:00:00Z",
    ).map(Instant::parse)

    @Test
    fun firstFinishTodayShowsTheCelebrationWithTheSummary() = runTest {
        earlierSessions += fiveDayStreakBefore
        val vm = finishedOneMathQuestion()

        assertTrue(vm.step is CheckStep.Summary)
        assertEquals(StreakCelebration(days = 5, milestone = true), vm.uiState.value.celebration)
        assertEquals(listOf("kid-2"), streak.calls)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun laterFinishTheSameDayHasNoCelebration() = runTest {
        // A check session finished this morning (08:00 in Vietnam).
        earlierSessions += fiveDayStreakBefore + Instant.parse("2026-11-11T01:00:00Z")

        val vm = finishedOneMathQuestion()

        assertEquals(CheckStep.Summary(SessionSummary(1, firstTry = 1, 0, 0, 0)), vm.step)
        assertNull(vm.uiState.value.celebration)
    }

    @Test
    fun streakErrorStillShowsTheSummaryWithoutCelebration() = runTest {
        streak.error = IllegalStateException("database is locked")

        val vm = finishedOneMathQuestion()

        assertEquals(CheckStep.Summary(SessionSummary(1, firstTry = 1, 0, 0, 0)), vm.step)
        assertNull(vm.uiState.value.celebration)
        assertNull(vm.uiState.value.error)
        assertEquals(clock.instant, repo.sessions.single().completedAt)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun streakCancellationIsNotSwallowed() = runTest {
        streak.error = CancellationException("left the screen")

        val vm = finishedOneMathQuestion()

        // The action stops: no Summary, and no error is shown for a cancel.
        assertEquals(CheckStep.Results, vm.step)
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun noCelebrationBeforeFinish() = runTest {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "45")))
        vm.onConfirmCorrect("q0")

        assertEquals(CheckStep.Results, vm.step)
        assertNull(vm.uiState.value.celebration)
        assertTrue(streak.calls.isEmpty())
    }

    /** One right math question, then "Xong". */
    private fun finishedOneMathQuestion(): CheckFlowViewModel {
        val vm = readPage(readJson(mathQuestion("Bài 1", "27", "+", "18", "45")))
        vm.onConfirmCorrect("q0")
        vm.onFinish()
        return vm
    }

    // ---------- Saving ----------

    @Test
    fun everyQuestionChangeIsSavedBeforeTheScreenSeesIt() = runTest {
        val vm = readPage(
            readJson(mathQuestion("Bài 1", "27", "+", "18", "45"), mathQuestion("Bài 2", "45", "-", "17", "32")),
        )
        val shownTooEarly = mutableListOf<CheckQuestion>()
        repo.onUpdate = { saved ->
            if (vm.question(saved.id) == saved) shownTooEarly += saved
        }

        vm.onConfirmCorrect("q0")
        vm.onConfirmCorrect("q1")
        vm.onOpenFix("q1")
        vm.onMoreHint("q1")
        vm.onMathFix("q1", "28")

        assertTrue(repo.updates.size >= 5)
        assertTrue(shownTooEarly.isEmpty())
        assertEquals(vm.uiState.value.questions, repo.questions("s1"))
    }

    // ---------- JSON helpers ----------

    private fun CheckFlowViewModel.finish(): CheckStep {
        onFinish()
        return step
    }

    private fun mathQuestion(
        label: String,
        left: String,
        op: String,
        right: String,
        result: String,
        type: String = "ARITHMETIC",
        blank: String = "RESULT",
    ): String {
        val line = if (type == "COMPARE") "$left $op $right" else "$left $op $right = $result"
        return """{"label":"$label","type":"$type","taskText":"Tính","answerLines":["$line"],""" +
            """"math":{"left":"$left","op":"$op","right":"$right","result":"$result","blank":"$blank"},"unsure":[]}"""
    }

    private fun textQuestion(label: String, type: String, task: String, answer: String): String =
        """{"label":"$label","type":"$type","taskText":"$task","answerLines":["$answer"],""" +
            """"math":{"left":"","op":"","right":"","result":"","blank":"NONE"},"unsure":[]}"""

    private fun readJson(vararg questions: String, quality: String = "CLEAR", passage: String = ""): String =
        """{"imageQuality":"$quality","passageText":"$passage","questions":[${questions.joinToString(",")}]}"""

    private fun gradeJson(
        verdict: String,
        message: String = "",
        hints: List<String> = emptyList(),
        reason: String = "",
    ): String {
        val hintArray = hints.joinToString(",") { "\"$it\"" }
        return """{"verdict":"$verdict","messageForKid":"$message","hints":[$hintArray],""" +
            """"cannotGradeReason":"$reason"}"""
    }
}
