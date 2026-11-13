package com.dong.homeworkbuddy.feature.parent

import com.dong.homeworkbuddy.feature.check.HelpReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ParentFormatTest {
    @Test
    fun reasonText_hasATextForEveryReason() {
        assertEquals("Em nhờ giải thích 1 câu ôn bài", reasonText(HelpReason.REVIEW_EXPLAIN))
        assertEquals("App không chấm được", reasonText(HelpReason.CANNOT_GRADE))
        assertTrue(HelpReason.entries.all { reasonText(it).isNotBlank() })
    }

    @Test
    fun formatUsd_roundsToCents() {
        assertEquals("$0.00", formatUsd(0))
        assertEquals("$0.12", formatUsd(120_000))
        assertEquals("$0.13", formatUsd(125_000))
        assertEquals("$12.34", formatUsd(12_340_000))
    }

    @Test
    fun formatUsd_tinyCostIsNotShownAsZero() {
        assertEquals("< $0.01", formatUsd(3_000))
    }

    @Test
    fun formatUsdPrecise_showsFourDecimals() {
        assertEquals("$0.0012", formatUsdPrecise(1_200))
        assertEquals("$1.0000", formatUsdPrecise(1_000_000))
        assertEquals("< $0.0001", formatUsdPrecise(20))
    }

    @Test
    fun formatVnd_uses26000PerUsdAndRoundsTo100() {
        // $0.12 × 26,000 = 3,120 đ → 3,100 đ.
        assertEquals("≈ 3.100đ", formatVnd(120_000))
        // $10 × 26,000 = 260,000 đ.
        assertEquals("≈ 260.000đ", formatVnd(10_000_000))
        assertEquals("≈ 0đ", formatVnd(0))
        assertEquals("< 100đ", formatVnd(1_000))
    }

    @Test
    fun groupThousands_usesDots() {
        assertEquals("0", groupThousands(0))
        assertEquals("999", groupThousands(999))
        assertEquals("1.234", groupThousands(1_234))
        assertEquals("12.345", groupThousands(12_345))
        assertEquals("1.234.567", groupThousands(1_234_567))
    }

    @Test
    fun times_useVietnamZone() {
        // 07:05 UTC is 14:05 in Asia/Ho_Chi_Minh (UTC+7), whatever the device zone is.
        val at = Instant.parse("2026-11-11T07:05:09Z")
        assertEquals("14:05", formatTime(at))
        assertEquals("14:05 11/11", formatTimeDate(at))
        assertEquals("11/11 14:05:09", formatLogTime(at))
    }

    @Test
    fun times_nearMidnightUseTheVietnamDate() {
        // 18:30 UTC on 11/11 is already 01:30 on 12/11 in Vietnam.
        assertEquals("01:30 12/11", formatTimeDate(Instant.parse("2026-11-11T18:30:00Z")))
    }
}
