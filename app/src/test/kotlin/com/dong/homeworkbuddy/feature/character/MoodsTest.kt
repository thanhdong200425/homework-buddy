package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.CheckStep
import com.dong.homeworkbuddy.feature.check.CheckUiState
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.check.SessionSummary
import com.dong.homeworkbuddy.feature.review.AddLessonStep
import com.dong.homeworkbuddy.feature.review.AddLessonUiState
import com.dong.homeworkbuddy.feature.review.CardOutcome
import com.dong.homeworkbuddy.feature.review.ReviewStep
import com.dong.homeworkbuddy.feature.review.ReviewSummary
import com.dong.homeworkbuddy.feature.review.ReviewUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class MoodsTest {
    private val cheer = StreakCelebration(days = 3, milestone = false)

    // ---------- Check flow ----------

    @Test
    fun checkWaitingForTheAiIsThink() {
        assertEquals(Mood.THINK, moodFor(CheckUiState(step = CheckStep.Reading)))
        assertEquals(Mood.THINK, moodFor(CheckUiState(step = CheckStep.Grading)))
    }

    @Test
    fun checkReadProblemsAndFixAreEncourage() {
        assertEquals(Mood.ENCOURAGE, moodFor(CheckUiState(step = CheckStep.ReadFailed(AppError.Network))))
        assertEquals(Mood.ENCOURAGE, moodFor(CheckUiState(step = CheckStep.Unreadable(attempts = 1))))
        assertEquals(Mood.ENCOURAGE, moodFor(CheckUiState(step = CheckStep.Fix("q0"))))
    }

    @Test
    fun checkAnErrorOnAnyStepIsEncourage() {
        // Grading failed: the step stays Grading, but the owl must not keep "thinking" next to the error.
        assertEquals(
            Mood.ENCOURAGE,
            moodFor(CheckUiState(step = CheckStep.Grading, error = AppError.Network)),
        )
        assertEquals(
            Mood.ENCOURAGE,
            moodFor(CheckUiState(step = CheckStep.RetakeOne("q0"), error = AppError.ServerBusy)),
        )
        assertEquals(
            Mood.ENCOURAGE,
            moodFor(CheckUiState(step = CheckStep.CaptureTask, error = AppError.Unexpected("save"))),
        )
    }

    @Test
    fun checkResultsAllRightIsHappy() {
        val state = CheckUiState(
            step = CheckStep.Results,
            questions = listOf(question("q0", QuestionStatus.CORRECT), question("q1", QuestionStatus.CORRECT)),
        )

        assertEquals(Mood.HAPPY, moodFor(state))
    }

    @Test
    fun checkResultsWithAWrongOrNeedsHelpQuestionIsEncourage() {
        val right = question("q0", QuestionStatus.CORRECT)
        for (status in listOf(QuestionStatus.INCORRECT, QuestionStatus.NEEDS_HELP)) {
            val state = CheckUiState(step = CheckStep.Results, questions = listOf(right, question("q1", status)))

            assertEquals("status $status", Mood.ENCOURAGE, moodFor(state))
        }
    }

    @Test
    fun checkSummaryIsCheerOnlyWithACelebration() {
        val summary = CheckStep.Summary(
            SessionSummary(total = 1, firstTry = 1, afterHint = 0, afterGuidance = 0, needsHelp = 0),
        )

        assertEquals(Mood.CHEER, moodFor(CheckUiState(step = summary, celebration = cheer)))
        assertEquals(Mood.HAPPY, moodFor(CheckUiState(step = summary, celebration = null)))
    }

    @Test
    fun checkCameraAndConfirmAreIdle() {
        val steps =
            listOf(CheckStep.CaptureTask, CheckStep.CaptureAnswer, CheckStep.Confirm("q0"), CheckStep.RetakeOne("q0"))
        for (step in steps) {
            assertEquals("step $step", Mood.IDLE, moodFor(CheckUiState(step = step)))
        }
    }

    // ---------- Review session ----------

    @Test
    fun reviewGradingIsThink() {
        assertEquals(Mood.THINK, moodFor(ReviewUiState(step = ReviewStep.Grading("a"))))
    }

    @Test
    fun reviewAskIsIdleAndEncourageWithAHint() {
        assertEquals(Mood.IDLE, moodFor(ReviewUiState(step = ReviewStep.Ask("a", hint = null, message = null))))
        assertEquals(Mood.ENCOURAGE, moodFor(ReviewUiState(step = ReviewStep.Ask("a", hint = "Gợi ý", message = null))))
        assertEquals(
            Mood.ENCOURAGE,
            moodFor(ReviewUiState(step = ReviewStep.Ask("a", hint = "Gợi ý", message = "Chưa đúng"))),
        )
    }

    @Test
    fun reviewGradeFailedIsEncourage() {
        assertEquals(Mood.ENCOURAGE, moodFor(ReviewUiState(step = ReviewStep.GradeFailed("a", AppError.Network))))
    }

    @Test
    fun reviewFeedbackIsHappyOnlyWhenRight() {
        val expected = mapOf(
            CardOutcome.FIRST_TRY to Mood.HAPPY,
            CardOutcome.AFTER_HINT to Mood.HAPPY,
            CardOutcome.SHOWN_ANSWER to Mood.ENCOURAGE,
            CardOutcome.NOT_GRADED to Mood.ENCOURAGE,
            CardOutcome.SKIPPED to Mood.ENCOURAGE,
        )
        // A new CardOutcome must get a line here.
        assertEquals(CardOutcome.entries.toSet(), expected.keys)
        for ((outcome, mood) in expected) {
            val state = ReviewUiState(step = ReviewStep.Feedback("a", outcome, "msg"))

            assertEquals("outcome $outcome", mood, moodFor(state))
        }
    }

    @Test
    fun reviewSummaryIsCheerOnlyWithACelebration() {
        val summary = ReviewStep.Summary(
            ReviewSummary(total = 1, firstTry = 1, afterHint = 0, shownAnswer = 0, notGraded = 0),
        )

        assertEquals(Mood.CHEER, moodFor(ReviewUiState(step = summary, celebration = cheer)))
        assertEquals(Mood.HAPPY, moodFor(ReviewUiState(step = summary, celebration = null)))
    }

    @Test
    fun reviewNothingDueIsHappy() {
        assertEquals(Mood.HAPPY, moodFor(ReviewUiState(step = ReviewStep.NothingDue)))
    }

    @Test
    fun reviewLoadingAndHeardAreIdle() {
        assertEquals(Mood.IDLE, moodFor(ReviewUiState(step = ReviewStep.Loading)))
        assertEquals(Mood.IDLE, moodFor(ReviewUiState(step = ReviewStep.Heard("a", "màu đỏ"))))
    }

    // ---------- Add a lesson ----------

    @Test
    fun addLessonMoods() {
        assertEquals(Mood.IDLE, moodFor(AddLessonUiState(step = AddLessonStep.Capture)))
        assertEquals(Mood.THINK, moodFor(AddLessonUiState(step = AddLessonStep.Reading)))
        assertEquals(Mood.ENCOURAGE, moodFor(AddLessonUiState(step = AddLessonStep.Unreadable(attempts = 1))))
        assertEquals(Mood.ENCOURAGE, moodFor(AddLessonUiState(step = AddLessonStep.ReadFailed(AppError.Network))))
        assertEquals(
            Mood.HAPPY,
            moodFor(AddLessonUiState(step = AddLessonStep.Sent(title = "Bài 1", itemCount = 3, extracted = true))),
        )
        assertEquals(
            Mood.HAPPY,
            moodFor(AddLessonUiState(step = AddLessonStep.Sent(title = "", itemCount = 0, extracted = false))),
        )
        // A photo that could not be saved shows an error on Capture.
        assertEquals(
            Mood.ENCOURAGE,
            moodFor(AddLessonUiState(step = AddLessonStep.Capture, error = AppError.Unexpected("save"))),
        )
    }

    private fun question(id: String, status: QuestionStatus) = CheckQuestion(
        id = id,
        sessionId = "s1",
        index = 0,
        label = "Câu 1",
        type = QuestionType.READING,
        taskText = "Vì sao Lan vui?",
        passageText = "",
        readAnswer = "Vì Lan đi chơi",
        math = MathItem("", "", "", "", MathBlank.NONE),
        unsure = emptyList(),
        confirmedAnswer = "Vì Lan đi chơi",
        confirmedMath = null,
        readFixedByKid = false,
        status = status,
        outcome = null,
        helpLevel = 0,
        hints = emptyList(),
        messageForKid = "",
        wrongAttempts = 0,
    )
}
