package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.text.englishLevel
import java.time.Instant
import java.time.LocalDate

/**
 * One review item (the "root") in the schedule of server/CONTRACT.md §18.
 *
 * - [box]: which review this is, 1..4. Old cards from before §18 can still have 1..3.
 * - [dueDate]: the first day (Vietnam time) to review it again. Null means a new card that was never reviewed.
 * - [lastResultCorrect]: null when never reviewed.
 * - [createdOrder]: a smaller number means an older card.
 * - [everWrong]: true after any answer that was not FIRST_TRY.
 * - [bonusDate]: the day it was a bonus card. Null = never.
 * - [retiredByParent]: the parent retired it on the web. Never a bonus card.
 */
data class ReviewCard(
    val id: String,
    val box: Int,
    val dueDate: LocalDate?,
    val lastResultCorrect: Boolean?,
    val createdOrder: Long,
    val retired: Boolean = false,
    val everWrong: Boolean = false,
    val bonusDate: LocalDate? = null,
    val retiredByParent: Boolean = false,
)

/** A variant was shown at [at]: one review_attempts row with this variantId. */
data class ShownVariant(val variantId: String, val at: Instant)

/** 3 reviews on 3 different days, then retire. A wrong 3rd review adds 1 more day (server/CONTRACT.md §18.1). */
object ReviewScheduler {
    const val FIRST_BOX = 1

    /** The normal last review: correct here retires the card. */
    const val LAST_BOX = 3

    /** The extra day after a wrong 3rd review: any result here retires the card. */
    const val EXTRA_BOX = 4

    /** A bonus card must have its last due date at most this many days ago. */
    const val BONUS_MAX_AGE_DAYS = 14L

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
     * Moves [card] after one final answer. [correct] is true only for FIRST_TRY.
     *
     * - Box 1, 2: any result → next box, due tomorrow. A wrong answer does not reset the card.
     * - Box 3: correct → retire. Wrong → box 4, due tomorrow.
     * - Box 4: any result → retire.
     * - A retired card keeps its due date and its answer history.
     * - Every result sets everWrong = everWrong OR !correct.
     */
    fun next(card: ReviewCard, correct: Boolean, today: LocalDate): ReviewCard {
        val everWrong = card.everWrong || !correct
        val retire = card.box >= EXTRA_BOX || (card.box >= LAST_BOX && correct)
        if (retire) return card.copy(lastResultCorrect = correct, retired = true, everWrong = everWrong)
        return card.copy(
            box = card.box + 1,
            dueDate = today.plusDays(1),
            lastResultCorrect = correct,
            everWrong = everWrong,
        )
    }

    /**
     * The variant to show for [card], or null for the root question.
     *
     * - Never reviewed (dueDate null) → the root.
     * - First the variants never shown, lowest position first.
     * - Then the one shown longest ago that is not the last shown one.
     * - Only one variant and it was the last shown → that one.
     * - No variant → the root.
     *
     * [variants]: the READY variants of this item. [shown]: the attempts of this item with a variant.
     * Variants in [shown] that are not READY any more are ignored.
     */
    fun pickVariant(card: ReviewCard, variants: List<ReviewVariant>, shown: List<ShownVariant>): ReviewVariant? {
        if (card.dueDate == null) return null
        val ready = variants.sortedWith(compareBy(ReviewVariant::position, ReviewVariant::id))
        if (ready.isEmpty()) return null
        val lastShownAt = shown.groupBy { it.variantId }.mapValues { (_, list) -> list.maxOf { it.at } }
        ready.firstOrNull { it.id !in lastShownAt }?.let { return it }
        // Every variant was shown at least once. ready.size >= 1, so maxBy finds one.
        val byTime = compareBy<ReviewVariant> { lastShownAt.getValue(it.id) }
            .thenBy { it.position }
            .thenBy { it.id }
        val last = ready.maxWith(byTime)
        return ready.filter { it.id != last.id }.minWithOrNull(byTime) ?: last
    }

