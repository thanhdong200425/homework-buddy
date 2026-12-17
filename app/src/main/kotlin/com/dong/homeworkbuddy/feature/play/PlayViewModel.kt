package com.dong.homeworkbuddy.feature.play

import androidx.lifecycle.ViewModel
import com.dong.homeworkbuddy.feature.review.CardOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the place screen and the score line read. The board lives only in this session. */
data class PlayUiState(
    val score: Int = 0,
    val locked: Boolean = false,
    val grid: List<List<BlockColor?>> = BlockGame.emptyGrid(),
    val tray: List<TrayPiece> = emptyList(),
    val selectedId: Int? = null,
    /** The card whose shapes are still on the place screen. Null: show the normal review screen. */
    val boardItemId: String? = null,
    val awardText: String = "",
    /** The card that filled the board. Later cards do not repeat the long message. */
    val lockItemId: String? = null,
    val clearText: String? = null,
    val rejectText: String? = null,
)

/**
 * The block board for one review session.
 * - [onFeedback] runs once per card. A second call for the same card does not deal again.
 * - The piece bag is shuffled from the review session id, so the same session deals the same shapes.
 * - Nothing is saved. Closing the screen drops the score.
 */
class PlayViewModel : ViewModel() {
    private var game: BlockGame = BlockGame.new(seed = 0)
    private var seeded = false
    private val awarded = mutableSetOf<String>()

    private val _uiState = MutableStateFlow(PlayUiState())
    val uiState: StateFlow<PlayUiState> = _uiState.asStateFlow()

    fun onFeedback(sessionId: String, itemId: String, outcome: CardOutcome) {
        if (!awarded.add(itemId)) return
        if (!seeded) {
            game = BlockGame.new(sessionId.hashCode().toLong())
            seeded = true
        }
        val wasLocked = game.locked
        val count = PlayRules.piecesFor(outcome)
        if (count > 0 && !game.locked) game = game.deal(count)
        val lockItemId = if (!wasLocked && game.locked) itemId else _uiState.value.lockItemId
        _uiState.value = snapshot(
            boardItemId = if (game.tray.isNotEmpty()) itemId else null,
            awardText = PlayRules.awardText(outcome),
            lockItemId = lockItemId,
            selectedId = null,
            clearText = null,
            rejectText = null,
        )
    }

    /** Tapping the selected shape again puts it down. */
    fun select(id: Int) {
        val state = _uiState.value
        if (state.tray.none { it.id == id }) return
        _uiState.value = state.copy(
            selectedId = if (state.selectedId == id) null else id,
            rejectText = null,
        )
    }

    /** The child tapped a cell. The cell is the top-left of the selected shape. */
    fun tapCell(row: Int, col: Int) {
        val state = _uiState.value
        val id = state.selectedId ?: return
        val outcome = game.place(id, row, col)
        if (!outcome.placed) {
            _uiState.value = state.copy(rejectText = PlayRules.REJECT_TEXT)
            return
        }
        game = outcome.game
        val lockItemId = if (game.locked) state.boardItemId ?: state.lockItemId else state.lockItemId
        _uiState.value = snapshot(
            boardItemId = state.boardItemId,
            awardText = state.awardText,
            lockItemId = lockItemId,
            selectedId = null,
            clearText = if (outcome.linesCleared > 0) PlayRules.CLEAR_TEXT else null,
            rejectText = null,
        )
    }

    private fun snapshot(
        boardItemId: String?,
        awardText: String,
        lockItemId: String?,
        selectedId: Int?,
        clearText: String?,
        rejectText: String?,
    ) = PlayUiState(
        score = game.score,
        locked = game.locked,
        grid = game.grid,
        tray = game.tray,
        selectedId = selectedId,
        boardItemId = boardItemId,
        awardText = awardText,
        lockItemId = lockItemId,
        clearText = clearText,
        rejectText = rejectText,
    )
}
