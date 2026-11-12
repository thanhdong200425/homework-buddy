package com.dong.homeworkbuddy.core.time

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class AppClockTest {
    private val clock = FixedAppClock(Instant.parse("2026-11-11T00:00:00Z"))

    @Test
    fun zoneIsVietnam() {
        assertEquals(ZoneId.of("Asia/Ho_Chi_Minh"), AppClock.ZONE)
    }

    @Test
    fun oneSecondBeforeVietnamMidnightIsStillSameDay() {
        // 16:59:59 UTC = 23:59:59 in Vietnam (UTC+7).
        assertEquals(LocalDate.of(2026, 11, 11), clock.dateOf(Instant.parse("2026-11-11T16:59:59Z")))
    }

    @Test
    fun vietnamMidnightIsNextDay() {
        // 17:00:00 UTC = 00:00:00 the next day in Vietnam.
        assertEquals(LocalDate.of(2026, 11, 12), clock.dateOf(Instant.parse("2026-11-11T17:00:00Z")))
    }

    @Test
    fun fixedClockTodayFollowsInstant() {
        clock.instant = Instant.parse("2026-11-11T16:59:59Z")
        assertEquals(LocalDate.of(2026, 11, 11), clock.today())

        clock.instant = Instant.parse("2026-11-11T17:00:00Z")
        assertEquals(LocalDate.of(2026, 11, 12), clock.today())
    }

    @Test
    fun systemClockIgnoresZoneOfJavaClock() {
        // 18:00 UTC on Nov 11 is 13:00 Nov 11 in New York but 01:00 Nov 12 in Vietnam.
        val instant = Instant.parse("2026-11-11T18:00:00Z")
        val systemClock = SystemAppClock(Clock.fixed(instant, ZoneId.of("America/New_York")))

        assertEquals(instant, systemClock.now())
        assertEquals(LocalDate.of(2026, 11, 12), systemClock.today())
    }
}
