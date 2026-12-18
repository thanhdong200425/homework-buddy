package com.dong.homeworkbuddy.navigation

import android.util.Log
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.time.holidayOn
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.parent.KidResultsScreen
import com.dong.homeworkbuddy.feature.profile.AiNoticeScreen
import com.dong.homeworkbuddy.feature.profile.KidMenuScreen
import com.dong.homeworkbuddy.feature.profile.ProfileChooserScreen
import com.dong.homeworkbuddy.feature.review.ReviewAvailability
import com.dong.homeworkbuddy.feature.reward.RewardMenuInfo
import com.dong.homeworkbuddy.ui.theme.HolidayFall
import com.dong.homeworkbuddy.ui.theme.SkyBackground
import com.dong.homeworkbuddy.ui.theme.SkyStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** The profile chooser. Always the first entry of the back stack. */
@Serializable
data object Home : NavKey

/** "Anh/chị đã xem": the parent's answers that this child has not seen yet. */
@Serializable
data class KidResults(val profileId: String) : NavKey

/** The child's menu: check homework, review, or add a new lesson. */
@Serializable
data class KidMenu(val profileId: String) : NavKey

/** Where "Bắt đầu" on the AI notice goes. */
@Serializable
enum class AfterNotice { CHECK, REVIEW }

/**
 * "Mình là trợ lý AI" before a check session or a review session.
 * [subject]: for REVIEW, only that subject ("Ôn Tiếng Anh", CONTRACT.md §19). Null = all subjects.
 * [play]: REVIEW opens Xếp hình. Check ignores it. "Ôn bài" and "Ôn Tiếng Anh" leave it false.
 */
@Serializable
data class AiNotice(
    val profileId: String,
    val next: AfterNotice = AfterNotice.CHECK,
    val subject: Subject? = null,
    val play: Boolean = false,
) : NavKey

/** The check flow for one child. */
@Serializable
data class Check(val profileId: String) : NavKey

/**
 * A review session for one child (M3). [subject]: only that subject (§19). Null = all subjects.
 * [play]: the block game on those same cards. The menu's Xếp hình button sets it. Subject stays null there,
 * so the game uses every due card, the same list as "Ôn bài".
 */
@Serializable
data class Review(val profileId: String, val subject: Subject? = null, val play: Boolean = false) : NavKey

/** "Thêm bài mới": the child takes photos of a lesson for the parent to approve (M3). No AI notice first. */
@Serializable
data class AddLesson(val profileId: String) : NavKey

/** The child's earned rewards, opened from KidMenu (the button or the popup). */
@Serializable
data class Rewards(val profileId: String) : NavKey

/** The friend picker (server/CONTRACT.md §20). Opened from KidMenu. */
@Serializable
data class LookPicker(val profileId: String) : NavKey

/** Parent mode (PIN, help requests, profiles, AI log). Opened by holding the title on Home. */
@Serializable
data object ParentMode : NavKey

/** The technical test screen (debug builds open it from Home). */
@Serializable
data object AiTest : NavKey

