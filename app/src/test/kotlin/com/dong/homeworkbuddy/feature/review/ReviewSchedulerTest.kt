package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.time.FixedAppClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    // ---------- next (server/CONTRACT.md §18.1) ----------

    @Test
    fun nextBoxOneAndTwoGoToTheNextBoxTomorrowOnAnyResult() {
        for (box in 1..2) {
            for (correct in listOf(true, false)) {
                val card = card("q", box = box, dueDate = today, lastResultCorrect = true, createdOrder = 7)

                val next = ReviewScheduler.next(card, correct = correct, today = today)

                val expected = card.copy(
                    box = box + 1,
                    dueDate = today.plusDays(1),
                    lastResultCorrect = correct,
                    everWrong = !correct,
                )
                assertEquals(expected, next)
            }
        }
    }

    @Test
    fun nextNewCardCorrectThreeDaysInARowRetires() {
        val first = ReviewScheduler.next(card("q", createdOrder = 7), correct = true, today = today)
        assertEquals(ReviewCard("q", 2, today.plusDays(1), true, 7), first)

        val second = ReviewScheduler.next(first, correct = true, today = today.plusDays(1))
        assertEquals(ReviewCard("q", 3, today.plusDays(2), true, 7), second)

        val third = ReviewScheduler.next(second, correct = true, today = today.plusDays(2))
        assertEquals(second.copy(retired = true), third)
        assertTrue(ReviewScheduler.available(listOf(third), today.plusDays(30)).isEmpty())
    }

    @Test
    fun nextBoxThreeWrongGoesToTheExtraBoxTomorrow() {
        val card = card("q", box = 3, dueDate = today, lastResultCorrect = true)

        val next = ReviewScheduler.next(card, correct = false, today = today)

        assertEquals(card.copy(box = 4, dueDate = today.plusDays(1), lastResultCorrect = false, everWrong = true), next)
        assertFalse(next.retired)
    }

    @Test
    fun nextExtraBoxRetiresOnAnyResult_andKeepsTheDueDate() {
        val card = card("q", box = 4, dueDate = today, lastResultCorrect = false).copy(everWrong = true)

        for (correct in listOf(true, false)) {
            val next = ReviewScheduler.next(card, correct = correct, today = today)

            assertEquals(card.copy(retired = true, lastResultCorrect = correct), next)
        }
    }

    @Test
    fun nextEverWrongStaysTrueAfterACorrectAnswer() {
        val card = card("q", box = 2, dueDate = today, lastResultCorrect = false).copy(everWrong = true)

        assertTrue(ReviewScheduler.next(card, correct = true, today = today).everWrong)
        assertTrue(ReviewScheduler.next(card.copy(box = 3), correct = true, today = today).everWrong)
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
        val card = card("q", box = 2, dueDate = LocalDate.of(2026, 12, 31), lastResultCorrect = true)

        val next = ReviewScheduler.next(card, correct = true, today = LocalDate.of(2026, 12, 31))

        assertEquals(LocalDate.of(2027, 1, 1), next.dueDate)
    }

    // ---------- pickVariant ----------

    private fun variant(id: String, position: Int, itemId: String = "q") =
        ReviewVariant(id, itemId, position, "Hỏi $id", "Đáp $id", "Gợi ý $id", "Tiêu chí $id")

    private fun shownAt(variantId: String, minute: Long) =
        ShownVariant(variantId, Instant.parse("2026-11-01T00:00:00Z").plusSeconds(minute * 60))

    private val reviewed = card("q", box = 2, dueDate = today, lastResultCorrect = true)

    @Test
    fun pickVariantNeverReviewedShowsTheRoot() {
        val variants = listOf(variant("v1", 1))

        assertNull(ReviewScheduler.pickVariant(card("q"), variants, emptyList()))
    }

    @Test
    fun pickVariantUnseenFirst_lowestPositionFirst() {
        val variants = listOf(variant("v3", 3), variant("v1", 1), variant("v2", 2))

        assertEquals("v1", ReviewScheduler.pickVariant(reviewed, variants, emptyList())?.id)
        assertEquals("v2", ReviewScheduler.pickVariant(reviewed, variants, listOf(shownAt("v1", 1)))?.id)
        // v3 was shown, v2 was not: an unseen one wins over a lower position.
        assertEquals(
            "v2",
            ReviewScheduler.pickVariant(reviewed, variants, listOf(shownAt("v1", 1), shownAt("v3", 2)))?.id,
        )
    }

    @Test
    fun pickVariantAllShown_takesTheOldestThatIsNotTheLastShown() {
        val variants = listOf(variant("v1", 1), variant("v2", 2), variant("v3", 3))
        // v2 at minute 1, v1 at 2 and 5 (two tries), v3 at 3.
        val shown = listOf(shownAt("v2", 1), shownAt("v1", 2), shownAt("v3", 3), shownAt("v1", 5))

        assertEquals("v2", ReviewScheduler.pickVariant(reviewed, variants, shown)?.id)

        // Two variants: never the last shown one, so it changes every time.
        val two = listOf(variant("v1", 1), variant("v2", 2))
        assertEquals(
            "v2",
            ReviewScheduler.pickVariant(reviewed, two, listOf(shownAt("v2", 1), shownAt("v1", 2)))?.id,
        )
        assertEquals(
            "v1",
            ReviewScheduler.pickVariant(reviewed, two, listOf(shownAt("v1", 1), shownAt("v2", 2)))?.id,
        )
    }

    @Test
    fun pickVariantSingleVariantShownLastIsUsedAgain() {
        val variants = listOf(variant("v1", 1))

        assertEquals("v1", ReviewScheduler.pickVariant(reviewed, variants, listOf(shownAt("v1", 1)))?.id)
    }

    @Test
    fun pickVariantNoReadyVariantShowsTheRoot_andIgnoresGoneVariants() {
        assertNull(ReviewScheduler.pickVariant(reviewed, emptyList(), listOf(shownAt("old", 1))))
        // "old" is not READY any more: v1 counts as never shown.
        assertEquals(
            "v1",
            ReviewScheduler.pickVariant(reviewed, listOf(variant("v1", 1)), listOf(shownAt("old", 1)))?.id,
        )
    }

    // ---------- bonusCards ----------

    /** A retired card that was wrong once: a bonus candidate by default. */
    private fun retired(
        id: String,
        dueDate: LocalDate? = today.minusDays(2),
        createdOrder: Long = 0,
        everWrong: Boolean = true,
        bonusDate: LocalDate? = null,
        retiredByParent: Boolean = false,
    ) = ReviewCard(
        id = id,
        box = 3,
        dueDate = dueDate,
        lastResultCorrect = false,
        createdOrder = createdOrder,
        retired = true,
        everWrong = everWrong,
        bonusDate = bonusDate,
        retiredByParent = retiredByParent,
    )

    @Test
    fun bonusSlotsCountDueCardsAndItemsAnsweredToday() {
        assertEquals(2, ReviewScheduler.bonusSlots(dueCount = 2, answeredToday = 1))
        assertEquals(5, ReviewScheduler.bonusSlots(dueCount = 0, answeredToday = 0))
        assertEquals(0, ReviewScheduler.bonusSlots(dueCount = 4, answeredToday = 3))
        assertEquals(0, ReviewScheduler.bonusSlots(dueCount = 7, answeredToday = 0))
    }

    @Test
    fun bonusCardsKeepOnlyCandidates() {
        val cards = listOf(
            retired("ok"),
            retired("by-parent", retiredByParent = true),
            retired("never-wrong", everWrong = false),
            retired("had-bonus", bonusDate = today.minusDays(1)),
            retired("too-old", dueDate = today.minusDays(15)),
            retired("exactly-14", dueDate = today.minusDays(14)),
            retired("no-due-date", dueDate = null),
            retired("no-variant"),
            card("active", box = 2, dueDate = today.minusDays(2), lastResultCorrect = false).copy(everWrong = true),
        )
        val hasVariant = cards.map { it.id }.toSet() - "no-variant"

        val picked = ReviewScheduler.bonusCards(cards, hasVariant, today, slots = 5)

        assertEquals(listOf("exactly-14", "ok"), ids(picked))
    }

    @Test
    fun bonusCardsOrderByDueDateThenCreatedOrderThenId_andTakeTheSlots() {
        val cards = listOf(
            retired("c", dueDate = today.minusDays(1), createdOrder = 1),
            retired("b2", dueDate = today.minusDays(3), createdOrder = 5),
            retired("b1", dueDate = today.minusDays(3), createdOrder = 5),
            retired("a", dueDate = today.minusDays(3), createdOrder = 2),
            retired("d", dueDate = today.minusDays(5), createdOrder = 9),
        )
        val hasVariant = cards.map { it.id }.toSet()

        assertEquals(listOf("d", "a", "b1", "b2", "c"), ids(ReviewScheduler.bonusCards(cards, hasVariant, today, 5)))
        assertEquals(listOf("d", "a"), ids(ReviewScheduler.bonusCards(cards, hasVariant, today, 2)))
        assertTrue(ReviewScheduler.bonusCards(cards, hasVariant, today, 0).isEmpty())
    }

    @Test
    fun bonusCardsSkipAnItemAnsweredToday() {
        // Retired today (its last answer was today), with a variant: not a bonus card the same day.
        val cards = listOf(retired("retired-today", dueDate = today), retired("older"))
        val hasVariant = setOf("retired-today", "older")

        val picked = ReviewScheduler.bonusCards(
            cards,
            hasVariant,
            today,
            slots = 5,
            answeredToday = setOf("retired-today"),
        )

        assertEquals(listOf("older"), ids(picked))
    }

    // ---------- selectReview ----------

    private fun entryOf(card: ReviewCard, skipNext: Boolean = false) = ReviewEntry(
        item = ReviewItem(
            id = card.id,
            lessonId = "l1",
            profileId = "p1",
            question = "Hỏi ${card.id}",
            answer = "Đáp",
            hint = "",
            criteria = "",
            sourceQuote = "",
            origin = ReviewOrigin.BOOK,
            box = card.box,
            dueDate = card.dueDate,
            lastResultCorrect = card.lastResultCorrect,
            createdOrder = card.createdOrder,
            similarOf = null,
            retired = card.retired,
            skipNext = skipNext,
            everWrong = card.everWrong,
            bonusDate = card.bonusDate,
            retiredByParent = card.retiredByParent,
        ),
        lessonTitle = "Bài",
        subject = Subject.TOAN,
        lessonText = "",
    )

    @Test
    fun selectReview_twoDueAndOneAnsweredToday_givesTwoBonusSlots_afterTheDueCards() {
        val due1 = card("due1", box = 2, dueDate = today, lastResultCorrect = true, createdOrder = 1)
        val due2 = card("due2", box = 2, dueDate = today, lastResultCorrect = true, createdOrder = 2)
        val bonus = listOf(
            retired("r1", dueDate = today.minusDays(4)),
            retired("r2", dueDate = today.minusDays(3)),
            retired("r3", dueDate = today.minusDays(2)),
        )
        val entries = (listOf(due1, due2) + bonus).map { entryOf(it) }
        val variants = (listOf("due1") + bonus.map { it.id }).associateWith { listOf(variant("v-$it", 1, it)) }

        val selection = selectReview(ReviewPool(entries, variants, answeredToday = setOf("done-today")), today)

        assertEquals(ReviewAvailability(count = 4), selection.availability)
        assertEquals(listOf("due1", "due2", "r1", "r2"), selection.entries.map { it.item.id })
        assertEquals(listOf(false, false, true, true), selection.entries.map { it.bonus })
        // Every reviewed card with a READY variant shows it; due2 has none, so it shows the root.
        assertEquals(listOf("v-due1", null, "v-r1", "v-r2"), selection.entries.map { it.variant?.id })
    }

    @Test
    fun selectReview_itemRetiredTodayWithAnAttemptTodayIsNotABonusCard() {
        val entries = listOf(entryOf(retired("r-today", dueDate = today)), entryOf(retired("r-old")))
        val variants = listOf("r-today", "r-old").associateWith { listOf(variant("v-$it", 1, it)) }

        val selection = selectReview(ReviewPool(entries, variants, answeredToday = setOf("r-today")), today)

        // 5 − 0 due − 1 answered = 4 slots, but only r-old is a candidate.
        assertEquals(ReviewAvailability(count = 1), selection.availability)
        assertEquals(listOf("r-old"), selection.entries.map { it.item.id })
    }

    @Test
    fun selectReview_skippedDueCardsLeaveRoomForBonusCards() {
        val skipped = card("skipped", box = 2, dueDate = today, lastResultCorrect = true)
        val entries = listOf(entryOf(skipped, skipNext = true), entryOf(retired("r1")))
        val variants = mapOf("r1" to listOf(variant("v1", 1, "r1")))

        val selection = selectReview(ReviewPool(entries, variants), today)

        assertEquals(ReviewAvailability(count = 1, allSkipped = false), selection.availability)
        assertEquals(listOf("r1"), selection.entries.map { it.item.id })
        assertTrue(selection.hasSkips)
    }

    @Test
    fun selectReview_fiveDueCardsLeaveNoBonus_andNoVariantsMeansNoBonus() {
        val due = (1..5).map { card("d$it", dueDate = today, lastResultCorrect = true, createdOrder = it.toLong()) }
        val variants = mapOf("r1" to listOf(variant("v1", 1, "r1")))
        val full = selectReview(ReviewPool((due + retired("r1")).map { entryOf(it) }, variants), today)
        assertEquals(5, full.availability.count)
        assertTrue(full.entries.none { it.bonus })

        val noVariant = selectReview(ReviewPool(listOf(entryOf(retired("r1")))), today)
        assertEquals(ReviewAvailability(count = 0), noVariant.availability)
        assertTrue(noVariant.entries.isEmpty())
    }

    // ---------- Easy cards first (§19) ----------

    private fun englishOf(card: ReviewCard, question: String, answer: String): ReviewEntry {
        val base = entryOf(card)
        return base.copy(item = base.item.copy(question = question, answer = answer), subject = Subject.TIENG_ANH)
    }

    @Test
    fun selectReview_sortsEnglishDueCardsEasyFirst() {
        // available() order: new cards by created order: s4, w3, m2, c1.
        val entries = listOf(
            englishOf(card("s4", createdOrder = 1), "Sắp xếp: {en:time / it / What / is}", "What time is it"),
            englishOf(card("w3", createdOrder = 2), "\"Thứ Hai\" tiếng Anh là từ gì?", "Monday"),
            englishOf(card("m2", createdOrder = 3), "{en:Monday} nghĩa là gì?", "thứ Hai"),
            englishOf(card("c1", createdOrder = 4), "{chon:Monday|Sunday} Em nghe được từ nào?", "Monday"),
        )

        val selection = selectReview(ReviewPool(entries), today)

        assertEquals(listOf("c1", "m2", "w3", "s4"), selection.entries.map { it.item.id })
        assertEquals(ReviewAvailability(count = 4), selection.availability)
    }

    @Test
    fun selectReview_sameLevelAndOtherSubjectsKeepTheirOrder() {
        val entries = listOf(
            entryOf(card("math-1", createdOrder = 1)),
            englishOf(card("en-word-a", createdOrder = 2), "Viết: {nghe:cat}", "cat"),
            entryOf(card("math-2", createdOrder = 3)),
            englishOf(card("en-word-b", createdOrder = 4), "Viết: {nghe:dog}", "dog"),
        )

        val selection = selectReview(ReviewPool(entries), today)

        // Math has level 0, so it stays first, in its own order. Equal English levels keep their order.
        assertEquals(listOf("math-1", "math-2", "en-word-a", "en-word-b"), selection.entries.map { it.item.id })
    }

    @Test
    fun selectReview_sortingDoesNotChangeWhichCardsArePicked() {
        // 6 due English cards: the 6th one (the easiest) must not move into the session.
        val sentences = (1..5).map {
            englishOf(card("s$it", createdOrder = it.toLong()), "Sắp xếp câu $it", "What time is it")
        }
        val choice = englishOf(card("c6", createdOrder = 6), "{chon:on|in}", "on")

        val selection = selectReview(ReviewPool(sentences + choice), today)

        assertEquals(listOf("s1", "s2", "s3", "s4", "s5"), selection.entries.map { it.item.id })
        assertEquals(6, selection.availability.count)
    }

    @Test
    fun selectReview_bonusCardsStayAfterTheSortedDueCards() {
        val sentenceCard = card("en-sentence", box = 2, dueDate = today, lastResultCorrect = true)
        val choiceCard = card("en-choice", box = 2, dueDate = today, lastResultCorrect = true, createdOrder = 1)
        val due = englishOf(sentenceCard, "Dịch câu", "I am fine thanks")
        val easy = englishOf(choiceCard, "{chon:a|b}", "a")
        val bonus = entryOf(retired("r1"))
        val variants = mapOf("r1" to listOf(variant("v1", 1, "r1")))

        val selection = selectReview(ReviewPool(listOf(due, easy, bonus), variants), today)

        assertEquals(listOf("en-choice", "en-sentence", "r1"), selection.entries.map { it.item.id })
        assertEquals(listOf(false, false, true), selection.entries.map { it.bonus })
    }
}
