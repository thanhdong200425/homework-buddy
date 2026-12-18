package com.dong.homeworkbuddy

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.holidayOn
import com.dong.homeworkbuddy.feature.character.Streaks
import com.dong.homeworkbuddy.feature.check.CheckFlowScreen
import com.dong.homeworkbuddy.feature.check.CheckFlowViewModel
import com.dong.homeworkbuddy.feature.check.CheckStep
import com.dong.homeworkbuddy.feature.debug.AiTestScreen
import com.dong.homeworkbuddy.feature.debug.AiTestViewModel
import com.dong.homeworkbuddy.feature.look.LookEvent
import com.dong.homeworkbuddy.feature.look.LookPickerScreen
import com.dong.homeworkbuddy.feature.look.LookViewModel
import com.dong.homeworkbuddy.feature.parent.ParentModeScreen
import com.dong.homeworkbuddy.feature.parent.ParentViewModel
import com.dong.homeworkbuddy.feature.play.PlayReviewScreen
import com.dong.homeworkbuddy.feature.play.PlayViewModel
import com.dong.homeworkbuddy.feature.review.AddLessonScreen
import com.dong.homeworkbuddy.feature.review.AddLessonStep
import com.dong.homeworkbuddy.feature.review.AddLessonViewModel
import com.dong.homeworkbuddy.feature.review.ReviewScreen
import com.dong.homeworkbuddy.feature.review.ReviewStep
import com.dong.homeworkbuddy.feature.review.ReviewViewModel
import com.dong.homeworkbuddy.feature.reward.RewardsScreen
import com.dong.homeworkbuddy.feature.reward.RewardsViewModel
import com.dong.homeworkbuddy.navigation.AppNavigation
import com.dong.homeworkbuddy.ui.theme.HolidayLauncher
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app has only a light theme (Theme.kt). So the system bars always use dark icons,
        // also when the tablet is in dark mode. Otherwise the icons are white on the cream background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(NAV_BAR_SCRIM, NAV_BAR_DARK_SCRIM),
        )
        val container = (application as HomeworkBuddyApp).container
        val today = mutableStateOf(container.clock.today())
        // v2: while the app is on screen, pull the web decisions every 15 s.
        // Today is read again here, so a tablet left open past midnight picks up the new sky.
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    container.syncScheduler.onForeground()
                    val date = container.clock.today()
                    today.value = date
                    HolidayLauncher.apply(this@MainActivity, holidayOn(date))
                }

                override fun onStop(owner: LifecycleOwner) = container.syncScheduler.onBackground()
            },
        )
        setContent {
            val date by today
            HomeworkBuddyTheme {
                AppNavigation(
                    loadProfiles = { onWaiting ->
                        // v2: the first start after a (re)install needs the server (same profiles back).
                        // Try again every 5 s until it answers; nothing is created meanwhile.
                        while (container.checkRepository.ensureSampleProfiles() is AppResult.Error) {
                            onWaiting()
                            delay(PROFILE_RETRY_MS)
                        }
                        container.checkRepository.profiles()
                    },
                    // After a pull that changed something (for example a rename on the web), Home and KidMenu
                    // read the database again. A reload never waits for the server.
                    reloadProfiles = { container.checkRepository.profiles() },
                    serverChanges = container.pullApplier.appliedBatches,
                    loadUnseenResults = { profileId -> container.helpRepository.unseenResolved(profileId) },
                    markResultsSeen = { ids -> container.helpRepository.markSeen(ids) },
                    loadProfile = { profileId -> container.lessonRepository.profile(profileId) },
                    loadReviewAvailability = { profileId ->
                        container.lessonRepository.availability(profileId, container.clock.today())
                    },
                    loadEnglishAvailability = { profileId ->
                        container.lessonRepository.availability(profileId, container.clock.today(), Subject.TIENG_ANH)
                    },
                    // A thrown error is caught in AppNavigation: KidMenu then shows no streak line.
                    loadStreak = { profileId ->
                        Streaks.info(container.streakSource.completedTimes(profileId), container.clock)
                    },
                    // A thrown error is caught in AppNavigation: KidMenu then shows no rewards button.
                    loadRewards = { profileId -> container.rewardRepository.menuInfo(profileId) },
                    markRewardsSeen = { grantIds -> container.rewardRepository.markSeen(grantIds) },
                    parentMode = { onClose ->
                        val vm: ParentViewModel = viewModel { container.parentViewModel() }
                        val state by vm.uiState.collectAsStateWithLifecycle()
                        ParentModeScreen(state = state, actions = vm, onClose = onClose)
                    },
                    checkFlow = { profileId, onExit -> CheckFlowRoute(container, profileId, onExit) },
                    review = { profileId, subject, play, onExit ->
                        ReviewRoute(container, profileId, subject, play, onExit)
                    },
                    addLesson = { profileId, onExit -> AddLessonRoute(container, profileId, onExit) },
                    rewards = { profileId, onExit -> RewardsRoute(container, profileId, onExit) },
                    lookPicker = { profileId, onExit -> LookRoute(container, profileId, onExit) },
                    aiTest = { onBack ->
                        val vm: AiTestViewModel = viewModel { AiTestViewModel(container) }
                        AiTestScreen(viewModel = vm, onBack = onBack)
                    },
                    today = date,
                )
            }
        }
    }
}

