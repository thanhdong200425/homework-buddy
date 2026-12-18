package com.dong.homeworkbuddy.feature.profile

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.KidLook
import com.dong.homeworkbuddy.feature.TabletComposeTest
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.review.ReviewAvailability
import com.dong.homeworkbuddy.feature.reward.RewardMenuInfo
import com.dong.homeworkbuddy.navigation.AppNavigation
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * "Ôn bài" and "Ôn Tiếng Anh" go to a normal review. Xếp hình is the only path that sets play.
 * Neither card opens a chooser.
 */
@RunWith(AndroidJUnit4::class)
class ReviewEntryTabletTest : TabletComposeTest() {
    private data class Opened(val subject: Subject?, val play: Boolean)

    @Test(timeout = 90_000)
    fun studyCardsOpenANormalReviewAndPlayOpensTheGame() {
        val child = KidProfile("p2", "Bé lớp 4", 4, KidLook(KidAnimal.CAT, KidColor.PURPLE))
        val opened = mutableListOf<Opened>()
        composeRule.setContent {
            HomeworkBuddyTheme {
                navigation(child, opened)
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Bé lớp 4", substring = false).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Bé lớp 4", substring = false).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Ôn bài", substring = false).fetchSemanticsNodes().isNotEmpty()
        }

        openAndCheck("Ôn bài", "Đang ôn bình thường all")
        openAndCheck("Ôn Tiếng Anh", "Đang ôn bình thường TIENG_ANH")
        openAndCheck("Xếp hình", "Đang xếp hình")
        assertEquals(
            listOf(
                Opened(null, false),
                Opened(Subject.TIENG_ANH, false),
                Opened(null, true),
            ),
            opened,
        )
    }

    private fun openAndCheck(card: String, sessionText: String) {
        composeRule.onNodeWithText(card, substring = false).performClick()
        composeRule.onAllNodes(isDialog()).assertCountEquals(0)
        composeRule.onAllNodesWithText("Ôn bình thường", substring = false).assertCountEquals(0)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Bắt đầu").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Bắt đầu").performClick()
        composeRule.onNodeWithText(sessionText, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Đóng buổi").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Xếp hình", substring = false).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Composable
    private fun navigation(child: KidProfile, opened: MutableList<Opened>) {
        AppNavigation(
            loadProfiles = { listOf(child) },
            reloadProfiles = { listOf(child) },
            serverChanges = MutableStateFlow(0L),
            loadUnseenResults = { emptyList() },
            markResultsSeen = {},
            loadProfile = { child },
            loadReviewAvailability = { ReviewAvailability(4) },
            loadEnglishAvailability = { ReviewAvailability(2) },
            loadStreak = { StreakInfo(days = 4, doneToday = false) },
            loadRewards = { RewardMenuInfo(0, 0, emptyList()) },
            markRewardsSeen = {},
            checkFlow = { _, _ -> Text("check") },
            review = { _, subject, play, onExit ->
                opened += Opened(subject, play)
                Column {
                    Text(if (play) "Đang xếp hình" else "Đang ôn bình thường ${subject ?: "all"}")
                    KidButton(text = "Đóng buổi", onClick = onExit)
                }
            },
            addLesson = { _, _ -> Text("add") },
            rewards = { _, _ -> Text("rewards") },
            lookPicker = { _, _ -> Text("look") },
            parentMode = { Text("parent") },
            aiTest = { Text("tech") },
            // An ordinary school day, so the sky in this test is not a holiday.
            today = LocalDate.of(2026, 11, 12),
        )
    }
}