/**
 * The app's screens with Navigation 3. It takes factories, so it does not depend on AppContainer.
 * - Home → (KidResults →) KidMenu. KidResults shows only when the child has unseen results.
 * - KidMenu → AiNotice → Check, KidMenu → AiNotice → Review (all subjects, or English only),
 *   KidMenu → AiNotice → Review with play (Xếp hình, same due cards as Ôn bài),
 *   KidMenu → AddLesson, KidMenu → Rewards.
 * - "Tiếp tục" on KidResults and "Bắt đầu" on AiNotice replace the entry, so Back from Check goes to KidMenu.
 * - Leaving Check, Review, AddLesson or Rewards goes back to the child's KidMenu.
 * - The ViewModel store decorator gives each Check, Review, AddLesson, Rewards and ParentMode entry its own
 *   ViewModel.
 *   It is cleared when the entry is popped, so parent mode asks for the PIN again next time.
 * - While Home or KidMenu is on top, it reads its data again when [serverChanges] goes up (for example
 *   after a rename or an approved lesson on the web). KidResults does not: the parent's answers show
 *   only when the child picks the profile.
 * @param serverChanges goes up after the tablet applied changes from the server (PullApplier.appliedBatches).
 * @param reloadProfiles the local profiles only, for a reload on [serverChanges]. No wait for the server.
 * @param loadUnseenResults RESOLVED help requests of this child that the child has not seen yet.
 * @param markResultsSeen called after the child taps "Tiếp tục" on KidResults.
 * @param loadProfile the child of a KidMenu entry. Null when it is gone.
 * @param loadReviewAvailability new or due review items of the child, for the "Ôn bài" button.
 * @param loadEnglishAvailability the same for English lessons only, for the "🇬🇧 Ôn Tiếng Anh" card (§19).
 *   If it throws, KidMenu shows no English card.
 * @param loadStreak the child's streak, for the owl on KidMenu. If it throws, KidMenu shows no streak line.
 * @param loadRewards the child's rewards, for the button and the popup on KidMenu. If it throws, KidMenu
 *   shows neither.
 * @param markRewardsSeen called after the child closed the "new reward" popup, with the grants it showed.
 * @param checkFlow builds the ViewModel and calls CheckFlowScreen.
 * @param review builds ReviewViewModel and calls ReviewScreen, or the block game when `play` is true.
 *   `subject` null = all subjects. The game does not change which cards are picked.
 * @param addLesson builds AddLessonViewModel and calls AddLessonScreen.
 * @param rewards builds RewardsViewModel and calls RewardsScreen.
 * @param lookPicker builds LookViewModel and calls LookPickerScreen. Calls onExit after a saved choice too.
 * @param parentMode builds ParentViewModel and calls ParentModeScreen.
 */