/**
 * Builds the ViewModel for one check session and shows the flow.
 * System Back asks first, so a child does not lose a session by mistake. The data stays saved.
 */
@Composable
private fun CheckFlowRoute(container: AppContainer, profileId: String, onExit: () -> Unit) {
    val vm: CheckFlowViewModel = viewModel(key = "check-$profileId") { container.checkFlowViewModel(profileId) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var askExit by remember { mutableStateOf(false) }
    val finished = state.step is CheckStep.Summary
    BackHandler(enabled = !finished) { askExit = true }
    CheckFlowScreen(state = state, actions = vm, events = vm.events, onExit = onExit)
    if (askExit) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("Dừng bài này?") },
            text = { Text("Những gì em đã làm vẫn được lưu lại.") },
            confirmButton = { TextButton(onClick = onExit) { Text("Dừng") } },
            dismissButton = { TextButton(onClick = { askExit = false }) { Text("Làm tiếp") } },
        )
    }
}

/**
 * Builds the ViewModel for adding one lesson and shows the screen.
 * System Back asks first, until the lesson is sent. "Dừng" deletes the draft and its photos.
 */
@Composable
private fun AddLessonRoute(container: AppContainer, profileId: String, onExit: () -> Unit) {
    val vm: AddLessonViewModel = viewModel(key = "add-lesson-$profileId") { container.addLessonViewModel(profileId) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var askExit by remember { mutableStateOf(false) }
    val sent = state.step is AddLessonStep.Sent
    BackHandler(enabled = !sent) { askExit = true }
    AddLessonScreen(state = state, actions = vm, onExit = onExit)
    if (askExit && !sent) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("Dừng thêm bài?") },
            text = { Text("Các trang em đã chụp sẽ không được gửi cho anh/chị.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        askExit = false
                        vm.onCancel()
                        onExit()
                    },
                ) { Text("Dừng") }
            },
            dismissButton = { TextButton(onClick = { askExit = false }) { Text("Làm tiếp") } },
        )
    }
}

/**
 * Builds the ViewModel for one review session and shows it.
 * System Back asks first while there are questions. The answers so far stay saved.
 * [subject]: only that subject ("Ôn Tiếng Anh", §19). Null = all subjects.
 * [play]: Xếp hình on those same cards. The key has the subject and the mode, so the sessions
 * never share a ViewModel.
 */
@Composable
private fun ReviewRoute(
    container: AppContainer,
    profileId: String,
    subject: Subject?,
    play: Boolean,
    onExit: () -> Unit,
) {
    val mode = if (play) "play" else "study"
    val vm: ReviewViewModel = viewModel(key = "review-$profileId-${subject ?: "all"}-$mode") {
        container.reviewViewModel(profileId, subject)
    }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var askExit by remember { mutableStateOf(false) }
    // Nothing to lose while loading, when nothing is due, or after the summary.
    val asks = when (state.step) {
        ReviewStep.Loading, ReviewStep.NothingDue, is ReviewStep.Summary -> false
        else -> true
    }
    BackHandler(enabled = asks) { askExit = true }
    if (play) {
        val playVm: PlayViewModel = viewModel(key = "play-$profileId") { PlayViewModel() }
        PlayReviewScreen(state = state, actions = vm, playModel = playVm, onExit = onExit)
    } else {
        ReviewScreen(state = state, actions = vm, onExit = onExit)
    }
    if (askExit && asks) {
        AlertDialog(
            onDismissRequest = { askExit = false },
            title = { Text("Dừng ôn bài?") },
            text = { Text("Những câu em đã làm vẫn được lưu lại.") },
            confirmButton = { TextButton(onClick = onExit) { Text("Dừng") } },
            dismissButton = { TextButton(onClick = { askExit = false }) { Text("Làm tiếp") } },
        )
    }
}

/** Builds the ViewModel for the rewards screen of one child and shows it. Nothing to lose on Back. */
@Composable
private fun RewardsRoute(container: AppContainer, profileId: String, onExit: () -> Unit) {
    val vm: RewardsViewModel = viewModel(key = "rewards-$profileId") { container.rewardsViewModel(profileId) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    RewardsScreen(state = state, actions = vm, onBack = onExit)
}

/** Builds the ViewModel of the friend picker and shows it. Closes after a saved choice. */
@Composable
private fun LookRoute(container: AppContainer, profileId: String, onExit: () -> Unit) {
    val vm: LookViewModel = viewModel(key = "look-$profileId") { container.lookViewModel(profileId) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val currentOnExit by rememberUpdatedState(onExit)
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                LookEvent.Saved -> currentOnExit()
            }
        }
    }
    LookPickerScreen(state = state, actions = vm, onBack = onExit)
}

/** How long Home waits before it asks the server again for the profiles (first start only). */
private const val PROFILE_RETRY_MS = 5_000L

// The same scrims as androidx.activity's default for the navigation bar (3-button mode).
private val NAV_BAR_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val NAV_BAR_DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
