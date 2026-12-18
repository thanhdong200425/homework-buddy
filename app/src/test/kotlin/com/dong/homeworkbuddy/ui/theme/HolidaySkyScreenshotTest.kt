package com.dong.homeworkbuddy.ui.theme

import android.animation.ValueAnimator
import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.KidLook
import com.dong.homeworkbuddy.core.time.Holiday
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.look.LookActions
import com.dong.homeworkbuddy.feature.look.LookPickerScreen
import com.dong.homeworkbuddy.feature.look.LookUiState
import com.dong.homeworkbuddy.feature.profile.ProfileChooserScreen
import com.dong.homeworkbuddy.feature.reward.RewardGrant
import com.dong.homeworkbuddy.feature.reward.RewardsActions
import com.dong.homeworkbuddy.feature.reward.RewardsScreen
import com.dong.homeworkbuddy.feature.reward.RewardsUiState
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/**
 * Home, the friend picker, and rewards on the holiday skies.
 * Images land in app/src/test/screenshots. The test task records other screenshots and does not
 * compare them. This test always verifies. To record again, pass [RoborazziTaskType.Record] below.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1316dp-h823dp-mdpi", application = Application::class)
class HolidaySkyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun freezeAnimations() {
        val scale = ValueAnimator::class.java.getDeclaredField("sDurationScale")
        scale.isAccessible = true
        scale.setFloat(null, 0f)
    }

    @Test fun homeEveryday() = captureHome(Holiday.NONE, "home_everyday")

    @Test fun homeNewYear() = captureHome(Holiday.NEW_YEAR, "home_new_year")

    @Test fun homeTet() = captureHome(Holiday.TET, "home_tet")

    @Test fun homeChildrensDay() = captureHome(Holiday.CHILDRENS_DAY, "home_childrens_day")

    @Test fun homeMidAutumn() = captureHome(Holiday.MID_AUTUMN, "home_mid_autumn")

    @Test fun homeChristmas() = captureHome(Holiday.CHRISTMAS, "home_christmas")

    @Test fun menuEveryday() = captureMenu(Holiday.NONE, "menu_everyday")

    @Test fun menuTet() = captureMenu(Holiday.TET, "menu_tet")

    @Test fun rewardsEveryday() = captureRewards(Holiday.NONE, "rewards_everyday")

    @Test fun rewardsChristmas() = captureRewards(Holiday.CHRISTMAS, "rewards_christmas")

    private fun captureHome(holiday: Holiday, name: String) {
        capture(holiday, SkyStyle.FULL, name) {
            ProfileChooserScreen(
                profiles = PROFILES,
                streaks = mapOf("1" to StreakInfo(5, doneToday = false)),
                onPick = {},
                onOpenParent = {},
                onOpenTech = {},
                showTechButton = false,
            )
        }
    }

    private fun captureMenu(holiday: Holiday, name: String) {
        capture(holiday, SkyStyle.MENU, name) {
            LookPickerScreen(
                state = LookUiState(
                    loading = false,
                    nickname = "Na",
                    animal = KidAnimal.TIGER,
                    color = KidColor.GREEN,
                ),
                actions = object : LookActions {
                    override fun onPickAnimal(animal: KidAnimal) = Unit

                    override fun onPickColor(color: KidColor) = Unit

                    override fun onSave() = Unit
                },
                onBack = {},
            )
        }
    }

    private fun captureRewards(holiday: Holiday, name: String) {
        capture(holiday, SkyStyle.SOFT, name) {
            RewardsScreen(
                state = RewardsUiState(
                    loading = false,
                    unused = listOf(PIZZA, ICE_CREAM),
                    used = listOf(USED),
                    message = "Em đã dùng 📺 Xem hoạt hình 30 phút!",
                ),
                actions = object : RewardsActions {
                    override fun onUse(grant: RewardGrant) = Unit

                    override fun onConfirm() = Unit

                    override fun onCancel() = Unit
                },
                onBack = {},
            )
        }
    }

    private fun capture(holiday: Holiday, style: SkyStyle, name: String, content: @Composable () -> Unit) {
        compose.setContent {
            HomeworkBuddyTheme {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground(style, holiday)
                    content()
                    HolidayFall(holiday, style)
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            RoborazziOptions(taskType = RoborazziTaskType.Verify),
        )
    }
}

private val PROFILES = listOf(
    KidProfile("1", "Bé lớp 2", 2, KidLook(KidAnimal.TIGER, KidColor.YELLOW)),
    KidProfile("2", "Bé lớp 4", 4, KidLook(KidAnimal.CAT, KidColor.PINK)),
)

private val ICE_CREAM = RewardGrant("g1", "🍦", "Ăn kem", 3, LocalDate.of(2026, 11, 12), usedAt = null)
private val PIZZA = RewardGrant("g2", "🍕", "Ăn pizza với cả nhà", 5, LocalDate.of(2026, 11, 14), usedAt = null)
private val USED = RewardGrant(
    "g3",
    "📺",
    "Xem hoạt hình 30 phút",
    3,
    LocalDate.of(2026, 11, 3),
    usedAt = Instant.parse("2026-11-05T11:00:00Z"),
)
