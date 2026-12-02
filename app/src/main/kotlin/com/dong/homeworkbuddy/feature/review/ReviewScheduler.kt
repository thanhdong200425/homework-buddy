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
    val retired: Boolean = false,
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
     * Every active new or due card in session order. Each card has its own schedule.
     *
     * 1. Due cards that were wrong last time, oldest due date first.
     * 2. New cards, oldest created order first.
     * 3. Other due cards, oldest due date first.
     * Equal due dates are sorted by created order. The id breaks ties so the web preview can match.
     */
    fun available(cards: List<ReviewCard>, today: LocalDate): List<ReviewCard> {
        val active = cards.filterNot { it.retired }
        val byDue = compareBy(ReviewCard::dueDate, ReviewCard::createdOrder, ReviewCard::id)
        val due = active.filter { it.dueDate != null && !it.dueDate.isAfter(today) }
        val wrong = due.filter { it.lastResultCorrect == false }.sortedWith(byDue)
        val new = active.filter { it.dueDate == null }.sortedWith(byDue)
        val other = due.filter { it.lastResultCorrect != false }.sortedWith(byDue)
        return wrong + new + other
    }

    /**
     * Moves [card] after one answer.
     *
     * Box 3 is the final review. Before then, a correct answer advances the card and a wrong answer
     * brings it back tomorrow. Retiring a card keeps its schedule and answer history available.
     */
    fun next(card: ReviewCard, correct: Boolean, today: LocalDate): ReviewCard {
        if (card.box >= LAST_BOX) return card.copy(lastResultCorrect = correct, retired = true)
        val box = if (correct) (card.box + 1).coerceIn(FIRST_BOX, LAST_BOX) else FIRST_BOX
        val days = if (correct) INTERVAL_DAYS.getValue(box) else WRONG_RETRY_DAYS
        return card.copy(box = box, dueDate = today.plusDays(days), lastResultCorrect = correct)
    }
}

internal fun selectReview(entries: List<ReviewEntry>, today: LocalDate): ReviewSelection {
    val due = ReviewScheduler.available(entries.map { it.item.toCard() }, today)
    val skips = entries.filter { it.item.skipNext && !it.item.retired }.map { it.item.id }.toSet()
    val available = due.filterNot { it.id in skips }
    val byId = entries.associateBy { it.item.id }
    return ReviewSelection(
        availability = ReviewAvailability(available.size, allSkipped = due.isNotEmpty() && available.isEmpty()),
        entries = available.take(ReviewLimits.MAX_CARDS).map { byId.getValue(it.id) },
        hasSkips = skips.isNotEmpty(),
    )
}

internal data class ReviewSelection(
    val availability: ReviewAvailability,
    val entries: List<ReviewEntry>,
    val hasSkips: Boolean,
)
