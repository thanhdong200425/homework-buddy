package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.core.time.FixedAppClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class StreakCalculatorTest {
    // November 2026: Mon 2, Mon 9, Mon 16, Mon 23.
    private fun nov(day: Int): LocalDate = LocalDate.of(2026, 11, day)

    private val mon9 = nov(9)
    private val tue10 = nov(10)
    private val wed11 = nov(11)
    private val thu12 = nov(12)
    private val fri13 = nov(13)
    private val sat14 = nov(14)
    private val sun15 = nov(15)
    private val mon16 = nov(16)
    private val tue17 = nov(17)

    @Test
    fun noDoneDaysIsZero() {
        assertEquals(0, StreakCalculator.current(emptySet(), wed11))
    }

    @Test
    fun todayDoneOnlyIsOne() {
        assertEquals(1, StreakCalculator.current(setOf(wed11), wed11))
    }

    @Test
    fun todayNotDoneYetDoesNotBreak() {
        // Mon, Tue, Wed done, today Thu not done yet.
        assertEquals(3, StreakCalculator.current(setOf(mon9, tue10, wed11), thu12))
    }

    @Test
    fun todayDoneAddsOne() {
        assertEquals(4, StreakCalculator.current(setOf(mon9, tue10, wed11, thu12), thu12))
    }

    @Test
    fun emptyWeekendThenMondayNotDoneYetKeepsStreak() {
        // Fri done, Sat and Sun not done, today Mon not done yet.
        assertEquals(1, StreakCalculator.current(setOf(fri13), mon16))
    }

    @Test
    fun missedFridayBreaksEvenWhenMondayIsDone() {
        // Thu done, Fri NOT done, today Mon done.
        assertEquals(1, StreakCalculator.current(setOf(thu12, mon16), mon16))
    }

    @Test
    fun emptyWeekendIsSkipped() {
        // Fri done, weekend not done, Mon done, today Tue done: the weekend adds 0 and does not break.
        assertEquals(3, StreakCalculator.current(setOf(fri13, mon16, tue17), tue17))
    }

    @Test
    fun doneWeekendDaysAddOne() {
        assertEquals(4, StreakCalculator.current(setOf(fri13, sat14, sun15, mon16), mon16))
    }

    @Test
    fun onlySaturdayDoneAddsOne() {
        assertEquals(3, StreakCalculator.current(setOf(fri13, sat14, mon16), mon16))
    }

    @Test
    fun todayIsWeekendAndNotDone() {
        // Today Sun not done, Sat not done, Fri done.
        assertEquals(1, StreakCalculator.current(setOf(fri13), sun15))
    }

    @Test
    fun weekdayGapBreaks() {
        // Mon done, Tue missed, Wed done, today Thu done.
        assertEquals(2, StreakCalculator.current(setOf(mon9, wed11, thu12), thu12))
    }

    @Test
    fun yesterdayMissedOnWeekdayIsZero() {
        // Mon done, Tue missed, today Wed not done yet.
        assertEquals(0, StreakCalculator.current(setOf(mon9), wed11))
    }

    @Test
    fun longStreakAcrossTwoWeekends() {
        // Every weekday from Mon Nov 2 to Wed Nov 18. Weekends empty.
        val weekdays = (2..18).map { nov(it) }.filter { it.dayOfWeek.value <= 5 }.toSet()
        assertEquals(13, StreakCalculator.current(weekdays, nov(18)))
    }

    @Test
    fun streakStopsAtEarliestDoneDay() {
        // Only weekend days before the streak. The walk must stop and not loop forever.
        assertEquals(2, StreakCalculator.current(setOf(sat14, sun15), mon16))
    }

    @Test
    fun doneDayAfterTodayIsNotCounted() {
        assertEquals(0, StreakCalculator.current(setOf(thu12), wed11))
    }

    @Test
    fun twoSessionsOnSameDayCountOnce() {
        val clock = FixedAppClock(Instant.parse("2026-11-11T10:00:00Z"))
        // 09:00 and 20:00 in Vietnam, both on Nov 11.
        val completedAt = listOf(Instant.parse("2026-11-11T02:00:00Z"), Instant.parse("2026-11-11T13:00:00Z"))

        val doneDays = StreakCalculator.doneDays(completedAt, clock)

        assertEquals(setOf(wed11), doneDays)
        assertEquals(1, StreakCalculator.current(doneDays, clock.today()))
    }

    @Test
    fun sessionsAt2330And0030VietnamTimeAreTwoDays() {
        val clock = FixedAppClock(Instant.parse("2026-11-12T10:00:00Z"))
        // 23:30 Nov 11 and 00:30 Nov 12 in Vietnam. Both are on Nov 11 in UTC.
        val completedAt = listOf(Instant.parse("2026-11-11T16:30:00Z"), Instant.parse("2026-11-11T17:30:00Z"))

        val doneDays = StreakCalculator.doneDays(completedAt, clock)

        assertEquals(setOf(wed11, thu12), doneDays)
        assertEquals(2, StreakCalculator.current(doneDays, clock.today()))
    }

    @Test
    fun noSessionsGiveNoDoneDays() {
        val clock = FixedAppClock(Instant.parse("2026-11-11T10:00:00Z"))
        assertEquals(emptySet<LocalDate>(), StreakCalculator.doneDays(emptyList(), clock))
    }
}