@Composable
fun AppNavigation(
    /** Loads the profiles. Calls `onWaiting` each time it has to wait for the server (first start). */
    loadProfiles: suspend (onWaiting: () -> Unit) -> List<KidProfile>,
    reloadProfiles: suspend () -> List<KidProfile>,
    serverChanges: StateFlow<Long>,
    loadUnseenResults: suspend (profileId: String) -> List<HelpRequestDetail>,
    markResultsSeen: suspend (ids: List<String>) -> Unit,
    loadProfile: suspend (profileId: String) -> KidProfile?,
    loadReviewAvailability: suspend (profileId: String) -> ReviewAvailability,
    loadEnglishAvailability: suspend (profileId: String) -> ReviewAvailability,
    loadStreak: suspend (profileId: String) -> StreakInfo,
    loadRewards: suspend (profileId: String) -> RewardMenuInfo,
    markRewardsSeen: suspend (grantIds: List<String>) -> Unit,
    checkFlow: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    review: @Composable (profileId: String, subject: Subject?, play: Boolean, onExit: () -> Unit) -> Unit,
    addLesson: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    rewards: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    lookPicker: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    parentMode: @Composable (onClose: () -> Unit) -> Unit,
    aiTest: @Composable (onBack: () -> Unit) -> Unit,
    /** Today in Vietnam ([com.dong.homeworkbuddy.core.time.AppClock]). The child sky follows it. */
    today: LocalDate,
) {
    val backStack = rememberNavBackStack(Home)
    val currentLoadProfiles by rememberUpdatedState(loadProfiles)
    val currentReloadProfiles by rememberUpdatedState(reloadProfiles)
    val currentServerChanges by rememberUpdatedState(serverChanges)
    val currentLoadUnseen by rememberUpdatedState(loadUnseenResults)
    val currentMarkSeen by rememberUpdatedState(markResultsSeen)
    val currentLoadProfile by rememberUpdatedState(loadProfile)
    val currentLoadReviewAvailability by rememberUpdatedState(loadReviewAvailability)
    val currentLoadEnglishAvailability by rememberUpdatedState(loadEnglishAvailability)
    val currentLoadStreak by rememberUpdatedState(loadStreak)
    val currentLoadRewards by rememberUpdatedState(loadRewards)
    val currentMarkRewardsSeen by rememberUpdatedState(markRewardsSeen)
    // Lives as long as AppNavigation, so "mark seen" finishes even if the KidResults entry is popped.
    val scope = rememberCoroutineScope()
    // True while a profile tap is loading results. A second tap is ignored.
    var picking by remember { mutableStateOf(false) }
    // Results loaded on the profile tap, so KidResults does not load them again. Lost on process
    // death: then the KidResults entry loads them itself.
    val loadedResults = remember { mutableStateMapOf<String, List<HelpRequestDetail>>() }
    // The last loaded profile, due count and streak of each child. KidMenu shows them at once when it
    // comes back on top, then loads them again. Lost on process death: then KidMenu loads them itself.
    val menuProfiles = remember { mutableStateMapOf<String, KidProfile>() }
    val reviewAvailability = remember { mutableStateMapOf<String, ReviewAvailability>() }
    val englishAvailability = remember { mutableStateMapOf<String, ReviewAvailability>() }
    val streaks = remember { mutableStateMapOf<String, StreakInfo>() }
    val rewardInfos = remember { mutableStateMapOf<String, RewardMenuInfo>() }
    // Grant ids whose popup the child closed, by child. The popup leaves them out at once, before
    // markRewardsSeen has saved it and KidMenu has loaded again. Lives as long as AppNavigation, so the
    // popup does not show the same rewards again when KidMenu comes back on top with the old cached info.
    val closedRewardPopups = remember { mutableStateMapOf<String, Set<String>>() }
    // Children whose picker already opened by itself (no friend yet). Only once per app run, so Back from the
    // picker does not open it again at once.
    // rememberSaveable: the back stack is saved too, so after Android kills and restores the app the picker
    // must not open a second time.
    var autoOpenedLook by rememberSaveable { mutableStateOf(emptySet<String>()) }

    // The sky behind every child screen (docs/design/icon-splash-welcome-ideas-v2.html, direction A).
    // The screens themselves have no background. Parent mode draws its own solid background.
    val skyStyle = when (backStack.lastOrNull()) {
        Home -> SkyStyle.FULL
        is KidMenu, is LookPicker -> SkyStyle.MENU
        else -> SkyStyle.SOFT
    }
    val sky = skyStyle to holidayOn(today)
    Crossfade(sky, label = "sky") { (style, holiday) -> SkyBackground(style, holiday) }
    Surface(Modifier.fillMaxSize(), color = Color.Transparent) {
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.safeDrawingPadding(),
            onBack = { backStack.removeLastOrNull() },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entryProvider {
                entry<Home> {
                    // Loads again each time Home is on top: nicknames and grades can change in parent mode.
                    // While on top, it reads the local profiles again after server changes (a rename on
                    // the web). Only the first load waits for the server.
                    // The old list stays on screen while the new one loads.
                    val onTop = backStack.lastOrNull() == Home
                    var waitingForServer by remember { mutableStateOf(false) }
                    val profiles by produceState<List<KidProfile>?>(initialValue = null, onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(
                                changes = currentServerChanges,
                                load = { value = currentLoadProfiles { waitingForServer = true } },
                                reload = { value = currentReloadProfiles() },
                            )
                        }
                    }
                    // The streak pill of each child. A child whose streak fails to load shows no pill.
                    val homeStreaks by produceState(initialValue = streaks.toMap(), profiles) {
                        val loaded = profiles.orEmpty().mapNotNull { profile ->
                            loadBonusOrNull("streak", currentLoadStreak, profile.id)?.let { profile.id to it }
                        }
                        value = loaded.toMap()
                    }
                    ProfileChooserScreen(
                        profiles = profiles,
                        streaks = homeStreaks,
                        waitingForServer = waitingForServer && profiles == null,
                        onPick = { profile ->
                            if (!picking && backStack.lastOrNull() == Home) {
                                picking = true
                                scope.launch {
                                    try {
                                        val results = currentLoadUnseen(profile.id)
                                        if (backStack.lastOrNull() == Home) {
                                            menuProfiles[profile.id] = profile
                                            if (results.isEmpty()) {
                                                backStack.add(KidMenu(profile.id))
                                            } else {
                                                loadedResults[profile.id] = results
                                                backStack.add(KidResults(profile.id))
                                            }
                                        }
                                    } finally {
                                        picking = false
                                    }
                                }
                            }
                        },
                        onOpenParent = { backStack.push(ParentMode) },
                        onOpenTech = { backStack.push(AiTest) },
                    )
                }
                entry<KidResults> { key ->
                    val results by produceState(initialValue = loadedResults[key.profileId], key.profileId) {
                        if (value == null) value = currentLoadUnseen(key.profileId)
                    }
                    var continuing by remember { mutableStateOf(false) }
                    KidResultsScreen(
                        results = results,
                        onContinue = {
                            val shown = results
                            if (shown != null && !continuing && backStack.lastOrNull() == key) {
                                continuing = true
                                scope.launch {
                                    try {
                                        currentMarkSeen(shown.map { it.request.id })
                                        loadedResults.remove(key.profileId)
                                        if (backStack.lastOrNull() == key) {
                                            backStack.removeLastOrNull()
                                            backStack.add(KidMenu(key.profileId))
                                        }
                                    } finally {
                                        continuing = false
                                    }
                                }
                            }
                        },
                    )
                }
                entry<KidMenu> { key ->
                    // Loads again each time KidMenu is on top: a review session or parent mode changes the count,
                    // a finished check or review session changes the streak, and a used reward changes the button.
                    // All four load again after server changes: a rename or an approved lesson on the web, or a
                    // new reward.
                    val onTop = backStack.lastOrNull() == key
                    val profile by produceState(initialValue = menuProfiles[key.profileId], key.profileId) {
                        loadAndReloadOnChanges(currentServerChanges, load = {
                            val loaded = currentLoadProfile(key.profileId)
                            if (loaded != null) menuProfiles[key.profileId] = loaded
                            value = loaded
                        })
                    }
                    val available by produceState(initialValue = reviewAvailability[key.profileId], onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(currentServerChanges, load = {
                                val loaded = currentLoadReviewAvailability(key.profileId)
                                reviewAvailability[key.profileId] = loaded
                                value = loaded
                            })
                        }
                    }
                    // The English-only card (§19): same reload rule as "Ôn bài". An error hides the card.
                    val english by produceState(initialValue = englishAvailability[key.profileId], onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(currentServerChanges, load = {
                                val loaded =
                                    loadBonusOrNull("English review", currentLoadEnglishAvailability, key.profileId)
                                if (loaded != null) {
                                    englishAvailability[key.profileId] = loaded
                                } else {
                                    englishAvailability.remove(key.profileId)
                                }
                                value = loaded
                            })
                        }
                    }
                    val streak by produceState(initialValue = streaks[key.profileId], onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(currentServerChanges, load = {
                                val loaded = loadBonusOrNull("streak", currentLoadStreak, key.profileId)
                                if (loaded != null) streaks[key.profileId] = loaded else streaks.remove(key.profileId)
                                value = loaded
                            })
                        }
                    }
                    // Loads again after server changes too: a pull can bring a new reward while KidMenu is open,
                    // and then the popup shows at once.
                    val loadedRewards by produceState(initialValue = rewardInfos[key.profileId], onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(currentServerChanges, load = {
                                val loaded = loadBonusOrNull("rewards", currentLoadRewards, key.profileId)
                                if (loaded != null) {
                                    rewardInfos[key.profileId] = loaded
                                } else {
                                    rewardInfos.remove(key.profileId)
                                }
                                value = loaded
                            })
                        }
                    }
                    // No friend yet: the picker opens by itself, once per app run (CONTRACT.md §20.1).
                    LaunchedEffect(profile, onTop) {
                        val current = profile
                        if (onTop && current != null && current.look == null && key.profileId !in autoOpenedLook) {
                            autoOpenedLook = autoOpenedLook + key.profileId
                            backStack.add(LookPicker(key.profileId))
                        }
                    }
                    val closed = closedRewardPopups[key.profileId].orEmpty()
                    val rewards = loadedRewards?.withoutClosed(closed)
                    // Each choice checks that KidMenu is still on top, so a double tap opens only one screen.
                    KidMenuScreen(
                        profile = profile,
                        reviewAvailability = available,
                        englishAvailability = english,
                        streak = streak,
                        rewards = rewards,
                        onCheck = {
                            if (backStack.lastOrNull() == key) backStack.add(AiNotice(key.profileId, AfterNotice.CHECK))
                        },
                        onReview = {
                            if (backStack.lastOrNull() ==
                                key
                            ) {
                                backStack.add(AiNotice(key.profileId, AfterNotice.REVIEW))
                            }
                        },
                        onEnglishReview = {
                            if (backStack.lastOrNull() == key) {
                                backStack.add(AiNotice(key.profileId, AfterNotice.REVIEW, Subject.TIENG_ANH))
                            }
                        },
                        onPlay = {
                            if (backStack.lastOrNull() == key) {
                                backStack.add(AiNotice(key.profileId, AfterNotice.REVIEW, play = true))
                            }
                        },
                        onAddLesson = {
                            if (backStack.lastOrNull() == key) backStack.add(AddLesson(key.profileId))
                        },
                        onRewards = {
                            if (backStack.lastOrNull() == key) backStack.add(Rewards(key.profileId))
                        },
                        onNewRewardsSeen = {
                            val shown = rewards?.newOnes.orEmpty().map { it.id }
                            closedRewardPopups[key.profileId] = closed + shown
                            // In the AppNavigation scope, so it finishes also when [Xem phần thưởng] leaves KidMenu.
                            scope.launch { markRewardsSeenQuietly(currentMarkRewardsSeen, shown) }
                        },
                        onBack = { if (backStack.lastOrNull() == key) backStack.removeLastOrNull() },
                        onChangeLook = {
                            if (backStack.lastOrNull() == key) backStack.add(LookPicker(key.profileId))
                        },
                    )
                }
                entry<LookPicker> { key ->
                    lookPicker(key.profileId) {
                        if (backStack.lastOrNull() == key) backStack.removeLastOrNull()
                    }
                }
                entry<AiNotice> { key ->
                    AiNoticeScreen(
                        onContinue = {
                            // A double tap must not add two Check (or Review) entries.
                            if (backStack.lastOrNull() == key) {
                                backStack.removeLastOrNull()
                                backStack.add(
                                    when (key.next) {
                                        AfterNotice.CHECK -> Check(key.profileId)
                                        AfterNotice.REVIEW -> Review(key.profileId, key.subject, key.play)
                                    },
                                )
                            }
                        },
                    )
                }
                entry<Check> { key ->
                    checkFlow(key.profileId) { backStack.exitTo(from = key, menu = KidMenu(key.profileId)) }
                }
                entry<Review> { key ->
                    review(key.profileId, key.subject, key.play) {
                        backStack.exitTo(from = key, menu = KidMenu(key.profileId))
                    }
                }
                entry<AddLesson> { key ->
                    addLesson(key.profileId) { backStack.exitTo(from = key, menu = KidMenu(key.profileId)) }
                }
                entry<Rewards> { key ->
                    rewards(key.profileId) { backStack.exitTo(from = key, menu = KidMenu(key.profileId)) }
                }
                entry<ParentMode> {
                    parentMode { if (backStack.lastOrNull() == ParentMode) backStack.removeLastOrNull() }
                }
                entry<AiTest> {
                    aiTest { if (backStack.lastOrNull() == AiTest) backStack.removeLastOrNull() }
                }
            },
        )
    }
    // Petals fall in front of the cards. Parent mode and the tech screen stay plain.
    val route = backStack.lastOrNull()
    if (route != null && route !is ParentMode && route != AiTest) {
        HolidayFall(sky.second, skyStyle, Modifier.fillMaxSize())
    }
}

