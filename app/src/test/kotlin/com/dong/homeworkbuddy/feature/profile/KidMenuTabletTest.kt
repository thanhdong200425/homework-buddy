package com.dong.homeworkbuddy.feature.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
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

/** The child menu on the tablet: Xếp hình is its own row, and Ôn does not ask which mode. */
@RunWith(AndroidJUnit4::class)
class KidMenuTabletTest : TabletComposeTest() {
    private val child = KidProfile("p2", "Bé lớp 4", 4, KidLook(KidAnimal.CAT, KidColor.PURPLE))

    @Test(timeout = 60_000)
    fun englishAndPlaySitOnSeparateRows() {
        composeRule.setContent {
            HomeworkBuddyTheme {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground(SkyStyle.MENU)
                    menu(review = ReviewAvailability(5), english = ReviewAvailability(3))
                }
            }
        }
        composeRule.onNodeWithText("Ôn bài", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Ôn Tiếng Anh", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Xếp hình", substring = false).assertIsDisplayed()
        val studyBottom = composeRule.onNodeWithText("Ôn Tiếng Anh", substring = false)
            .fetchSemanticsNode().boundsInRoot.bottom
        val playTop = composeRule.onNodeWithText("Xếp hình", substring = false)
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue(playTop > studyBottom)
        capture("kid-menu-english-play")
    }

    @Test(timeout = 60_000)
    fun playIsOffWhenNothingIsDue() {
        composeRule.setContent {
            HomeworkBuddyTheme {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground(SkyStyle.MENU)
                    menu(review = ReviewAvailability(0), english = ReviewAvailability(0))
                }
            }
        }
        composeRule.onAllNodesWithText("Ôn Tiếng Anh", substring = false).assertCountEquals(0)
        composeRule.onNodeWithText("Xếp hình", substring = false).assertIsNotEnabled()
        composeRule.onAllNodesWithText("Hôm nay chưa có câu cần ôn").assertCountEquals(2)
        capture("kid-menu-play-disabled")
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
