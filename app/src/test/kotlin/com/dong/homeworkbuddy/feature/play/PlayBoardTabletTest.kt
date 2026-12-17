package com.dong.homeworkbuddy.feature.play

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.feature.TabletComposeTest
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.review.CardOutcome
import com.dong.homeworkbuddy.feature.review.ReviewActions
import com.dong.homeworkbuddy.feature.review.ReviewEntry
import com.dong.homeworkbuddy.feature.review.ReviewItem
import com.dong.homeworkbuddy.feature.review.ReviewStep
import com.dong.homeworkbuddy.feature.review.ReviewUiState
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.SkyBackground
import com.dong.homeworkbuddy.ui.theme.SkyStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The place screen on the tablet: deal 3 shapes, highlight one, place it, and show a line clear. */
@RunWith(AndroidJUnit4::class)
class PlayBoardTabletTest : TabletComposeTest() {
    @Test(timeout = 60_000)
    fun tappingAShapeThenALegalCellPlacesItAndScores() {
        val model = PlayViewModel()
        composeRule.setContent {
            HomeworkBuddyTheme {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground(SkyStyle.SOFT)
                    PlayReviewScreen(
                        state = awardedFeedback(),
                        actions = IdleReviewActions,
                        playModel = model,
                        onExit = {},
                    )
                }
            }
        }
        composeRule.waitUntil(5_000) { model.uiState.value.tray.size == 3 }
        composeRule.onNodeWithText(PlayRules.FIRST_TRY_TEXT).assertIsDisplayed()
        composeRule.onNodeWithText(PlayRules.scoreLine(0)).assertIsDisplayed()

        val piece = model.uiState.value.tray.first()
        composeRule.onNodeWithTag("tray-piece-${piece.id}").performClick()
        composeRule.onNodeWithText("Đang chọn").assertIsDisplayed()
        capture("place-board-three-shapes")

        composeRule.onNodeWithTag("block-cell-0-0").performClick()
        val scored = model.uiState.value
        assertEquals(piece.kind.cells().size, scored.score)
        assertEquals(2, scored.tray.size)
        assertTrue(scored.grid[0][0] != null)
        composeRule.onNodeWithText(PlayRules.scoreLine(scored.score)).assertIsDisplayed()
        capture("place-board-placed")
    }

    @Test(timeout = 60_000)
    fun aFinishedLineShowsTheClearAndTheScore() {
        val grid = BlockGame.emptyGrid().mapIndexed { row, line ->
            if (row != 0) line else line.mapIndexed { col, cell -> if (col < 7) BlockColor.BLUE else cell }
        }
        val game = BlockGame(
            grid = grid,
            tray = listOf(
                TrayPiece(1, PieceKind.MONO, BlockColor.AMBER),
                TrayPiece(2, PieceKind.SQUARE, BlockColor.GREEN),
                TrayPiece(3, PieceKind.T, BlockColor.PURPLE),
            ),
            score = 0,
            locked = false,
            queue = emptyList(),
            seed = 1,
            nextId = 4,
            colorIndex = 3,
        )
        val placed = game.place(1, 0, 7)
        assertEquals(1, placed.linesCleared)
        composeRule.setContent {
            HomeworkBuddyTheme {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground(SkyStyle.SOFT)
                    PlaceBoard(
                        play = PlayUiState(
                            score = placed.game.score,
                            grid = placed.game.grid,
                            tray = placed.game.tray,
                            selectedId = 2,
                            awardText = PlayRules.FIRST_TRY_TEXT,
                            clearText = PlayRules.CLEAR_TEXT,
                        ),
                        dealing = false,
                        isLast = false,
                        explainRequested = false,
                        busy = false,
                        onSelect = {},
                        onTapCell = { _, _ -> },
                        onAskExplain = {},
                        onNext = {},
                    )
                }
            }
        }
        composeRule.onNodeWithText(PlayRules.CLEAR_TEXT).assertIsDisplayed()
        composeRule.onNodeWithText(PlayRules.scoreLine(placed.game.score)).assertIsDisplayed()
        composeRule.onNodeWithText("Đang chọn").assertIsDisplayed()
        capture("place-board-line-clear")
    }

    private fun awardedFeedback(): ReviewUiState {
        val item = ReviewItem(
            id = "card-1",
            lessonId = "lesson-1",
            profileId = "p1",
            question = "2 + 2 = ?",
            answer = "4",
            hint = "",
            criteria = "",
            sourceQuote = "",
            origin = ReviewOrigin.GENERATED,
            box = 1,
            dueDate = null,
            lastResultCorrect = null,
            createdOrder = 1,
            similarOf = null,
        )
        return ReviewUiState(
            profile = KidProfile("p1", "Bé lớp 2", 2),
            sessionId = "session-shot",
            step = ReviewStep.Feedback("card-1", CardOutcome.FIRST_TRY, "Đúng rồi!"),
            entries = listOf(
                ReviewEntry(item = item, lessonTitle = "Phép cộng", subject = Subject.TOAN, lessonText = ""),
            ),
        )
    }
}

private object IdleReviewActions : ReviewActions {
    override fun onHeard(text: String) = Unit

    override fun onConfirmHeard() = Unit

    override fun onSpeakAgain() = Unit

    override fun onTyped(text: String) = Unit

    override fun onChoice(option: String) = Unit

    override fun onDontKnow() = Unit

    override fun onRetryGrade() = Unit

    override fun onSkip() = Unit

    override fun onNext() = Unit

    override fun onAskExplain() = Unit
}
