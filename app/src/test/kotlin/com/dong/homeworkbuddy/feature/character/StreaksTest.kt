package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.core.time.FixedAppClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

class StreaksTest {
    // November 2026: Mon 9, Wed 11, Sat 14, Mon 16.
    private fun nov(day: Int): LocalDate = LocalDate.of(2026, 11, day)

    private val mon9 = nov(9)
    private val tue10 = nov(10)
    private val wed11 = nov(11)
    private val thu12 = nov(12)
    private val fri13 = nov(13)
    private val sat14 = nov(14)
    private val mon16 = nov(16)

    /** [hour]:[minute] on [date] in Vietnam time. */
    private fun vn(date: LocalDate, hour: Int, minute: Int = 0): Instant =
        date.atTime(hour, minute).atZone(AppClock.ZONE).toInstant()

    /** The clock at 17:00 Vietnam time on [date]. */
    private fun clockOn(date: LocalDate) = FixedAppClock(vn(date, 17))

    // ---------- info ----------

    @Test
    fun emptyListIsZeroAndNotDoneToday() {
        val clock = clockOn(wed11)

        assertEquals(StreakInfo(days = 0, doneToday = false), Streaks.info(emptyList(), clock))
        assertNull(Streaks.celebration(emptyList(), clock))
    }

    @Test
    fun infoBeforeTodaysSessionKeepsYesterdaysStreak() {
        val times = listOf(vn(mon9, 16), vn(tue10, 16))

        assertEquals(StreakInfo(days = 2, doneToday = false), Streaks.info(times, clockOn(wed11)))
    }

    @Test
    fun infoAfterTodaysSessionAddsToday() {
        val times = listOf(vn(mon9, 16), vn(tue10, 16), vn(wed11, 15))

        assertEquals(StreakInfo(days = 3, doneToday = true), Streaks.info(times, clockOn(wed11)))
    }

    @Test
    fun infoOnAnEmptySaturdayKeepsFridaysStreak() {
        val times = listOf(vn(thu12, 16), vn(fri13, 16))

        assertEquals(StreakInfo(days = 2, doneToday = false), Streaks.info(times, clockOn(sat14)))
    }

    // ---------- celebration ----------

    @Test
    fun firstSessionTodayCelebratesWithTheStreakDays() {
        // Two sessions on Monday count as one day. The last one is the session just saved.
        val times = listOf(vn(mon9, 8), vn(mon9, 16), vn(tue10, 16), vn(wed11, 16, 30))

        assertEquals(StreakCelebration(days = 3, milestone = false), Streaks.celebration(times, clockOn(wed11)))
        // The contract allows any order.
        assertEquals(
            StreakCelebration(days = 3, milestone = false),
            Streaks.celebration(times.reversed(), clockOn(wed11)),
        )
    }

    @Test
    fun firstSessionEverIsDayOne() {
        val times = listOf(vn(wed11, 16))

        assertEquals(StreakCelebration(days = 1, milestone = false), Streaks.celebration(times, clockOn(wed11)))
    }

    @Test
    fun secondSessionTodayHasNoCelebration() {
        val clock = clockOn(wed11)
        val two = listOf(vn(tue10, 16), vn(wed11, 8), vn(wed11, 16))

        assertNull(Streaks.celebration(two, clock))
        assertNull(Streaks.celebration(two + vn(wed11, 16, 45), clock))
    }

    @Test
    fun weekendDaysAreSkipped() {
        // Thu and Fri done, Sat and Sun empty, Mon done now: the empty weekend adds 0 and does not break.
        val times = listOf(vn(thu12, 16), vn(fri13, 16), vn(mon16, 16))

        assertEquals(StreakCelebration(days = 3, milestone = false), Streaks.celebration(times, clockOn(mon16)))
    }

    @Test
    fun sessionOnSaturdayAddsOne() {
        val times = listOf(vn(fri13, 16), vn(sat14, 10))

        assertEquals(StreakCelebration(days = 2, milestone = false), Streaks.celebration(times, clockOn(sat14)))
    }

    @Test
    fun missedWeekdayStartsAgainAtOne() {
        // Tue is missed, so the Monday session does not count for Wednesday.
        val times = listOf(vn(mon9, 16), vn(wed11, 16))

        assertEquals(StreakCelebration(days = 1, milestone = false), Streaks.celebration(times, clockOn(wed11)))
    }

    @Test
    fun milestoneIsTrueOnlyAtTheMilestoneDays() {
        val today = wed11
        val milestones = mutableListOf<Int>()
        for (days in 1..101) {
            // One session on each of the last [days] weekdays, today included. Weekends are empty.
            val times = lastWeekdays(today, days).map { vn(it, 16) }

            val celebration = Streaks.celebration(times, clockOn(today))!!

            assertEquals(days, celebration.days)
            if (celebration.milestone) milestones += days
        }
        assertEquals(listOf(5, 10, 20, 30, 50, 100), milestones)
    }

    // ---------- Vietnam time ----------

    @Test
    fun sessionsAt2330And0030VietnamTimeAreTwoDates() {
        // 00:45 on Thu Nov 12 in Vietnam. In UTC it is still Wed Nov 11.
        val clock = FixedAppClock(Instant.parse("2026-11-11T17:45:00Z"))
        val times = listOf(
            Instant.parse("2026-11-11T16:30:00Z"), // 23:30 Wed Nov 11 in Vietnam
            Instant.parse("2026-11-11T17:30:00Z"), // 00:30 Thu Nov 12 in Vietnam: just saved
        )

        // The 00:30 session is the first one on Thursday. With UTC dates both would be on Nov 11.
        assertEquals(StreakCelebration(days = 2, milestone = false), Streaks.celebration(times, clock))
        assertEquals(StreakInfo(days = 2, doneToday = true), Streaks.info(times, clock))
    }

    @Test
    fun sessionsAt0030And2330VietnamTimeAreTheSameDate() {
        // 23:45 on Wed Nov 11 in Vietnam.
        val clock = FixedAppClock(Instant.parse("2026-11-11T16:45:00Z"))
        val times = listOf(
            Instant.parse("2026-11-10T17:30:00Z"), // 00:30 Wed Nov 11 in Vietnam (Nov 10 in UTC)
            Instant.parse("2026-11-11T16:30:00Z"), // 23:30 Wed Nov 11 in Vietnam: just saved
        )

        // The second session of the same Vietnam day. With UTC dates it would look like the first one.
        assertNull(Streaks.celebration(times, clock))
        assertEquals(StreakInfo(days = 1, doneToday = true), Streaks.info(times, clock))
    }

    /** The last [count] Monday-to-Friday dates up to [today] (today must be a weekday). */
    private fun lastWeekdays(today: LocalDate, count: Int): List<LocalDate> =
        generateSequence(today) { it.minusDays(1) }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .take(count)
            .toList()
}
