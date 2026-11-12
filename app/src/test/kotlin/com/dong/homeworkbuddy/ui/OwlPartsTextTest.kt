package com.dong.homeworkbuddy.ui

import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.character.StreakInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The streak and celebration texts that the children see and hear. */
class OwlPartsTextTest {
    @Test
    fun noStreakYetAsksToStart() {
        val lines = streakLines(StreakInfo(days = 0, doneToday = false))
        assertNull(lines.title)
        assertEquals("Hôm nay làm 1 bài để bắt đầu chuỗi nhé!", lines.message)
    }

    @Test
    fun streakNotDoneTodayAsksToKeepIt() {
        val lines = streakLines(StreakInfo(days = 3, doneToday = false))
        assertEquals("🔥 Chuỗi 3 ngày", lines.title)
        assertEquals("Hôm nay làm 1 bài để giữ chuỗi nhé!", lines.message)
    }

    @Test
    fun streakDoneTodayPraises() {
        val lines = streakLines(StreakInfo(days = 4, doneToday = true))
        assertEquals("🔥 Chuỗi 4 ngày", lines.title)
        assertEquals("Hôm nay em đã học rồi, giỏi lắm!", lines.message)
    }

    @Test
    fun speechHasNoEmoji() {
        val speech = streakSpeech(StreakInfo(days = 2, doneToday = true))
        assertTrue(speech.startsWith("Chuỗi 2 ngày."))
        assertFalse(speech.contains("🔥"))
    }

    @Test
    fun celebrationTextsWithAndWithoutMilestone() {
        val normal = StreakCelebration(days = 3, milestone = false)
        assertEquals("🔥 Chuỗi 3 ngày!", celebrationTitle(normal))
        assertNull(celebrationPraise(normal))
        assertEquals("Chuỗi 3 ngày!", celebrationSpeech(normal))

        val milestone = StreakCelebration(days = 10, milestone = true)
        assertEquals("Tuyệt vời! Em đã học 10 ngày liền!", celebrationPraise(milestone))
        assertEquals("Chuỗi 10 ngày! Tuyệt vời! Em đã học 10 ngày liền!", celebrationSpeech(milestone))
    }
}
