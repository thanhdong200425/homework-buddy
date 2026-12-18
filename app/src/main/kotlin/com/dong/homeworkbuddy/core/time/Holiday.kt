package com.dong.homeworkbuddy.core.time

import java.time.LocalDate

/**
 * Which holiday the child sky uses today.
 *
 * - Dates are Vietnam dates from [AppClock], never the device zone.
 * - Solar holidays (New Year, 1/6, Christmas) repeat every year.
 * - Tết and Trung thu use the Vietnamese calendar (105°E), not the Chinese one.
 *   The table covers 2026–2036. Outside it, those two stay the everyday sky.
 * - The windows do not overlap. 27–30 Dec is the everyday sky, between Christmas and New Year.
 */
enum class Holiday {
    /** The everyday sky. */
    NONE,

    /** Tết Dương lịch: 31 Dec through 2 Jan. */
    NEW_YEAR,

    /** Tết Nguyên Đán: 7 days before mùng 1 through mùng 3. */
    TET,

    /** International Children's Day: 28 May through 2 June. */
    CHILDRENS_DAY,

    /** Trung thu: 3 days before 15/8 through that day. */
    MID_AUTUMN,

    /** Christmas: 18 Dec through 26 Dec. */
    CHRISTMAS,
}

/** The holiday whose window contains [date]. [Holiday.NONE] on an ordinary day. */
fun holidayOn(date: LocalDate): Holiday = when {
    date.isNewYear() -> Holiday.NEW_YEAR
    date.isChristmas() -> Holiday.CHRISTMAS
    date.isChildrensDay() -> Holiday.CHILDRENS_DAY
    date.isAround(TET_MUNG_1[date.year], before = 7, after = 2) -> Holiday.TET
    date.isAround(TRUNG_THU[date.year], before = 3, after = 0) -> Holiday.MID_AUTUMN
    else -> Holiday.NONE
}

private fun LocalDate.isNewYear(): Boolean =
    (monthValue == 12 && dayOfMonth == 31) || (monthValue == 1 && dayOfMonth <= 2)

private fun LocalDate.isChristmas(): Boolean = monthValue == 12 && dayOfMonth in 18..26

private fun LocalDate.isChildrensDay(): Boolean =
    (monthValue == 5 && dayOfMonth >= 28) || (monthValue == 6 && dayOfMonth <= 2)

/** True when this date is from [day] minus [before] through [day] plus [after], inclusive. */
private fun LocalDate.isAround(day: LocalDate?, before: Long, after: Long): Boolean {
    if (day == null) return false
    return !isBefore(day.minusDays(before)) && !isAfter(day.plusDays(after))
}

/**
 * Mùng 1 Tết, Vietnamese calendar, 2026–2036.
 * 2030 is 2 Feb here (one day before the Chinese date).
 */
private val TET_MUNG_1: Map<Int, LocalDate> = listOf(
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

/** 15/8, Vietnamese calendar, 2026–2036. */
private val TRUNG_THU: Map<Int, LocalDate> = listOf(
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
