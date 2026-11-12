package com.dong.homeworkbuddy.feature.review

import java.time.LocalDate

/**
 * One review question in the Leitner system.
 *
 * - [box]: 1..3.
 * - [dueDate]: the first day (Vietnam time) to review it again. Null means a new card that was never reviewed.
 * - [lastResultCorrect]: null when never reviewed.
 * - [createdOrder]: a smaller number means an older card.
 */
data class ReviewCard(
    val id: String,
    val box: Int,
    val dueDate: LocalDate?,
    val lastResultCorrect: Boolean?,
    val createdOrder: Long,
)

/** Leitner schedule with 3 boxes: 1, 3 and 7 days. */
object ReviewScheduler {
    const val FIRST_BOX = 1
    const val LAST_BOX = 3

    /** Days until the next review, by box. */
    val INTERVAL_DAYS = mapOf(1 to 1L, 2 to 3L, 3 to 7L)

    /** A wrong answer comes back tomorrow. */
    private const val WRONG_RETRY_DAYS = 1L

    /**
     * Picks at most [max] cards for one session.
     *
     * Only due cards (dueDate <= today) and new cards (dueDate == null). Order:
     * 1. Due cards that were wrong last time, oldest dueDate first.
     * 2. New cards, oldest createdOrder first.
     * 3. Other due cards, oldest dueDate first.
     * Inside a group, equal dates are sorted by createdOrder, so the order is always the same.
     */
    fun pick(cards: List<ReviewCard>, today: LocalDate, max: Int = 5): List<ReviewCard> {
        val byDue = compareBy<ReviewCard>({ it.dueDate }, { it.createdOrder })
        val due = cards.filter { it.dueDate != null && !it.dueDate.isAfter(today) }
        val wrong = due.filter { it.lastResultCorrect == false }.sortedWith(byDue)
        val new = cards.filter { it.dueDate == null }.sortedBy { it.createdOrder }
        val other = due.filter { it.lastResultCorrect != false }.sortedWith(byDue)
        return (wrong + new + other).take(max.coerceAtLeast(0))
    }

    /**
     * Moves [card] after one answer.
     *
     * - Correct: one box up (at most [LAST_BOX]), due after the interval of the new box.
     * - Wrong: back to [FIRST_BOX], due tomorrow.
     */
    fun next(card: ReviewCard, correct: Boolean, today: LocalDate): ReviewCard {
        val box = if (correct) (card.box + 1).coerceIn(FIRST_BOX, LAST_BOX) else FIRST_BOX
        val days = if (correct) INTERVAL_DAYS.getValue(box) else WRONG_RETRY_DAYS
        return card.copy(box = box, dueDate = today.plusDays(days), lastResultCorrect = correct)
    }
}
