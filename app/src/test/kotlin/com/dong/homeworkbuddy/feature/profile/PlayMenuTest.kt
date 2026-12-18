package com.dong.homeworkbuddy.feature.profile

import com.dong.homeworkbuddy.feature.review.ReviewAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The "Xếp hình" tile uses the same due count as "Ôn bài", and stays off when there is no question. */
class PlayMenuTest {
    @Test
    fun hiddenCountWhileLoading() {
        assertNull(playQuestionCount(null))
    }

    @Test
    fun zeroWhenNothingIsDue() {
        assertEquals(0, playQuestionCount(ReviewAvailability(count = 0)))
    }

    @Test
    fun zeroWhenEveryDueCardWasSkipped() {
        // "Ôn bài" still opens in this case, so the skips are consumed. The game has no question to ask.
        assertEquals(0, playQuestionCount(ReviewAvailability(count = 0, allSkipped = true)))
    }

    @Test
    fun countIsAtMostOneSession() {
        assertEquals(5, playQuestionCount(ReviewAvailability(count = 12)))
        assertEquals(3, playQuestionCount(ReviewAvailability(count = 3)))
    }
}
