package com.dong.homeworkbuddy.feature.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.KidLook
import com.dong.homeworkbuddy.feature.TabletComposeTest
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.review.ReviewAvailability
import com.dong.homeworkbuddy.feature.reward.RewardMenuInfo
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.SkyBackground
import com.dong.homeworkbuddy.ui.theme.SkyStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** The child menu on the tablet: review and play on top, photo cards underneath. */
@RunWith(AndroidJUnit4::class)
class KidMenuTabletTest : TabletComposeTest() {
    private val child = KidProfile("p2", "Bé lớp 4", 4, KidLook(KidAnimal.CAT, KidColor.PURPLE))

    @Test(timeout = 60_000)
    fun englishPlayAndReviewShareTheTopRow() {
        show(review = ReviewAvailability(5), english = ReviewAvailability(3))
        composeRule.onNodeWithText("Ôn bài & Chơi", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Chụp bài", substring = false).assertIsDisplayed()
        assertSameRow("Ôn bài", "Ôn Tiếng Anh")
        assertSameRow("Ôn bài", "Xếp hình")
        assertSameRow("Kiểm tra bài tập", "Thêm bài mới")
        assertBelow("Ôn bài", "Kiểm tra bài tập")
        capture("kid-menu-option1-english")
    }

    @Test(timeout = 60_000)
    fun withoutEnglishTheTopRowIsReviewAndPlay() {
        show(review = ReviewAvailability(5), english = ReviewAvailability(0))
        composeRule.onAllNodesWithText("Ôn Tiếng Anh", substring = false).assertCountEquals(0)
        assertSameRow("Ôn bài", "Xếp hình")
        assertSameRow("Kiểm tra bài tập", "Thêm bài mới")
        assertBelow("Xếp hình", "Thêm bài mới")
        capture("kid-menu-option1-no-english")
    }

    @Test(timeout = 60_000)
    fun playIsOffWhenNothingIsDue() {
        show(review = ReviewAvailability(0), english = ReviewAvailability(0))
        composeRule.onAllNodesWithText("Ôn Tiếng Anh", substring = false).assertCountEquals(0)
        composeRule.onNodeWithText("Ôn bài", substring = false).assertIsNotEnabled()
        composeRule.onNodeWithText("Xếp hình", substring = false).assertIsNotEnabled()
        composeRule.onAllNodesWithText("Hôm nay chưa có câu cần ôn").assertCountEquals(2)
        composeRule.onNodeWithText("Kiểm tra bài tập", substring = false).assertIsEnabled()
        composeRule.onNodeWithText("Thêm bài mới", substring = false).assertIsEnabled()
        capture("kid-menu-option1-disabled")
    }

    @Test(timeout = 60_000)
    fun studyCardsOpenWithoutAChooser() {
        var review = 0
        var english = 0
        var play = 0
        composeRule.setContent {
            HomeworkBuddyTheme {
                menu(
                    review = ReviewAvailability(5),
                    english = ReviewAvailability(3),
                    onReview = { review += 1 },
                    onEnglish = { english += 1 },
                    onPlay = { play += 1 },
                )
            }
        }
        composeRule.onNodeWithText("Ôn bài", substring = false).performClick()
        composeRule.onNodeWithText("Ôn Tiếng Anh", substring = false).performClick()
        composeRule.onAllNodes(isDialog()).assertCountEquals(0)
        composeRule.onAllNodesWithText("Ôn bình thường", substring = false).assertCountEquals(0)
        assertEquals(1, review)
        assertEquals(1, english)
        assertEquals(0, play)

        composeRule.onNodeWithText("Xếp hình", substring = false).performClick()
        composeRule.onAllNodes(isDialog()).assertCountEquals(0)
        assertEquals(1, play)
        assertEquals(1, review)
    }

    private fun show(review: ReviewAvailability, english: ReviewAvailability) {
        composeRule.setContent {
            HomeworkBuddyTheme {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground(SkyStyle.MENU)
                    menu(review = review, english = english)
                }
            }
        }
    }

    private fun topOf(text: String) =
        composeRule.onNodeWithText(text, substring = false).fetchSemanticsNode().boundsInRoot.top

    private fun bottomOf(text: String) =
        composeRule.onNodeWithText(text, substring = false).fetchSemanticsNode().boundsInRoot.bottom

    private fun assertSameRow(a: String, b: String) {
        assertTrue("$a and $b are not on the same row", abs(topOf(a) - topOf(b)) < 24f)
    }

    private fun assertBelow(upper: String, lower: String) {
        assertTrue("$lower is not below $upper", topOf(lower) > bottomOf(upper))
    }

    @Composable
    private fun menu(
        review: ReviewAvailability,
        english: ReviewAvailability,
        onReview: () -> Unit = {},
        onEnglish: () -> Unit = {},
        onPlay: () -> Unit = {},
    ) {
        KidMenuScreen(
            profile = child,
            reviewAvailability = review,
            streak = StreakInfo(days = 4, doneToday = false),
            rewards = RewardMenuInfo(unused = 0, total = 0, newOnes = emptyList()),
            onCheck = {},
            onReview = onReview,
            onAddLesson = {},
            onRewards = {},
            onNewRewardsSeen = {},
            onBack = {},
            onPlay = onPlay,
            englishAvailability = english,
            onEnglishReview = onEnglish,
        )
    }
}
