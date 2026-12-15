package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.feature.check.CheckStep
import com.dong.homeworkbuddy.feature.check.CheckUiState
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.review.AddLessonStep
import com.dong.homeworkbuddy.feature.review.AddLessonUiState
import com.dong.homeworkbuddy.feature.review.CardOutcome
import com.dong.homeworkbuddy.feature.review.ReviewStep
import com.dong.homeworkbuddy.feature.review.ReviewUiState

// Which mood the small owl shows in each flow. Pure functions, so they are easy to test.
// Rule of thumb: waiting for the AI → THINK, right → HAPPY, wrong or error → ENCOURAGE (never sad),
// a celebration on Summary → CHEER, everything else → IDLE.

fun moodFor(state: CheckUiState): Mood = when {
    // An error message on any step (grading failed, a photo was not saved): the owl encourages,
    // it does not keep "thinking" next to the error.
    state.error != null -> Mood.ENCOURAGE

    else -> checkStepMood(state)
}

private fun checkStepMood(state: CheckUiState): Mood = when (state.step) {
    CheckStep.Reading, CheckStep.Grading -> Mood.THINK

    is CheckStep.ReadFailed, is CheckStep.Unreadable, is CheckStep.Fix -> Mood.ENCOURAGE

    CheckStep.Results -> {
        val notRight = state.questions.any {
            it.status == QuestionStatus.INCORRECT || it.status == QuestionStatus.NEEDS_HELP
        }
        if (notRight) Mood.ENCOURAGE else Mood.HAPPY
    }

    is CheckStep.Summary -> if (state.celebration != null) Mood.CHEER else Mood.HAPPY

    CheckStep.CaptureTask, CheckStep.CaptureAnswer -> Mood.IDLE

    is CheckStep.Confirm, is CheckStep.Recheck, is CheckStep.RetakeOne -> Mood.IDLE
}

fun moodFor(state: ReviewUiState): Mood = when (val step = state.step) {
    is ReviewStep.Grading -> Mood.THINK

    is ReviewStep.Ask -> if (step.hint != null) Mood.ENCOURAGE else Mood.IDLE

    is ReviewStep.GradeFailed -> Mood.ENCOURAGE

    is ReviewStep.Feedback -> when (step.outcome) {
        CardOutcome.FIRST_TRY, CardOutcome.AFTER_HINT -> Mood.HAPPY
        CardOutcome.SHOWN_ANSWER, CardOutcome.NOT_GRADED, CardOutcome.SKIPPED -> Mood.ENCOURAGE
    }

    is ReviewStep.Summary -> if (state.celebration != null) Mood.CHEER else Mood.HAPPY

    ReviewStep.NothingDue -> Mood.HAPPY

    ReviewStep.Loading, is ReviewStep.Heard -> Mood.IDLE
}

fun moodFor(state: AddLessonUiState): Mood = if (state.error != null) Mood.ENCOURAGE else addLessonStepMood(state)

private fun addLessonStepMood(state: AddLessonUiState): Mood = when (state.step) {
    AddLessonStep.Reading -> Mood.THINK
    is AddLessonStep.Sent -> Mood.HAPPY
    is AddLessonStep.Unreadable, is AddLessonStep.ReadFailed -> Mood.ENCOURAGE
    AddLessonStep.Capture -> Mood.IDLE
}
