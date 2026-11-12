package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.core.time.AppClock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

/**
 * Computes the streak from finished sessions. The app never stores a streak counter.
 *
 * Rules, walking back day by day from today:
 * - Today not done yet: no break, start from yesterday (today is still in progress). Today done: +1.
 * - Monday to Friday not done: the streak ends there.
 * - Saturday or Sunday not done: skip it (no break, no +1). Saturday or Sunday done: +1.
 */
object StreakCalculator {
    /** doneDays: days (Vietnam time) with at least one finished check session or review session. */
    fun current(doneDays: Set<LocalDate>, today: LocalDate): Int {
        // Stop at the earliest done day. Every day before it is not done, so it cannot add to the streak.
        val earliest = doneDays.minOrNull() ?: return 0
        var streak = if (today in doneDays) 1 else 0
        var day = today.minusDays(1)
        while (!day.isBefore(earliest)) {
            when {
                day in doneDays -> streak++
                isWeekend(day) -> Unit
                else -> break
            }
            day = day.minusDays(1)
        }
        return streak
    }

    /** Turns the completedAt times of finished sessions into a set of Vietnam dates. */
    fun doneDays(completedAt: List<Instant>, clock: AppClock): Set<LocalDate> =
        completedAt.mapTo(HashSet()) { clock.dateOf(it) }

    private fun isWeekend(day: LocalDate): Boolean =
        day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
}
