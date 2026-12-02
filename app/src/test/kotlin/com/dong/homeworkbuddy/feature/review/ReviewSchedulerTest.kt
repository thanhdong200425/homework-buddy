package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.time.FixedAppClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ReviewSchedulerTest {
    private val today = LocalDate.of(2026, 11, 11)

    private fun card(
        id: String,
        box: Int = 1,
        dueDate: LocalDate? = null,
        lastResultCorrect: Boolean? = null,
        createdOrder: Long = 0,
    ) = ReviewCard(id, box, dueDate, lastResultCorrect, createdOrder)

    private fun ids(cards: List<ReviewCard>) = cards.map { it.id }

    @Test
    fun availableOrdersWrongThenNewThenOtherDue() {
        val cards = listOf(
            card("other-2-days", box = 2, dueDate = today.minusDays(2), lastResultCorrect = true, createdOrder = 1),
            card("new-5", createdOrder = 5),
            card("wrong-today", dueDate = today, lastResultCorrect = false, createdOrder = 3),
            card("new-2", createdOrder = 2),
            card("other-5-days", box = 3, dueDate = today.minusDays(5), lastResultCorrect = true, createdOrder = 4),
            card("wrong-1-day", dueDate = today.minusDays(1), lastResultCorrect = false, createdOrder = 6),
        )

        val picked = ReviewScheduler.available(cards, today)

        assertEquals(
            listOf("wrong-1-day", "wrong-today", "new-2", "new-5", "other-5-days", "other-2-days"),
            ids(picked),
        )
    }

    @Test
    fun availableSameDueDateUsesCreatedOrder() {
        val cards = listOf(
            card("b", dueDate = today, lastResultCorrect = true, createdOrder = 2),
            card("a", dueDate = today, lastResultCorrect = true, createdOrder = 1),
        )

        assertEquals(listOf("a", "b"), ids(ReviewScheduler.available(cards, today)))
    }

    @Test
    fun availableBreaksEqualCreatedOrderTiesById() {
        val cards = listOf(
            card("new-b"),
            card("new-a"),
            card("due-b", dueDate = today),
            card("due-a", dueDate = today),
        )

        assertEquals(listOf("new-a", "new-b", "due-a", "due-b"), ids(ReviewScheduler.available(cards, today)))
    }

    @Test
    fun availableSkipsFutureCards() {
        val cards = listOf(
            card("wrong-tomorrow", dueDate = today.plusDays(1), lastResultCorrect = false),
            card("other-next-week", box = 3, dueDate = today.plusDays(7), lastResultCorrect = true),
            card("due-today", box = 2, dueDate = today, lastResultCorrect = true),
        )

        assertEquals(listOf("due-today"), ids(ReviewScheduler.available(cards, today)))
    }

    @Test
    fun availableEmptyListIsEmpty() {
        assertTrue(ReviewScheduler.available(emptyList(), today).isEmpty())
    }

    @Test
    fun availableUsesVietnamToday() {
        // 17:30 UTC on Nov 11 is already Nov 12 in Vietnam, so a card due Nov 12 is due now.
        val clock = FixedAppClock(Instant.parse("2026-11-11T17:30:00Z"))
        val cards = listOf(card("due-nov-12", dueDate = LocalDate.of(2026, 11, 12), lastResultCorrect = true))

        assertEquals(listOf("due-nov-12"), ids(ReviewScheduler.available(cards, clock.today())))
    }

    @Test
    fun nextCorrectMovesBoxUpWithIntervals() {
        val start = card("q", box = 1, dueDate = null, createdOrder = 7)

        val second = ReviewScheduler.next(start, correct = true, today = today)
        assertEquals(ReviewCard("q", 2, today.plusDays(3), true, 7), second)

        val third = ReviewScheduler.next(second, correct = true, today = today)
        assertEquals(ReviewCard("q", 3, today.plusDays(7), true, 7), third)
    }

    @Test
    fun theFinalReviewRetiresTheCardOnEitherResult() {
        val card = card("q", box = 3, dueDate = today, lastResultCorrect = true)

        for (correct in listOf(true, false)) {
            val next = ReviewScheduler.next(card, correct = correct, today = today)
            assertEquals(card.copy(retired = true, lastResultCorrect = correct), next)
            assertTrue(ReviewScheduler.available(listOf(next), today.plusDays(30)).isEmpty())
        }
    }

    @Test
    fun nextWrongResetsToBoxOneDueTomorrow() {
        for (box in 1..2) {
            val card = card("q", box = box, dueDate = today, lastResultCorrect = true, createdOrder = 4)

            val next = ReviewScheduler.next(card, correct = false, today = today)

            assertEquals(ReviewCard("q", 1, today.plusDays(1), false, 4), next)
        }
    }

    @Test
    fun nextWrongCardIsAvailableFirstTomorrow() {
        val wrong = ReviewScheduler.next(card("wrong", box = 2, dueDate = today), correct = false, today = today)
        val newCard = card("new", createdOrder = 1)
        val tomorrow = today.plusDays(1)

        assertEquals(listOf("new"), ids(ReviewScheduler.available(listOf(wrong, newCard), today)))
        assertEquals(listOf("wrong", "new"), ids(ReviewScheduler.available(listOf(newCard, wrong), tomorrow)))
    }

    @Test
    fun nextDueDateCrossesYearEnd() {
        val card = card("q", box = 2, dueDate = LocalDate.of(2026, 12, 29), lastResultCorrect = true)

        val next = ReviewScheduler.next(card, correct = true, today = LocalDate.of(2026, 12, 29))

        assertEquals(LocalDate.of(2027, 1, 5), next.dueDate)
    }

    @Test
    fun intervalsAreOneThreeSevenDays() {
        assertEquals(mapOf(1 to 1L, 2 to 3L, 3 to 7L), ReviewScheduler.INTERVAL_DAYS)
    }
}
