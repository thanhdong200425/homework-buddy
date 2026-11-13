package com.dong.homeworkbuddy.feature.review

import java.time.LocalDate

/**
 * One review question in the Leitner system.
 *
 * - [box]: 1..3.
 * - [dueDate]: the first day (Vietnam time) to review it again. Null means a new card that was never reviewed.
 * - [lastResultCorrect]: null when never reviewed.
 * - [createdOrder]: a smaller number means an older card.
 * - [similarOf]: SIMILAR cards only, the id of the root card. Null for other cards.
 */
data class ReviewCard(
    val id: String,
    val box: Int,
    val dueDate: LocalDate?,
    val lastResultCorrect: Boolean?,
    val createdOrder: Long,
    val similarOf: String? = null,
) {
    /** A root card and its SIMILAR cards have the same group. A card without similar cards is its own group. */
    val group: String get() = similarOf ?: id
}

/** Leitner schedule with 3 boxes: 1, 3 and 7 days. */
object ReviewScheduler {
    const val FIRST_BOX = 1
    const val LAST_BOX = 3

    /** Days until the next review, by box. */
    val INTERVAL_DAYS = mapOf(1 to 1L, 2 to 3L, 3 to 7L)

    /** A wrong answer comes back tomorrow. */
    private const val WRONG_RETRY_DAYS = 1L

    /**
     * Picks at most [max] cards for one session: the first [max] cards of [available].
     *
     * [cards] must be all cards of the child (also the ones that are not due), so the group rule knows
     * the group of every card in [answeredToday].
     */
    fun pick(
        cards: List<ReviewCard>,
        today: LocalDate,
        max: Int = 5,
        answeredToday: Set<String> = emptySet(),
    ): List<ReviewCard> = available(cards, today, answeredToday).take(max.coerceAtLeast(0))

    /**
     * Every card that a session could show on [today], in session order. No max.
     * The "Ôn bài" count is its size, so the count and [pick] always agree.
     *
     * Only due cards (dueDate <= today) and new cards (dueDate == null). Order:
     * 1. Due cards that were wrong last time, oldest dueDate first.
     * 2. New cards, oldest createdOrder first.
     * 3. Other due cards, oldest dueDate first.
     * Inside each part, equal dates are sorted by createdOrder, so the order is always the same.
     *
     * Group rule (server/CONTRACT.md §16.1), group = [ReviewCard.group]:
     * - At most one card of a group: the first one in the order above.
     * - A card is left out when **another** card of its group (a different id) is in [answeredToday]
     *   (the item ids with a review answer today, Vietnam date).
     *   Why: the child must not get the same question with other numbers on the same day.
     * - A card without similar cards is a group of one, so it works as before. Its own answer today does
     *   not count: the Leitner schedule decides if it comes again.
     */
    fun available(
        cards: List<ReviewCard>,
        today: LocalDate,
        answeredToday: Set<String> = emptySet(),
    ): List<ReviewCard> {
        val byDue = compareBy<ReviewCard>({ it.dueDate }, { it.createdOrder })
        val due = cards.filter { it.dueDate != null && !it.dueDate.isAfter(today) }
        val wrong = due.filter { it.lastResultCorrect == false }.sortedWith(byDue)
        val new = cards.filter { it.dueDate == null }.sortedBy { it.createdOrder }
        val other = due.filter { it.lastResultCorrect != false }.sortedWith(byDue)
        // The answered ids of each group. Only cards in [cards] count: an unknown id has no group.
        val answeredByGroup = cards.filter { it.id in answeredToday }.groupBy({ it.group }, { it.id })
        val usedGroups = mutableSetOf<String>()
        return (wrong + new + other).filter { card ->
            val otherAnswered = answeredByGroup[card.group].orEmpty().any { it != card.id }
            // add() is false when the group already has a card in this session.
            !otherAnswered && usedGroups.add(card.group)
        }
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
