package com.dong.homeworkbuddy.feature.review

import app.cash.turbine.test
import com.dong.homeworkbuddy.core.ai.GradeAnswerSource
import com.dong.homeworkbuddy.core.ai.ReviewGradeInput
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.character.FakeStreakSource
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.HelpRequester
import com.dong.homeworkbuddy.feature.review.FakeReviewRepository.Schedule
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
import java.time.Instant
import java.time.LocalDate

// The fakes answer at once, and Main is an unconfined test dispatcher. So every action has finished
// when the call returns, and the tests can read uiState.value directly.
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {
    private data class HelpCall(
        val profileId: String,
        val sessionId: String?,
        val questionId: String?,
        val reason: HelpReason,
    )

    // 09:30 UTC is 16:30 in Vietnam, so "today" is 2026-11-11.
    private val clock = FixedAppClock(Instant.parse("2026-11-11T09:30:00Z"))
    private val today = LocalDate.parse("2026-11-11")
    private val repo = FakeReviewRepository()
    private val ai = FakeLessonAi()
    private val helpCalls = mutableListOf<HelpCall>()

    /** Finished sessions from before this test's session. */
    private val earlierSessions = mutableListOf<Instant>()

    // Reads the fake repository, so the session is in the list only after completeSession saved it.
    private val streak = FakeStreakSource { earlierSessions + repo.completed.map { it.second } }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel(vararg entries: ReviewEntry): ReviewViewModel {
        repo.entryList = entries.toList()
        return ReviewViewModel(
            profileId = "kid-2",
            repo = repo,
            ai = ai,
            help = HelpRequester { profileId, sessionId, questionId, reason ->
                helpCalls += HelpCall(profileId, sessionId, questionId, reason)
            },
            clock = clock,
            streak = streak,
        )
    }

    private val ReviewViewModel.step get() = uiState.value.step

    // ---------- Start ----------

    @Test
    fun nothingDueShowsNothingDueWithoutSession() = runTest {
        val vm = newViewModel(entry("a", due = today.plusDays(1)), entry("b", due = today.plusDays(3)))

        assertEquals(ReviewStep.NothingDue, vm.step)
        assertTrue(repo.sessions.isEmpty())
        assertEquals("kid-2", vm.uiState.value.profile?.id)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun allSkippedShowsTheSameEmptyStateAndConsumesTheSkip() = runTest {
        val due = entry("a")
        val vm = newViewModel(due.copy(item = due.item.copy(skipNext = true)))

        assertEquals(ReviewStep.NothingDue, vm.step)
        assertTrue(repo.sessions.isEmpty())
        assertFalse(repo.entryList.single().item.skipNext)
    }

    @Test
    fun loadErrorShowsNothingDue() = runTest {
        repo.entriesError = IllegalStateException("database is locked")

        val vm = newViewModel(entry("a"))

        assertEquals(ReviewStep.NothingDue, vm.step)
        assertTrue(repo.sessions.isEmpty())
    }

    @Test
    fun picksAtMostFiveCardsWrongFirstThenNewThenDue() = runTest {
        val vm = newViewModel(
            entry("new1", order = 1),
            entry("due-ok", box = 2, due = today.minusDays(1), last = true, order = 2),
            entry("future", box = 3, due = today.plusDays(2), last = true, order = 3),
            entry("wrong", box = 1, due = today, last = false, order = 4),
            entry("new2", order = 5),
            entry("new3", order = 6),
            entry("new4", order = 7),
        )

        val state = vm.uiState.value
        assertEquals(listOf("wrong", "new1", "new2", "new3", "new4"), state.entries.map { it.item.id })
        assertEquals("rs1", state.sessionId)
        assertEquals(listOf("rs1" to clock.now()), repo.sessions)
        assertEquals(ReviewStep.Ask("wrong", hint = null, message = null), vm.step)
        assertEquals(0, state.index)
    }

    // ---------- Similar questions (server/CONTRACT.md §16) ----------

    @Test
    fun sessionIncludesBothOriginalsAndBothSimilarQuestions() = runTest {
        val vm = newViewModel(
            entry("root-1", order = 1),
            entry("sim-1", order = 2, origin = ReviewOrigin.SIMILAR, similarOf = "root-1"),
            entry("root-2", order = 3),
            entry("sim-2", order = 4, origin = ReviewOrigin.SIMILAR, similarOf = "root-2"),
        )

        assertEquals(4, repo.availability("kid-2", today).count)
        assertEquals(listOf("root-1", "sim-1", "root-2", "sim-2"), vm.uiState.value.entries.map { it.item.id })
    }

    @Test
    fun sessionUsesTheVietnamDateForDueCards() = runTest {
        // 17:30 UTC on Nov 11 is already Nov 12 in Vietnam.
        clock.instant = Instant.parse("2026-11-11T17:30:00Z")
        val nov12 = LocalDate.of(2026, 11, 12)
        val vm = newViewModel(
            entry("root", box = 2, due = nov12.plusDays(1), last = true, order = 1),
            entry(
                "sim",
                box = 2,
                due = nov12,
                last = true,
                order = 2,
                origin = ReviewOrigin.SIMILAR,
                similarOf = "root",
            ),
        )

        assertEquals(listOf("sim"), vm.uiState.value.entries.map { it.item.id })
    }

    @Test
    fun similarCardIsGradedWithSimilarTrue_otherCardsWithFalse() = runTest {
        val vm = newViewModel(
            entry("a", order = 1),
            entry("s", order = 2, origin = ReviewOrigin.SIMILAR, similarOf = "x"),
        )
        ai.enqueueGrade(Verdict.CORRECT)
        ai.enqueueGrade(Verdict.CORRECT)

        vm.onTyped("màu đỏ")
        vm.onNext()
        vm.onTyped("15 cái kẹo")

        assertEquals(listOf(false, true), ai.gradeCalls.map { it.similar })
        assertEquals(listOf("Câu a?", "Câu s?"), ai.gradeCalls.map { it.question })
    }

    @Test
    fun generatedCardWithoutQuoteIsGradedAsSimilar_withQuoteOrParentIsNot() = runTest {
        val vm = newViewModel(
            entry("quoted", order = 1),
            entry("prompt", order = 2, quote = "  "),
            entry("parent", order = 3, origin = ReviewOrigin.PARENT, quote = ""),
        )
        repeat(3) { ai.enqueueGrade(Verdict.CORRECT) }

        vm.onTyped("màu đỏ")
        vm.onNext()
        vm.onTyped("màu đỏ")
        vm.onNext()
        vm.onTyped("màu đỏ")

        assertEquals(listOf(false, true, false), ai.gradeCalls.map { it.similar })
    }

    // ---------- "Nhờ anh/chị giải thích" ----------

    @Test
    fun askExplainSavesOneRequestAndShowsSent_scheduleAndAttemptsDoNotChange() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2))
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.INCORRECT)
        vm.onTyped("x")
        vm.onTyped("y")
        val feedback = vm.step as ReviewStep.Feedback
        assertFalse(feedback.explainRequested)
        val schedules = repo.schedules.toList()
        val attempts = repo.attempts.toList()

        vm.onAskExplain()

        assertEquals(feedback.copy(explainRequested = true), vm.step)
        assertEquals(
            listOf(FakeReviewRepository.ExplainRow("kid-2", "rs1", "a", clock.now())),
            repo.explainRows,
        )
        assertEquals(schedules, repo.schedules)
        assertEquals(attempts, repo.attempts)
        assertTrue(ai.gradeCalls.size == 2 && helpCalls.isEmpty())
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun askExplainWorksForEveryOutcome() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2), entry("c", order = 3))
        ai.enqueueGrade(Verdict.CORRECT)
        ai.enqueueGrade(Verdict.CANNOT_GRADE, reason = "không chắc")

        vm.onTyped("1")
        vm.onAskExplain()
        vm.onNext()
        vm.onTyped("2")
        vm.onAskExplain()
        vm.onNext()
        vm.onDontKnow()
        vm.onDontKnow()
        vm.onAskExplain()

        assertEquals(listOf("a", "b", "c"), repo.explainRows.map { it.itemId })
        assertEquals(CardOutcome.SHOWN_ANSWER, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue((vm.step as ReviewStep.Feedback).explainRequested)
    }

    @Test
    fun askExplainDoubleTapMakesOneRow() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")

        vm.onAskExplain()
        vm.onAskExplain()

        assertEquals(1, repo.explainRows.size)
        assertEquals(1, repo.explainCalls)
        assertTrue((vm.step as ReviewStep.Feedback).explainRequested)
    }

    @Test
    fun askExplainWithAnOpenRequestMakesNoRowButShowsSent() = runTest {
        repo.openExplainItems += "a"
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")

        vm.onAskExplain()

        assertTrue(repo.explainRows.isEmpty())
        assertTrue((vm.step as ReviewStep.Feedback).explainRequested)
    }

    @Test
    fun askExplainErrorKeepsTheButton_theChildCanTapAgainAndGoOn() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")
        repo.explainError = AppError.Unexpected("SQLiteException")

        vm.onAskExplain()

        assertEquals(ReviewStep.Feedback("a", CardOutcome.FIRST_TRY, "Đúng rồi! Em nhớ bài giỏi lắm."), vm.step)
        assertFalse(vm.uiState.value.busy)
        assertTrue(repo.explainRows.isEmpty())

        repo.explainError = null
        vm.onAskExplain()
        assertTrue((vm.step as ReviewStep.Feedback).explainRequested)
        assertEquals(1, repo.explainRows.size)

        vm.onNext()
        assertEquals(ReviewStep.Ask("b", null, null), vm.step)
    }

    @Test
    fun askExplainThatThrowsDoesNotCrash_nextStillWorks() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")
        repo.explainThrows = IllegalStateException("database is locked")

        vm.onAskExplain()

        assertFalse((vm.step as ReviewStep.Feedback).explainRequested)
        assertFalse(vm.uiState.value.busy)
        vm.onNext()
        assertEquals(ReviewStep.Ask("b", null, null), vm.step)
    }

    @Test
    fun askExplainOutsideFeedbackIsIgnored() = runTest {
        val vm = newViewModel(entry("a"))

        vm.onAskExplain()
        ai.grades.addLast(AppResult.Error(AppError.Network))
        vm.onTyped("màu đỏ")
        vm.onAskExplain()

        assertEquals(0, repo.explainCalls)
        assertEquals(ReviewStep.GradeFailed("a", AppError.Network), vm.step)
    }

    @Test
    fun nextCardFeedbackStartsWithTheButtonAgain() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2))
        ai.enqueueGrade(Verdict.CORRECT)
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("1")
        vm.onAskExplain()
        vm.onNext()

        vm.onTyped("2")

        assertFalse((vm.step as ReviewStep.Feedback).explainRequested)
        assertEquals("b", (vm.step as ReviewStep.Feedback).itemId)
    }

    // ---------- One card ----------

    @Test
    fun voiceAnswerRightAtFirstTry() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT, "Đúng rồi, lá bàng màu đỏ!")

        vm.onHeard("  mau do  ")
        assertEquals(ReviewStep.Heard("a", "mau do"), vm.step)
        assertTrue(ai.gradeCalls.isEmpty())

        vm.onConfirmHeard()

        assertEquals(
            ReviewGradeInput(
                grade = 2,
                subject = Subject.TIENG_VIET,
                lessonTitle = "Bài 1: Cây bàng",
                lessonText = FakeLessonAi.SOURCE_TEXT,
                question = "Câu a?",
                expectedAnswer = "Màu đỏ.",
                criteria = "Nói được màu đỏ.",
                sourceQuote = "Mùa thu, lá bàng chuyển sang màu đỏ.",
                answer = "mau do",
                similar = false,
            ),
            ai.gradeCalls.single(),
        )
        assertEquals(ReviewStep.Feedback("a", CardOutcome.FIRST_TRY, "Đúng rồi, lá bàng màu đỏ!"), vm.step)
        assertEquals(
            FakeReviewRepository.Attempt("rs1", "a", "mau do", AnswerSource.VOICE, Verdict.CORRECT, "", clock.now()),
            repo.attempts.single(),
        )
        // Box 1 → 2, due tomorrow (§18: one review per day).
        assertEquals(listOf(Schedule("a", 2, today.plusDays(1), true)), repo.schedules)
    }

    @Test
    fun typedAnswerHasNoHeardStep() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)

        vm.uiState.test {
            assertEquals(ReviewStep.Ask("a", null, null), awaitItem().step)
            vm.onTyped(" màu đỏ ")
            // Read every state until Feedback. StateFlow may skip some, but never the last one.
            val steps = mutableListOf<ReviewStep>()
            while (steps.lastOrNull() !is ReviewStep.Feedback) steps += awaitItem().step
            assertTrue(steps.none { it is ReviewStep.Heard })
            val praise = "Đúng rồi! Em nhớ bài giỏi lắm."
            assertEquals(ReviewStep.Feedback("a", CardOutcome.FIRST_TRY, praise), steps.last())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals("màu đỏ", ai.gradeCalls.single().answer)
        assertEquals(AnswerSource.TYPED, repo.attempts.single().source)
    }

    @Test
    fun blankAnswersAreIgnored() = runTest {
        val vm = newViewModel(entry("a"))

        vm.onHeard("   ")
        vm.onTyped("")

        assertEquals(ReviewStep.Ask("a", null, null), vm.step)
        assertTrue(ai.gradeCalls.isEmpty())
        assertTrue(repo.attempts.isEmpty())
    }

    @Test
    fun wrongThenRightIsAfterHint() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.INCORRECT, "Em nghĩ về mùa thu nhé.")
        ai.enqueueGrade(Verdict.CORRECT, "Giỏi lắm!")

        vm.onTyped("màu xanh")

        assertEquals(ReviewStep.Ask("a", hint = HINT, message = "Em nghĩ về mùa thu nhé."), vm.step)
        assertTrue(repo.schedules.isEmpty())

        vm.onTyped("màu đỏ")

        assertEquals(ReviewStep.Feedback("a", CardOutcome.AFTER_HINT, "Giỏi lắm!"), vm.step)
        assertEquals(listOf(Verdict.INCORRECT, Verdict.CORRECT), repo.attempts.map { it.verdict })
        // Right only after the hint counts as wrong: still box 2 tomorrow (§18 never resets), and everWrong.
        assertEquals(listOf(Schedule("a", 2, today.plusDays(1), false, everWrong = true)), repo.schedules)
    }

    @Test
    fun wrongTwiceOnTheThirdReviewShowsTheAnswerAndAddsTheExtraDay() = runTest {
        val vm = newViewModel(entry("a", box = 3, due = today, last = true))
        ai.enqueueGrade(Verdict.INCORRECT, "Em nghĩ thêm nhé.")
        ai.enqueueGrade(Verdict.INCORRECT, "Chưa đúng.")

        vm.onTyped("màu xanh")
        vm.onTyped("màu vàng")

        val text = "Không sao, mình cùng xem đáp án nhé."
        assertEquals(ReviewStep.Feedback("a", CardOutcome.SHOWN_ANSWER, text), vm.step)
        // §18: a wrong 3rd review → box 4, due tomorrow.
        assertEquals(listOf(Schedule("a", 4, today.plusDays(1), false, everWrong = true)), repo.schedules)
    }

    @Test
    fun finalReviewThatIsNotGradedKeepsTheCardInTheQueue() = runTest {
        val vm = newViewModel(entry("a", box = 3, due = today, last = true))
        ai.enqueueGrade(Verdict.CANNOT_GRADE, "Mình chưa chấm được.")

        vm.onTyped("màu xanh")

        assertEquals(listOf(Verdict.CANNOT_GRADE), repo.attempts.map { it.verdict })
        assertTrue(repo.schedules.isEmpty())
    }

    @Test
    fun speakAgainGoesBackToAskWithTheSameHint() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.INCORRECT, "Em nghĩ thêm nhé.")
        vm.onTyped("màu xanh")
        val ask = vm.step

        vm.onHeard("màu đỏ không")
        vm.onSpeakAgain()

        assertEquals(ask, vm.step)
        assertEquals(1, ai.gradeCalls.size)
    }

    @Test
    fun dontKnowFirstShowsHintWithoutAiCall() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT, "Đúng rồi!")

        vm.onDontKnow()

        assertEquals(ReviewStep.Ask("a", hint = HINT, message = null), vm.step)
        assertTrue(ai.gradeCalls.isEmpty())
        assertEquals(
            FakeReviewRepository.Attempt("rs1", "a", "", AnswerSource.DONT_KNOW, null, "", clock.now()),
            repo.attempts.single(),
        )

        vm.onTyped("màu đỏ")

        assertEquals(CardOutcome.AFTER_HINT, (vm.step as ReviewStep.Feedback).outcome)
        assertEquals(listOf(Schedule("a", 2, today.plusDays(1), false, everWrong = true)), repo.schedules)
    }

    @Test
    fun dontKnowTwiceShowsTheAnswerWithoutAiCall() = runTest {
        val vm = newViewModel(entry("a"))

        vm.onDontKnow()
        vm.onDontKnow()

        assertEquals(CardOutcome.SHOWN_ANSWER, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
        assertEquals(2, repo.attempts.size)
        assertEquals(listOf(Schedule("a", 2, today.plusDays(1), false, everWrong = true)), repo.schedules)
    }

    @Test
    fun wrongThenDontKnowShowsTheAnswer() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.INCORRECT, "Em nghĩ thêm nhé.")

        vm.onTyped("màu xanh")
        vm.onDontKnow()

        assertEquals(CardOutcome.SHOWN_ANSWER, (vm.step as ReviewStep.Feedback).outcome)
    }

    @Test
    fun blankItemHintGetsAFixedHint() = runTest {
        val vm = newViewModel(entry("a", hint = "  "))

        vm.onDontKnow()

        assertEquals(ReviewStep.Ask("a", hint = "Em thử nhớ lại nội dung bài học nhé.", message = null), vm.step)
    }

    @Test
    fun cannotGradeIsNotGradedAndKeepsTheSchedule() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CANNOT_GRADE, "Mình chưa nghe rõ.", reason = "Câu trả lời chỉ là tiếng ồn.")

        vm.onTyped("ừm ừm")

        assertEquals(ReviewStep.Feedback("a", CardOutcome.NOT_GRADED, "Mình chưa nghe rõ."), vm.step)
        assertEquals("Câu trả lời chỉ là tiếng ồn.", repo.attempts.single().note)
        assertEquals(Verdict.CANNOT_GRADE, repo.attempts.single().verdict)
        assertTrue(repo.schedules.isEmpty())
        assertTrue(helpCalls.isEmpty())
    }

    @Test
    fun safetyCaseAsksAnAdultAndHidesClaudeText() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CANNOT_GRADE, "Em kể thêm cho mình nhé.", reason = "AN TOÀN: em nói em bị đau.")

        vm.onTyped("con bị đau")

        assertEquals(listOf(HelpCall("kid-2", null, null, HelpReason.CANNOT_GRADE)), helpCalls)
        val fixed = "Mình chưa chấm được câu này. Em xem đáp án bên dưới nhé."
        assertEquals(ReviewStep.Feedback("a", CardOutcome.NOT_GRADED, fixed), vm.step)
        assertTrue(repo.schedules.isEmpty())
    }

    @Test
    fun gradeErrorThenRetrySendsTheSameAnswer() = runTest {
        val vm = newViewModel(entry("a"))
        ai.grades.addLast(AppResult.Error(AppError.Network))
        ai.enqueueGrade(Verdict.CORRECT, "Đúng rồi!")
        vm.onHeard("màu đỏ")

        vm.onConfirmHeard()

        assertEquals(ReviewStep.GradeFailed("a", AppError.Network), vm.step)
        assertEquals(
            FakeReviewRepository.Attempt("rs1", "a", "màu đỏ", AnswerSource.VOICE, null, "", clock.now()),
            repo.attempts.single(),
        )

        vm.onRetryGrade()

        assertEquals(listOf("màu đỏ", "màu đỏ"), ai.gradeCalls.map { it.answer })
        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)
        assertEquals(listOf(null, Verdict.CORRECT), repo.attempts.map { it.verdict })
        assertEquals(listOf(AnswerSource.VOICE, AnswerSource.VOICE), repo.attempts.map { it.source })
    }

    @Test
    fun gradeErrorThenSkipGoesToNextCardWithoutFeedback() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2))
        ai.grades.addLast(AppResult.Error(AppError.ServerBusy))
        vm.onTyped("màu đỏ")

        vm.onSkip()

        assertEquals(ReviewStep.Ask("b", null, null), vm.step)
        assertEquals(1, vm.uiState.value.index)
        assertTrue(repo.schedules.isEmpty())
    }

    @Test
    fun actionsInTheWrongStepAreIgnored() = runTest {
        val vm = newViewModel(entry("a"))

        vm.onConfirmHeard()
        vm.onSpeakAgain()
        vm.onRetryGrade()
        vm.onSkip()
        vm.onNext()

        assertEquals(ReviewStep.Ask("a", null, null), vm.step)
        assertTrue(ai.gradeCalls.isEmpty())
        assertTrue(repo.attempts.isEmpty())
    }

    @Test
    fun secondCardStartsFreshAfterAWrongFirstCard() = runTest {
        val vm = newViewModel(entry("a", order = 1), entry("b", order = 2))
        ai.enqueueGrade(Verdict.INCORRECT, "Em nghĩ thêm nhé.")
        ai.enqueueGrade(Verdict.INCORRECT, "Chưa đúng.")
        ai.enqueueGrade(Verdict.CORRECT, "Đúng!")
        vm.onTyped("x")
        vm.onTyped("y")
        vm.onNext()

        vm.onTyped("màu đỏ")

        // The misses of card "a" do not count for card "b".
        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)
    }

    // ---------- Summary ----------

    @Test
    fun fullSessionCompletesWithSummary() = runTest {
        val vm = newViewModel(
            entry("a", order = 1),
            entry("b", order = 2),
            entry("c", order = 3),
            entry("d", order = 4),
            entry("e", order = 5),
        )
        // a: first try. b: after the hint. c: shown answer. d: not graded. e: skipped.
        ai.enqueueGrade(Verdict.CORRECT)
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.CORRECT)
        ai.enqueueGrade(Verdict.CANNOT_GRADE, reason = "không chắc")
        ai.grades.addLast(AppResult.Error(AppError.Network))

        vm.onTyped("1")
        vm.onNext()
        vm.onTyped("2")
        vm.onTyped("3")
        vm.onNext()
        vm.onDontKnow()
        vm.onDontKnow()
        vm.onNext()
        vm.onTyped("4")
        vm.onNext()
        vm.onTyped("5")
        assertTrue(repo.completed.isEmpty())
        vm.onSkip()

        assertEquals(
            ReviewStep.Summary(ReviewSummary(total = 5, firstTry = 1, afterHint = 1, shownAnswer = 1, notGraded = 2)),
            vm.step,
        )
        assertEquals(listOf("rs1" to clock.now()), repo.completed)
        assertEquals(
            listOf(
                Schedule("a", 2, today.plusDays(1), true),
                Schedule("b", 2, today.plusDays(1), false, everWrong = true),
                Schedule("c", 2, today.plusDays(1), false, everWrong = true),
            ),
            repo.schedules,
        )
        // Every answer is saved: 1 + 2 + 2 + 1 + 1.
        assertEquals(7, repo.attempts.size)
        assertNull(vm.uiState.value.entries.getOrNull(5))
    }

    @Test
    fun nextAfterTheLastCardShowsSummaryOnce() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")

        vm.onNext()
        vm.onNext()

        assertEquals(
            ReviewStep.Summary(ReviewSummary(total = 1, firstTry = 1, afterHint = 0, shownAnswer = 0, notGraded = 0)),
            vm.step,
        )
        assertEquals(1, repo.completed.size)
    }

    // ---------- Streak celebration (M4) ----------

    @Test
    fun firstFinishTodayShowsTheCelebrationWithTheSummary() = runTest {
        // Mon Nov 9 and Tue Nov 10 done (16:00 in Vietnam). Today Wed Nov 11 is the third day.
        earlierSessions += listOf(Instant.parse("2026-11-09T09:00:00Z"), Instant.parse("2026-11-10T09:00:00Z"))

        val vm = finishedOneCard()

        assertTrue(vm.step is ReviewStep.Summary)
        assertEquals(StreakCelebration(days = 3, milestone = false), vm.uiState.value.celebration)
        assertEquals(listOf("kid-2"), streak.calls)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun laterFinishTheSameDayHasNoCelebration() = runTest {
        // A check or review session finished this morning (08:00 in Vietnam).
        earlierSessions += Instant.parse("2026-11-11T01:00:00Z")

        val vm = finishedOneCard()

        assertTrue(vm.step is ReviewStep.Summary)
        assertNull(vm.uiState.value.celebration)
    }

    @Test
    fun streakErrorStillShowsTheSummaryWithoutCelebration() = runTest {
        streak.error = IllegalStateException("database is locked")

        val vm = finishedOneCard()

        assertEquals(
            ReviewStep.Summary(ReviewSummary(total = 1, firstTry = 1, afterHint = 0, shownAnswer = 0, notGraded = 0)),
            vm.step,
        )
        assertNull(vm.uiState.value.celebration)
        assertEquals(listOf("rs1" to clock.now()), repo.completed)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun nothingDueNeverReadsTheStreak() = runTest {
        val vm = newViewModel(entry("a", due = today.plusDays(1)))

        assertEquals(ReviewStep.NothingDue, vm.step)
        assertNull(vm.uiState.value.celebration)
        assertTrue(streak.calls.isEmpty())
    }

    @Test
    fun noCelebrationBeforeTheSummary() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")

        assertTrue(vm.step is ReviewStep.Feedback)
        assertNull(vm.uiState.value.celebration)
        assertTrue(streak.calls.isEmpty())
    }

    /** One card right at the first try, then "Tiếp" to the summary. */
    private fun finishedOneCard(): ReviewViewModel {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)
        vm.onTyped("màu đỏ")
        vm.onNext()
        return vm
    }

    // ---------- Variants and bonus cards (server/CONTRACT.md §18) ----------

    @Test
    fun variantCardShowsAndGradesTheVariant_withSimilarTrue_andKeepsItForTheHintRetry() = runTest {
        repo.variants = mapOf("a" to listOf(variant("v1", "a", position = 1)))
        val vm = newViewModel(entry("a", box = 2, due = today, last = true))
        assertEquals("v1", vm.uiState.value.entries.single().variant?.id)
        ai.enqueueGrade(Verdict.INCORRECT, "Em thử lại nhé.")
        ai.enqueueGrade(Verdict.CORRECT, "Giỏi lắm!")

        vm.onTyped("7")

        // The hint of the variant, not the root's hint.
        assertEquals(ReviewStep.Ask("a", hint = "Gợi ý v1", message = "Em thử lại nhé."), vm.step)

        vm.onTyped("8")

        val expected = ReviewGradeInput(
            grade = 2,
            subject = Subject.TIENG_VIET,
            lessonTitle = "Bài 1: Cây bàng",
            lessonText = FakeLessonAi.SOURCE_TEXT,
            question = "Câu hỏi v1?",
            expectedAnswer = "Đáp án v1",
            criteria = "Tiêu chí v1",
            sourceQuote = "",
            answer = "7",
            similar = true,
        )
        // Both tries grade the same variant.
        assertEquals(listOf(expected, expected.copy(answer = "8")), ai.gradeCalls)
        assertEquals(listOf("v1", "v1"), repo.attempts.map { it.variantId })
        assertEquals(listOf(Schedule("a", 3, today.plusDays(1), false, everWrong = true)), repo.schedules)
        assertTrue(repo.bonusMarks.isEmpty())
    }

    @Test
    fun newCardShowsTheRootEvenWithVariants() = runTest {
        repo.variants = mapOf("a" to listOf(variant("v1", "a", position = 1)))
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)

        vm.onTyped("màu đỏ")

        assertNull(vm.uiState.value.entries.single().variant)
        assertEquals("Câu a?", ai.gradeCalls.single().question)
        assertFalse(ai.gradeCalls.single().similar)
        assertNull(repo.attempts.single().variantId)
    }

    @Test
    fun bonusAnswerDoesNotChangeTheScheduleAndSetsBonusDate() = runTest {
        repo.variants = mapOf("r" to listOf(variant("v1", "r", position = 1)))
        val vm = newViewModel(retiredWrong("r"))
        val opened = vm.uiState.value.entries.single()
        assertTrue(opened.bonus)
        assertEquals("v1", opened.variant?.id)
        ai.enqueueGrade(Verdict.CORRECT)

        vm.onTyped("8")

        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(repo.schedules.isEmpty())
        assertEquals(listOf("r" to BonusMark(today, everWrong = false)), repo.bonusMarks)
        assertEquals("v1", repo.attempts.single().variantId)
        assertTrue(ai.gradeCalls.single().similar)
    }

    @Test
    fun wrongBonusAnswerSetsBonusDateAndEverWrong_notGradedSetsNothing() = runTest {
        repo.variants = mapOf(
            "r" to listOf(variant("v1", "r", position = 1)),
            "s" to listOf(variant("v2", "s", position = 1)),
        )
        val vm = newViewModel(retiredWrong("r", order = 1), retiredWrong("s", order = 2))
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.CANNOT_GRADE, reason = "không chắc")

        vm.onTyped("1")
        vm.onTyped("2")
        vm.onNext()
        vm.onTyped("3")

        assertEquals(CardOutcome.NOT_GRADED, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(repo.schedules.isEmpty())
        // Only the final outcome of r: the first wrong try and the not-graded card save no mark.
        assertEquals(listOf("r" to BonusMark(today, everWrong = true)), repo.bonusMarks)
    }

    @Test
    fun askExplainOnAVariantStoresTheVariantId() = runTest {
        repo.variants = mapOf("a" to listOf(variant("v1", "a", position = 1)))
        val vm = newViewModel(entry("a", box = 2, due = today, last = true), entry("b", order = 1))
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.INCORRECT)
        ai.enqueueGrade(Verdict.INCORRECT)

        // "b" is new, so it comes first and shows the root.
        vm.onTyped("x")
        vm.onTyped("y")
        vm.onAskExplain()
        vm.onNext()
        vm.onTyped("x")
        vm.onTyped("y")
        vm.onAskExplain()

        assertEquals(
            listOf(
                FakeReviewRepository.ExplainRow("kid-2", "rs1", "b", clock.now(), variantId = null),
                FakeReviewRepository.ExplainRow("kid-2", "rs1", "a", clock.now(), variantId = "v1"),
            ),
            repo.explainRows,
        )
    }

    // ---------- Helpers ----------

    // ---------- English lessons (server/CONTRACT.md §19) ----------

    @Test
    fun english_exactTypedMatch_isCorrectWithoutAnAiCall() = runTest {
        val vm = newViewModel(english("a", "\"Thứ Hai\" tiếng Anh là từ gì?", "Monday"))

        vm.onTyped(" monday ")

        assertEquals(ReviewStep.Feedback("a", CardOutcome.FIRST_TRY, "Đúng rồi! Em giỏi lắm."), vm.step)
        assertTrue(ai.gradeCalls.isEmpty())
        val attempt = repo.attempts.single()
        assertEquals(AnswerSource.TYPED, attempt.source)
        assertEquals(Verdict.CORRECT, attempt.verdict)
        assertEquals("monday", attempt.answer)
        assertEquals(listOf(Schedule("a", 2, today.plusDays(1), true)), repo.schedules)
    }

    @Test
    fun english_voiceMatchWithTheEightyPercentRule_isCorrectWithoutAnAiCall() = runTest {
        val vm = newViewModel(english("a", "Nghe rồi đọc to: {en:I get up at six o'clock.}", "I get up at six o'clock"))

        vm.onHeard("I get up at six o clock")
        vm.onConfirmHeard()

        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
        assertEquals(AnswerSource.VOICE, repo.attempts.single().source)
    }

    @Test
    fun english_noLocalMatch_callsTheGraderWithTheAnswerSource() = runTest {
        val vm = newViewModel(
            english("a", "\"Thứ Hai\" tiếng Anh là từ gì?", "Monday"),
            english("b", "{en:apple} nghĩa là gì?", "quả táo", order = 1),
        )
        ai.enqueueGrade(Verdict.CORRECT)
        ai.enqueueGrade(Verdict.INCORRECT, "Em viết lại {en:Monday} nhé.")

        // Easy first (§19): the English → Vietnamese card (level 2) comes before "Monday" (level 3).
        vm.onHeard("trái táo")
        vm.onConfirmHeard()
        val first = ai.gradeCalls.single()
        assertEquals("{en:apple} nghĩa là gì?", first.question)
        assertEquals(GradeAnswerSource.VOICE, first.answerSource)
        assertEquals(Subject.TIENG_ANH, first.subject)
        assertEquals("trái táo", first.answer)
        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)

        vm.onNext()
        vm.onTyped("Mondai")

        assertEquals(2, ai.gradeCalls.size)
        assertEquals(GradeAnswerSource.TYPED, ai.gradeCalls.last().answerSource)
        assertEquals("Mondai", ai.gradeCalls.last().answer)
        assertEquals("Em viết lại {en:Monday} nhé.", (vm.step as ReviewStep.Ask).message)
    }

    @Test
    fun english_personalItemWithoutAMatch_isIncorrectLocally_withTheHint() = runTest {
        val vm = newViewModel(
            english(
                "a",
                "🎧 Cô hỏi: {nghe:How old are you?} Em trả lời.",
                "I'm * years old",
                hint = "{en:I'm ___ years old.}",
            ),
        )

        vm.onTyped("I am fine")

        assertEquals(
            ReviewStep.Ask(
                "a",
                hint = "{en:I'm ___ years old.}",
                message = "Chưa đúng rồi. Em đọc gợi ý rồi thử lại nhé.",
            ),
            vm.step,
        )
        assertTrue(ai.gradeCalls.isEmpty())
        assertEquals(Verdict.INCORRECT, repo.attempts.single().verdict)

        // The second try matches the `*`: right after the hint, still no AI call.
        vm.onTyped("I'm nine years old")

        assertEquals(CardOutcome.AFTER_HINT, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
    }

    @Test
    fun english_vietnameseAnswerToAnEnglishItem_isIncorrectLocally_noAiCall() = runTest {
        val vm = newViewModel(
            english(
                "a",
                "Nghe rồi đọc to câu này: {nghe:It's three fifteen.} {en:It's three fifteen.}",
                "It's three fifteen.",
            ),
        )

        vm.onTyped("bây giờ là ba giờ mười lăm")

        assertTrue(ai.gradeCalls.isEmpty())
        assertEquals(Verdict.INCORRECT, repo.attempts.single().verdict)
        assertTrue(vm.step is ReviewStep.Ask)
    }

    @Test
    fun english_personalItemNeverGoesToTheAi_evenTwiceWrong() = runTest {
        val vm = newViewModel(english("a", "Em trả lời: {nghe:What time do you get up?}", "I get up at *"))

        vm.onTyped("Monday")
        vm.onTyped("Sunday")

        assertEquals(CardOutcome.SHOWN_ANSWER, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
    }

    @Test
    fun english_rightChoice_isCorrect_sourceChoice_noAiCall() = runTest {
        val vm = newViewModel(english("a", "\"Thứ Hai\" tiếng Anh là gì? {chon:Monday|Tuesday|Sunday}", "Monday"))

        vm.onChoice("Monday")

        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
        val attempt = repo.attempts.single()
        assertEquals(AnswerSource.CHOICE, attempt.source)
        assertEquals(Verdict.CORRECT, attempt.verdict)
        assertEquals("Monday", attempt.answer)
    }

    @Test
    fun english_wrongChoice_showsTheHintAndGreysTheOption_thenASecondTry() = runTest {
        val vm = newViewModel(english("a", "\"Thứ Hai\" tiếng Anh là gì? {chon:Monday|Tuesday|Sunday}", "Monday"))

        vm.onChoice("Sunday")

        val ask = vm.step as ReviewStep.Ask
        assertEquals("Sunday", ask.wrongChoice)
        assertEquals(HINT, ask.hint)
        assertEquals(listOf(AnswerSource.CHOICE to Verdict.INCORRECT), repo.attempts.map { it.source to it.verdict })

        // The greyed option does nothing.
        vm.onChoice("Sunday")
        assertEquals(ask, vm.step)
        assertEquals(1, repo.attempts.size)

        vm.onChoice("Monday")

        assertEquals(CardOutcome.AFTER_HINT, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
        assertEquals(listOf(Schedule("a", 2, today.plusDays(1), false, everWrong = true)), repo.schedules)
    }

    @Test
    fun english_choiceOptionsThatDifferOnlyInCase_onlyTheExactOptionIsRight() = runTest {
        val vm = newViewModel(english("a", "Chọn cách viết đúng: {chon:monday|Monday}", "Monday"))

        vm.onChoice("monday")

        assertEquals("monday", (vm.step as ReviewStep.Ask).wrongChoice)
        vm.onChoice("Monday")
        assertEquals(CardOutcome.AFTER_HINT, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
    }

    @Test
    fun english_choiceAnswerWithAFormatDifference_stillMatchesItsOption() = runTest {
        // The AI wrote the answer without the end mark of the option.
        val vm = newViewModel(english("a", "Em chọn: {chon:I'm fine.|I'm nine.}", "I'm fine"))

        vm.onChoice("I'm fine.")

        assertEquals(CardOutcome.FIRST_TRY, (vm.step as ReviewStep.Feedback).outcome)
    }

    @Test
    fun english_twoWrongChoices_showTheAnswer() = runTest {
        val vm = newViewModel(english("a", "Chọn: {chon:on|in|at}", "on"))

        vm.onChoice("in")
        vm.onChoice("at")

        assertEquals(CardOutcome.SHOWN_ANSWER, (vm.step as ReviewStep.Feedback).outcome)
        assertTrue(ai.gradeCalls.isEmpty())
    }

    @Test
    fun choiceOutsideTheAskStepIsIgnored() = runTest {
        val vm = newViewModel(english("a", "Chọn: {chon:on|in|at}", "on"))
        vm.onChoice("on")
        val feedback = vm.step

        vm.onChoice("in")

        assertEquals(feedback, vm.step)
        assertEquals(1, repo.attempts.size)
    }

    @Test
    fun otherSubjects_sendNoAnswerSource_andNeverGradeLocally() = runTest {
        val vm = newViewModel(entry("a"))
        ai.enqueueGrade(Verdict.CORRECT)

        // The exact expected answer: Vietnamese lessons still go to the AI, as before.
        vm.onTyped("Màu đỏ.")

        assertEquals(1, ai.gradeCalls.size)
        assertNull(ai.gradeCalls.single().answerSource)
    }

    @Test
    fun englishOnlySession_picksOnlyEnglishCards_easyFirst_andConsumesOnlyEnglishSkips() = runTest {
        val skippedMath = entry("math-skip", box = 2, due = today, last = true, order = 5)
        val skippedEnglish = english("en-skip", "Dịch: {en:cat}", "con mèo", order = 6, due = today)
        repo.entryList = listOf(
            entry("math", order = 0),
            english("en-sentence", "Sắp xếp: {en:time / it / What / is}", "What time is it", order = 1),
            english("en-choice", "Chọn: {chon:on|in|at}", "on", order = 2),
            skippedMath.copy(item = skippedMath.item.copy(skipNext = true)),
            skippedEnglish.copy(item = skippedEnglish.item.copy(skipNext = true)),
        )
        val vm = ReviewViewModel(
            profileId = "kid-2",
            repo = repo,
            ai = ai,
            help = HelpRequester { _, _, _, _ -> },
            clock = clock,
            streak = streak,
            subject = Subject.TIENG_ANH,
        )

        assertEquals(listOf("en-choice", "en-sentence"), vm.uiState.value.entries.map { it.item.id })
        assertEquals(listOf<Subject?>(Subject.TIENG_ANH), repo.consumedSubjects)
        val skips = repo.entryList.associate { it.item.id to it.item.skipNext }
        assertEquals(true, skips["math-skip"])
        assertEquals(false, skips["en-skip"])
    }

    private fun entry(
        id: String,
        box: Int = 1,
        due: LocalDate? = null,
        last: Boolean? = null,
        order: Long = 0,
        hint: String = HINT,
        origin: ReviewOrigin = ReviewOrigin.GENERATED,
        similarOf: String? = null,
        quote: String = "Mùa thu, lá bàng chuyển sang màu đỏ.",
    ) = ReviewEntry(
        item = ReviewItem(
            id = id,
            lessonId = "l1",
            profileId = "kid-2",
            question = "Câu $id?",
            answer = "Màu đỏ.",
            hint = hint,
            criteria = "Nói được màu đỏ.",
            sourceQuote = quote,
            origin = origin,
            box = box,
            dueDate = due,
            lastResultCorrect = last,
            createdOrder = order,
            similarOf = similarOf,
        ),
        lessonTitle = "Bài 1: Cây bàng",
        subject = Subject.TIENG_VIET,
        lessonText = FakeLessonAi.SOURCE_TEXT,
    )

    /** A card of an English lesson (§19). */
    private fun english(
        id: String,
        question: String,
        answer: String,
        hint: String = HINT,
        order: Long = 0,
        due: LocalDate? = null,
    ): ReviewEntry {
        val base = entry(id, order = order, hint = hint, due = due, last = due?.let { true })
        return base.copy(
            item = base.item.copy(question = question, answer = answer, criteria = "", sourceQuote = ""),
            lessonTitle = "Unit 3: My week",
            subject = Subject.TIENG_ANH,
            lessonText = "Monday, Tuesday, Sunday",
        )
    }

    /** A retired card that was wrong once, 3 days ago: a bonus candidate when it has a variant. */
    private fun retiredWrong(id: String, order: Long = 0): ReviewEntry {
        val base = entry(id, box = 3, due = today.minusDays(3), last = false, order = order)
        return base.copy(item = base.item.copy(retired = true, everWrong = true))
    }

    private fun variant(id: String, itemId: String, position: Int) = ReviewVariant(
        id = id,
        itemId = itemId,
        position = position,
        question = "Câu hỏi $id?",
        answer = "Đáp án $id",
        hint = "Gợi ý $id",
        criteria = "Tiêu chí $id",
    )

    private companion object {
        const val HINT = "Em nhớ lại đoạn nói về mùa thu nhé."
    }
}
