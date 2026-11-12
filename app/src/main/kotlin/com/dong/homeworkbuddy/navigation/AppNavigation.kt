package com.dong.homeworkbuddy.navigation

import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.parent.KidResultsScreen
import com.dong.homeworkbuddy.feature.profile.AiNoticeScreen
import com.dong.homeworkbuddy.feature.profile.KidMenuScreen
import com.dong.homeworkbuddy.feature.profile.ProfileChooserScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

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

/** "Mình là trợ lý AI" before a check session or a review session. */
@Serializable
data class AiNotice(val profileId: String, val next: AfterNotice = AfterNotice.CHECK) : NavKey

/** The check flow for one child. */
@Serializable
data class Check(val profileId: String) : NavKey

/** A review session for one child (M3). */
@Serializable
data class Review(val profileId: String) : NavKey

/** "Thêm bài mới": the child takes photos of a lesson for the parent to approve (M3). No AI notice first. */
@Serializable
data class AddLesson(val profileId: String) : NavKey

/** Parent mode (PIN, help requests, profiles, AI log). Opened by holding the title on Home. */
@Serializable
data object ParentMode : NavKey

/** The technical test screen (debug builds open it from Home). */
@Serializable
data object AiTest : NavKey

/**
 * The app's screens with Navigation 3. It takes factories, so it does not depend on AppContainer.
 * - Home → (KidResults →) KidMenu. KidResults shows only when the child has unseen results.
 * - KidMenu → AiNotice → Check, KidMenu → AiNotice → Review, KidMenu → AddLesson.
 * - "Tiếp tục" on KidResults and "Bắt đầu" on AiNotice replace the entry, so Back from Check goes to KidMenu.
 * - Leaving Check, Review or AddLesson goes back to the child's KidMenu.
 * - The ViewModel store decorator gives each Check, Review, AddLesson and ParentMode entry its own ViewModel.
 *   It is cleared when the entry is popped, so parent mode asks for the PIN again next time.
 * - While Home or KidMenu is on top, it reads its data again when [serverChanges] goes up (for example
 *   after a rename or an approved lesson on the web). KidResults does not: the parent's answers show
 *   only when the child picks the profile.
 * @param serverChanges goes up after the tablet applied changes from the server (PullApplier.appliedBatches).
 * @param reloadProfiles the local profiles only, for a reload on [serverChanges]. No wait for the server.
 * @param loadUnseenResults RESOLVED help requests of this child that the child has not seen yet.
 * @param markResultsSeen called after the child taps "Tiếp tục" on KidResults.
 * @param loadProfile the child of a KidMenu entry. Null when it is gone.
 * @param loadDueCount new or due review items of the child, for the "Ôn bài" button.
 * @param loadStreak the child's streak, for the owl on KidMenu. If it throws, KidMenu shows no streak line.
 * @param checkFlow builds the ViewModel and calls CheckFlowScreen.
 * @param review builds ReviewViewModel and calls ReviewScreen.
 * @param addLesson builds AddLessonViewModel and calls AddLessonScreen.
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
    loadDueCount: suspend (profileId: String) -> Int,
    loadStreak: suspend (profileId: String) -> StreakInfo,
    checkFlow: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    review: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    addLesson: @Composable (profileId: String, onExit: () -> Unit) -> Unit,
    parentMode: @Composable (onClose: () -> Unit) -> Unit,
    aiTest: @Composable (onBack: () -> Unit) -> Unit,
) {
    val backStack = rememberNavBackStack(Home)
    val currentLoadProfiles by rememberUpdatedState(loadProfiles)
    val currentReloadProfiles by rememberUpdatedState(reloadProfiles)
    val currentServerChanges by rememberUpdatedState(serverChanges)
    val currentLoadUnseen by rememberUpdatedState(loadUnseenResults)
    val currentMarkSeen by rememberUpdatedState(markResultsSeen)
    val currentLoadProfile by rememberUpdatedState(loadProfile)
    val currentLoadDueCount by rememberUpdatedState(loadDueCount)
    val currentLoadStreak by rememberUpdatedState(loadStreak)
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
    val dueCounts = remember { mutableStateMapOf<String, Int>() }
    val streaks = remember { mutableStateMapOf<String, StreakInfo>() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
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
                    ProfileChooserScreen(
                        profiles = profiles,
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
                    // and a finished check or review session changes the streak.
                    // All three load again after server changes: a rename or an approved lesson on the web.
                    val onTop = backStack.lastOrNull() == key
                    val profile by produceState(initialValue = menuProfiles[key.profileId], key.profileId) {
                        loadAndReloadOnChanges(currentServerChanges, load = {
                            val loaded = currentLoadProfile(key.profileId)
                            if (loaded != null) menuProfiles[key.profileId] = loaded
                            value = loaded
                        })
                    }
                    val dueCount by produceState(initialValue = dueCounts[key.profileId], onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(currentServerChanges, load = {
                                val count = currentLoadDueCount(key.profileId)
                                dueCounts[key.profileId] = count
                                value = count
                            })
                        }
                    }
                    val streak by produceState(initialValue = streaks[key.profileId], onTop) {
                        if (onTop) {
                            loadAndReloadOnChanges(currentServerChanges, load = {
                                val loaded = loadStreakOrNull(currentLoadStreak, key.profileId)
                                if (loaded != null) streaks[key.profileId] = loaded else streaks.remove(key.profileId)
                                value = loaded
                            })
                        }
                    }
                    // Each choice checks that KidMenu is still on top, so a double tap opens only one screen.
                    KidMenuScreen(
                        profile = profile,
                        dueCount = dueCount,
                        streak = streak,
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
                        onAddLesson = {
                            if (backStack.lastOrNull() == key) backStack.add(AddLesson(key.profileId))
                        },
                        onBack = { if (backStack.lastOrNull() == key) backStack.removeLastOrNull() },
                    )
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
                                        AfterNotice.REVIEW -> Review(key.profileId)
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
                    review(key.profileId) { backStack.exitTo(from = key, menu = KidMenu(key.profileId)) }
                }
                entry<AddLesson> { key ->
                    addLesson(key.profileId) { backStack.exitTo(from = key, menu = KidMenu(key.profileId)) }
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
}

/**
 * The streak, or null when [load] fails (for example a database error). The streak is only a bonus,
 * so an error must never crash KidMenu: it just shows no streak line.
 */
private suspend fun loadStreakOrNull(load: suspend (String) -> StreakInfo, profileId: String): StreakInfo? = try {
    load(profileId)
} catch (e: CancellationException) {
    // KidMenu left the top: stop as usual.
    throw e
} catch (e: Exception) {
    Log.w("AppNavigation", "Could not load the streak", e)
    null
}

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
