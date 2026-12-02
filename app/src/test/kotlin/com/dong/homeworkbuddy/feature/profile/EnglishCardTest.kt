package com.dong.homeworkbuddy.feature.profile

import com.dong.homeworkbuddy.feature.review.ReviewAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the "🇬🇧 Ôn Tiếng Anh" card shows on KidMenu, and its count (§19). */
class EnglishCardTest {
    @Test
    fun hiddenWhileLoading() {
        assertNull(englishCardCount(null))
    }

    @Test
    fun hiddenWithoutEnglishCards() {
        assertNull(englishCardCount(ReviewAvailability(count = 0)))
    }

    @Test
    fun shownWithEnglishCards() {
        assertEquals(3, englishCardCount(ReviewAvailability(count = 3)))
    }

    @Test
    fun countIsAtMostOneSession() {
        assertEquals(5, englishCardCount(ReviewAvailability(count = 12)))
    }

    @Test
    fun shownWhenAllEnglishCardsWereSkipped() {
        assertEquals(0, englishCardCount(ReviewAvailability(count = 0, allSkipped = true)))
    }
}
