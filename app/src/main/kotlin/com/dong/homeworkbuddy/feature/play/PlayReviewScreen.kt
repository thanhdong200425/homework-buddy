package com.dong.homeworkbuddy.feature.play

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dong.homeworkbuddy.feature.review.ReviewActions
import com.dong.homeworkbuddy.feature.review.ReviewScreen
import com.dong.homeworkbuddy.feature.review.ReviewStep
import com.dong.homeworkbuddy.feature.review.ReviewUiState

/**
 * A review session with the block board.
 * - The questions, grading and schedule stay in [ReviewScreen] and its ViewModel.
 * - After a card that earned shapes, this screen shows [PlaceBoard] until the tray is empty.
 * - A full board freezes. The remaining cards use the normal review screen, so their schedule still updates.
 * - [PlayViewModel.onFeedback] is safe to call again for the same card: it deals only once.
 */
@Composable
fun PlayReviewScreen(
    state: ReviewUiState,
    actions: ReviewActions,
    playModel: PlayViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val play by playModel.uiState.collectAsStateWithLifecycle()
    val feedback = state.step as? ReviewStep.Feedback
    val sessionId = state.sessionId
    LaunchedEffect(sessionId, feedback?.itemId, feedback?.outcome) {
        if (feedback != null && sessionId != null) {
            playModel.onFeedback(sessionId, feedback.itemId, feedback.outcome)
        }
    }
    // One frame before the deal: show the board (with a spinner) instead of the "next" button.
    // A missing session id falls through to the normal review screen, so the child is never stuck.
    val waitingToDeal = feedback != null &&
        sessionId != null &&
        play.boardItemId != feedback.itemId &&
        PlayRules.piecesFor(feedback.outcome) > 0 &&
        !play.locked
    if (feedback != null && (play.boardItemId == feedback.itemId || waitingToDeal)) {
        // While the deal is still one frame away, do not flash the previous card's message or tray.
        val shown = if (waitingToDeal) {
            play.copy(
                awardText = PlayRules.awardText(feedback.outcome),
                tray = emptyList(),
                selectedId = null,
                clearText = null,
                rejectText = null,
            )
        } else {
            play
        }
        PlaceBoard(
            play = shown,
            dealing = waitingToDeal,
            isLast = state.index >= state.entries.lastIndex,
            explainRequested = feedback.explainRequested,
            busy = state.busy,
            onSelect = playModel::select,
            onTapCell = playModel::tapCell,
            onAskExplain = actions::onAskExplain,
            onNext = actions::onNext,
            modifier = modifier,
        )
    } else {
        val cardId = state.step.cardId()
        val note = if (play.locked && play.lockItemId != null && play.lockItemId == cardId) {
            PlayRules.LOCK_TEXT
        } else {
            null
        }
        ReviewScreen(
            state = state,
            actions = actions,
            onExit = onExit,
            modifier = modifier,
            playScore = play.score,
            playNote = note,
        )
    }
}

private fun ReviewStep.cardId(): String? = when (this) {
    is ReviewStep.Ask -> itemId
    is ReviewStep.Heard -> itemId
    is ReviewStep.Grading -> itemId
    is ReviewStep.GradeFailed -> itemId
    is ReviewStep.Feedback -> itemId
    ReviewStep.Loading, ReviewStep.NothingDue, is ReviewStep.Summary -> null
}
