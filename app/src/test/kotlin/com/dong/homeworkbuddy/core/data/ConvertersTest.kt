package com.dong.homeworkbuddy.core.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ConvertersTest {
    private val converters = Converters()

    @Test
    fun instant_isSavedAsEpochMillis() {
        assertEquals(1_762_848_000_123L, converters.instantToEpochMillis(Instant.parse("2025-11-11T08:00:00.123Z")))
        assertEquals(0L, converters.instantToEpochMillis(Instant.EPOCH))
    }

    @Test
    fun epochMillis_isReadAsInstant() {
        assertEquals(Instant.parse("2025-11-11T08:00:00.123Z"), converters.epochMillisToInstant(1_762_848_000_123L))
    }

    @Test
    fun instant_roundTripsWithMillisOnly() {
        // The database keeps millis. Smaller parts of a second are dropped.
        val withNanos = Instant.parse("2026-11-11T08:00:00.123456789Z")

        val back = converters.epochMillisToInstant(converters.instantToEpochMillis(withNanos))

        assertEquals(Instant.parse("2026-11-11T08:00:00.123Z"), back)
    }

    @Test
    fun instant_beforeEpoch_roundTrips() {
        val before = Instant.parse("1969-12-31T23:59:59.500Z")

        assertEquals(before, converters.epochMillisToInstant(converters.instantToEpochMillis(before)))
    }

    @Test
    fun localDate_isSavedAsEpochDay() {
        assertEquals(0L, converters.localDateToEpochDay(LocalDate.of(1970, 1, 1)))
        assertEquals(20_768L, converters.localDateToEpochDay(LocalDate.of(2026, 11, 11)))
        assertEquals(LocalDate.of(2026, 11, 11), converters.epochDayToLocalDate(20_768L))
    }

    @Test
    fun localDate_laterDayIsALargerNumber() {
        // The due-date query compares the numbers (dueDate <= today), so the order must stay the same.
        val today = converters.localDateToEpochDay(LocalDate.of(2026, 12, 31))
        val tomorrow = converters.localDateToEpochDay(LocalDate.of(2027, 1, 1))

        assertEquals(today + 1, tomorrow)
    }
}
