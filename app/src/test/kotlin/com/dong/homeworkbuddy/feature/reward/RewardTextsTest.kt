package com.dong.homeworkbuddy.feature.reward

import com.dong.homeworkbuddy.feature.reward.FakeRewardRepository.Companion.grant
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone

class RewardTextsTest {
    @Test
    fun linesOfACard_andThePopup() {
        val iceCream = grant("g1", earnedOn = LocalDate.of(2026, 11, 3), streakDays = 3)

        assertEquals("Nhận ngày 03/11 · chuỗi 3 ngày", rewardEarnedLine(iceCream))
        assertEquals("🍦 Ăn kem (chuỗi 3 ngày)", rewardPopupLine(iceCream))
        assertEquals("🎁 Phần thưởng (2)", rewardsButtonText(2))
        assertEquals("🍦 Ăn kem\nDùng rồi thì phần thưởng sẽ hết nhé.", rewardConfirmText(iceCream))
        assertEquals("Em đã dùng 🍦 Ăn kem!", rewardUsedMessage(iceCream))
    }

    @Test
    fun usedDate_isTheVietnamDate_notTheDeviceDate() {
        val deviceZone = TimeZone.getDefault()
        // 18:30 UTC on 11/11 is 01:30 on 12/11 in Vietnam. A device in UTC must still show 12/11.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try {
            assertEquals("Đã dùng ngày 12/11", rewardUsedLine(Instant.parse("2026-11-11T18:30:00Z")))
        } finally {
            TimeZone.setDefault(deviceZone)
        }
    }
}
