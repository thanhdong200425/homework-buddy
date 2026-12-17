package com.dong.homeworkbuddy.feature.play

import com.dong.homeworkbuddy.feature.review.CardOutcome

/**
 * How a review answer turns into blocks.
 * - A first-try correct answer deals 3 shapes. A correct answer after the hint deals 1.
 *   Any other outcome deals none. Shapes do not rotate.
 * - Score: 1 point per cell placed, 10 per full line, and 20 extra when 2 or more lines clear together.
 * - The score is for this session only. It is not a streak and not a parent reward.
 */
object PlayRules {
    const val BOARD_SIZE = 8
    const val FIRST_TRY_PIECES = 3
    const val AFTER_HINT_PIECES = 1
    const val CELL_POINT = 1
    const val LINE_POINTS = 10
    const val COMBO_POINTS = 20

    const val LOCK_TEXT = "Bàn đầy rồi. Mình ôn nốt các câu còn lại nhé."
    const val CLEAR_TEXT = "Hàng biến mất!"
    const val PLACE_HINT = "Chạm một khối, rồi chạm ô trên bên trái của chỗ em muốn đặt."
    const val REJECT_TEXT = "Ô này chưa đặt được. Thử ô khác nhé."
    const val FIRST_TRY_TEXT = "Đúng rồi! Em được 3 khối."
    const val AFTER_HINT_TEXT = "Gần đúng! Em được 1 khối."

    fun piecesFor(outcome: CardOutcome): Int = when (outcome) {
        CardOutcome.FIRST_TRY -> FIRST_TRY_PIECES
        CardOutcome.AFTER_HINT -> AFTER_HINT_PIECES
        CardOutcome.SHOWN_ANSWER, CardOutcome.NOT_GRADED, CardOutcome.SKIPPED -> 0
    }

    fun awardText(outcome: CardOutcome): String = when (outcome) {
        CardOutcome.FIRST_TRY -> FIRST_TRY_TEXT
        CardOutcome.AFTER_HINT -> AFTER_HINT_TEXT
        CardOutcome.SHOWN_ANSWER, CardOutcome.NOT_GRADED, CardOutcome.SKIPPED -> ""
    }

    fun points(cellsPlaced: Int, lines: Int): Int {
        val combo = if (lines >= 2) COMBO_POINTS else 0
        return cellsPlaced * CELL_POINT + lines * LINE_POINTS + combo
    }

    fun scoreLine(score: Int) = "Điểm xếp hình: $score"
}