/**
 * The streak or the rewards of KidMenu, or null when [load] fails (for example a database error).
 * They are only a bonus, so an error must never crash KidMenu: it just shows no streak line, or no
 * rewards button. [what] is only for the log.
 */
private suspend fun <T> loadBonusOrNull(what: String, load: suspend (String) -> T, profileId: String): T? = try {
    load(profileId)
} catch (e: CancellationException) {
    // KidMenu left the top: stop as usual.
    throw e
} catch (e: Exception) {
    Log.w("AppNavigation", "Could not load the $what", e)
    null
}

/**
 * Saves that the child saw the new rewards. An error is only logged: the popup is already closed on screen,
 * and at worst it shows once more next time.
 */
private suspend fun markRewardsSeenQuietly(mark: suspend (List<String>) -> Unit, grantIds: List<String>) {
    try {
        mark(grantIds)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("AppNavigation", "Could not mark the rewards as seen", e)
    }
}

/** Without the new rewards whose popup the child already closed ([closed] = grant ids). */
private fun RewardMenuInfo.withoutClosed(closed: Set<String>): RewardMenuInfo =
    copy(newOnes = newOnes.filter { it.id !in closed })

/** Adds [key] unless it is already on top (a double tap must not open a screen twice). */
private fun NavBackStack<NavKey>.push(key: NavKey) {
    if (lastOrNull() != key) add(key)
}

/**
 * Leaves the flow [from] and goes back to the child's [menu] (or Home if the menu is not in the stack).
 * Does nothing when [from] is not on top: a second tap on "Xong" must not pop the menu too.
 */
private fun NavBackStack<NavKey>.exitTo(from: NavKey, menu: KidMenu) {
    if (lastOrNull() != from) return
    while (size > 1 && lastOrNull() != menu) removeLastOrNull()
}
