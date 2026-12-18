package com.dong.homeworkbuddy.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HolidayTest {
    @Test
    fun newYearIs31DecThrough2Jan() {
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2026, 12, 30)))
        assertEquals(Holiday.NEW_YEAR, holidayOn(LocalDate.of(2026, 12, 31)))
        assertEquals(Holiday.NEW_YEAR, holidayOn(LocalDate.of(2027, 1, 1)))
        assertEquals(Holiday.NEW_YEAR, holidayOn(LocalDate.of(2027, 1, 2)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 1, 3)))
    }

    @Test
    fun christmasIs18DecThrough26Dec() {
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2026, 12, 17)))
        assertEquals(Holiday.CHRISTMAS, holidayOn(LocalDate.of(2026, 12, 18)))
        assertEquals(Holiday.CHRISTMAS, holidayOn(LocalDate.of(2026, 12, 25)))
        assertEquals(Holiday.CHRISTMAS, holidayOn(LocalDate.of(2026, 12, 26)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2026, 12, 27)))
    }

    @Test
    fun childrensDayIs28MayThrough2June() {
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 5, 27)))
        assertEquals(Holiday.CHILDRENS_DAY, holidayOn(LocalDate.of(2027, 5, 28)))
        assertEquals(Holiday.CHILDRENS_DAY, holidayOn(LocalDate.of(2027, 6, 1)))
        assertEquals(Holiday.CHILDRENS_DAY, holidayOn(LocalDate.of(2027, 6, 2)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 6, 3)))
    }

    @Test
    fun tet2027RunsFrom30JanThrough8Feb() {
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 1, 29)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2027, 1, 30)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2027, 2, 6)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2027, 2, 8)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 2, 9)))
    }

    @Test
    fun tetUsesTheVietnameseDateWhenChinaDiffers() {
        // 2030: Vietnam 2 Feb, China 3 Feb. The window starts 7 days before 2 Feb.
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2030, 1, 25)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2030, 1, 26)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2030, 2, 2)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2030, 2, 4)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2030, 2, 5)))
    }

    @Test
    fun trungThu2027RunsFrom12SepThrough15Sep() {
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 9, 11)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2027, 9, 12)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2027, 9, 15)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2027, 9, 16)))
    }

    @Test
    fun newYearStaysClearOfTheEarliestTetWindow() {
        // Tết 2031 is 23 Jan, so its sky starts on 16 Jan. New Year has already ended.
        assertEquals(Holiday.NEW_YEAR, holidayOn(LocalDate.of(2031, 1, 2)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2031, 1, 3)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2031, 1, 16)))
    }

    @Test
    fun lockedLunarDays() {
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2026, 2, 17)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2028, 1, 26)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2029, 2, 13)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2034, 2, 19)))
        assertEquals(Holiday.TET, holidayOn(LocalDate.of(2036, 1, 28)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2026, 9, 25)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2028, 10, 3)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2029, 9, 22)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2032, 9, 19)))
        assertEquals(Holiday.MID_AUTUMN, holidayOn(LocalDate.of(2036, 10, 4)))
    }

    @Test
    fun solarHolidaysContinueAfterTheLunarTable() {
        assertEquals(Holiday.NEW_YEAR, holidayOn(LocalDate.of(2037, 1, 1)))
        assertEquals(Holiday.CHILDRENS_DAY, holidayOn(LocalDate.of(2037, 6, 1)))
        assertEquals(Holiday.CHRISTMAS, holidayOn(LocalDate.of(2037, 12, 25)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2037, 2, 6)))
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2037, 9, 15)))
    }

    @Test
    fun anOrdinarySchoolDayHasNoHoliday() {
        assertEquals(Holiday.NONE, holidayOn(LocalDate.of(2026, 11, 12)))
    }

    @Test
    fun noDateFrom2026Through2036MatchesTwoHolidays() {
        var day = LocalDate.of(2026, 1, 1)
        val end = LocalDate.of(2036, 12, 31)
        while (!day.isAfter(end)) {
            val matches = windowsMatching(day)
            assertTrue("$day matched $matches", matches.size <= 1)
            if (matches.isEmpty()) {
                assertEquals(Holiday.NONE, holidayOn(day))
            } else {
                assertNotEquals(Holiday.NONE, holidayOn(day))
            }
            day = day.plusDays(1)
        }
    }
}

/** The same windows as [holidayOn], written out so this test can count overlaps. */
private fun windowsMatching(day: LocalDate): List<Holiday> = buildList {
    val newYear = (day.monthValue == 12 && day.dayOfMonth == 31) || (day.monthValue == 1 && day.dayOfMonth <= 2)
    val christmas = day.monthValue == 12 && day.dayOfMonth in 18..26
    val childrensDay = (day.monthValue == 5 && day.dayOfMonth >= 28) || (day.monthValue == 6 && day.dayOfMonth <= 2)
    if (newYear) add(Holiday.NEW_YEAR)
    if (christmas) add(Holiday.CHRISTMAS)
    if (childrensDay) add(Holiday.CHILDRENS_DAY)
    TET_DAYS[day.year]?.let { mung1 ->
        if (!day.isBefore(mung1.minusDays(7)) && !day.isAfter(mung1.plusDays(2))) add(Holiday.TET)
    }
    TRUNG_THU_DAYS[day.year]?.let { fullMoon ->
        if (!day.isBefore(fullMoon.minusDays(3)) && !day.isAfter(fullMoon)) add(Holiday.MID_AUTUMN)
    }
}

private val TET_DAYS = listOf(
    LocalDate.of(2026, 2, 17),
    LocalDate.of(2027, 2, 6),
    LocalDate.of(2028, 1, 26),
    LocalDate.of(2029, 2, 13),
    LocalDate.of(2030, 2, 2),
    LocalDate.of(2031, 1, 23),
    LocalDate.of(2032, 2, 11),
    LocalDate.of(2033, 1, 31),
    LocalDate.of(2034, 2, 19),
    LocalDate.of(2035, 2, 8),
    LocalDate.of(2036, 1, 28),
).associateBy { it.year }

private val TRUNG_THU_DAYS = listOf(
    LocalDate.of(2026, 9, 25),
    LocalDate.of(2027, 9, 15),
    LocalDate.of(2028, 10, 3),
    LocalDate.of(2029, 9, 22),
    LocalDate.of(2030, 9, 12),
    LocalDate.of(2031, 10, 1),
    LocalDate.of(2032, 9, 19),
    LocalDate.of(2033, 9, 8),
    LocalDate.of(2034, 9, 26),
    LocalDate.of(2035, 9, 16),
    LocalDate.of(2036, 10, 4),
).associateBy { it.year }