    /** Free places for bonus cards: max(0, 5 − due cards − items answered today). */
    fun bonusSlots(dueCount: Int, answeredToday: Int): Int =
        (ReviewLimits.MAX_CARDS - dueCount - answeredToday).coerceAtLeast(0)

    /**
     * Retired cards to fill a short day (server/CONTRACT.md §18.1), at most [slots].
     *
     * A candidate is retired, not retired by the parent, was wrong at least once, was never a bonus card,
     * has a due date not older than 14 days, has at least one READY variant ([hasVariant]), and has no
     * attempt today ([answeredToday]). Why the last rule: a card that retired today must not come back
     * the same day as a bonus card (decided on 2026-12-02, CONTRACT.md §18.1).
     * Order: due date, created order, id.
     */
    fun bonusCards(
        cards: List<ReviewCard>,
        hasVariant: Set<String>,
        today: LocalDate,
        slots: Int,
        answeredToday: Set<String> = emptySet(),
    ): List<ReviewCard> {
        if (slots <= 0) return emptyList()
        val oldest = today.minusDays(BONUS_MAX_AGE_DAYS)
        return cards
            .filter { card ->
                card.retired && !card.retiredByParent && card.everWrong && card.bonusDate == null &&
                    card.dueDate != null && !card.dueDate.isBefore(oldest) && card.id in hasVariant &&
                    card.id !in answeredToday
            }
            .sortedWith(compareBy(ReviewCard::dueDate, ReviewCard::createdOrder, ReviewCard::id))
            .take(slots)
    }
}

/**
 * The cards of one opening: due cards (after pending skips) first, then bonus cards, at most
 * [ReviewLimits.MAX_CARDS]. Each card gets its variant here, so it stays fixed for the session.
 * The due cards of the session are sorted easy → hard by English level (§19).
 */
internal fun selectReview(pool: ReviewPool, today: LocalDate): ReviewSelection {
    val entries = pool.entries
    val cards = entries.map { it.item.toCard() }
    val due = ReviewScheduler.available(cards, today)
    val skips = entries.filter { it.item.skipNext && !it.item.retired }.map { it.item.id }.toSet()
    val available = due.filterNot { it.id in skips }
    val hasVariant = pool.variants.filterValues { it.isNotEmpty() }.keys
    val slots = ReviewScheduler.bonusSlots(available.size, pool.answeredToday.size)
    val bonus = ReviewScheduler.bonusCards(cards, hasVariant, today, slots, pool.answeredToday)
    val byId = entries.associateBy { it.item.id }

    fun entryOf(card: ReviewCard, isBonus: Boolean): ReviewEntry {
        val variant = ReviewScheduler.pickVariant(
            card,
            pool.variants[card.id].orEmpty(),
            pool.shown[card.id].orEmpty(),
        )
        return byId.getValue(card.id).copy(variant = variant, bonus = isBonus)
    }

    // Which cards are picked does not change. Only the due cards that fit in the session are sorted:
    // easy English cards first (§19), so the first card is a win. sortedBy is stable, so other subjects
    // (level 0) keep their order. Bonus cards stay after the due cards.
    val dueEntries = available.take(ReviewLimits.MAX_CARDS).map { entryOf(it, isBonus = false) }
    val ordered = dueEntries.sortedBy(::easyFirstLevel)
    val picked = ordered + bonus.map { entryOf(it, isBonus = true) }
    return ReviewSelection(
        availability = ReviewAvailability(
            count = available.size + bonus.size,
            // Bonus cards can still fill the opening when the parent skipped every due card.
            allSkipped = due.isNotEmpty() && available.isEmpty() && bonus.isEmpty(),
        ),
        entries = picked.take(ReviewLimits.MAX_CARDS),
        hasSkips = skips.isNotEmpty(),
    )
}

/** The English level of the shown question (1 = easiest), or 0 for other subjects. */
private fun easyFirstLevel(entry: ReviewEntry): Int =
    if (entry.subject == Subject.TIENG_ANH) englishLevel(entry.shown.question, entry.shown.answer) else 0

internal data class ReviewSelection(
    val availability: ReviewAvailability,
    val entries: List<ReviewEntry>,
    val hasSkips: Boolean,
)
