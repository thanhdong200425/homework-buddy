package com.dong.homeworkbuddy.feature.profile

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.BuildConfig
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.KidLook
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.ui.BouncyBox
import com.dong.homeworkbuddy.ui.KidAvatar
import com.dong.homeworkbuddy.ui.shades
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.Sky
import com.dong.homeworkbuddy.ui.theme.SkyBackground
import com.dong.homeworkbuddy.ui.theme.SkyStyle
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import kotlinx.coroutines.launch
/**
 * The home screen ("floating islands", docs/design/icon-splash-welcome-ideas-v2.html, direction A).
 * The owl greets the children at the top. Each child stands on a floating island with their friend.
 * The sky itself is drawn by AppNavigation (SkyStyle.FULL).
 * @param profiles null while loading.
 * @param streaks the streak of each child by profile id. A missing child shows no streak pill.
 * @param onOpenParent parent mode. Opens after holding the title for 3 seconds, not on a normal tap.
 * @param onOpenTech the technical test screen. The button shows only in debug builds.
 * @param waitingForServer true while the first start waits for the server (shows a Wi-Fi hint).
 */
@Composable
fun ProfileChooserScreen(
    profiles: List<KidProfile>?,
    onPick: (KidProfile) -> Unit,
    onOpenParent: () -> Unit,
    onOpenTech: () -> Unit,
    modifier: Modifier = Modifier,
    streaks: Map<String, StreakInfo> = emptyMap(),
    waitingForServer: Boolean = false,
    showTechButton: Boolean = BuildConfig.DEBUG,
) {
    Box(modifier.fillMaxSize().padding(KidSize.ScreenPadding)) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Greeting(onOpenParent)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    profiles == null -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(96.dp), strokeWidth = 8.dp)
                        // First start after a (re)install: the profiles come from the server.
                        if (waitingForServer) {
                            Bubble {
                                Text(
                                    "Đang kết nối máy chủ. Em nhờ anh/chị kiểm tra Wi-Fi nhé.",
                                    style = MaterialTheme.typography.headlineSmall,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }

                    profiles.isEmpty() -> Bubble {
                        Text(
                            "Chưa có hồ sơ nào. Em nhờ anh/chị tạo nhé.",
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                        )
                    }

                    else -> Row(
                        horizontalArrangement = Arrangement.spacedBy(72.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        profiles.forEachIndexed { index, profile ->
                            KidIsland(profile, streaks[profile.id], index, onClick = { onPick(profile) })
                        }
                    }
                }
            }
        }
        if (showTechButton) {
            KidButton(
                text = "Kiểm tra kỹ thuật",
                onClick = onOpenTech,
                style = KidButtonStyle.Text,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/** The owl and its speech bubble. Holding the bubble text opens parent mode ([HoldToOpenTitle]). */
@Composable
private fun Greeting(onOpenParent: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        OwlCharacter(Mood.IDLE, Modifier.size(GREETING_OWL))
        Bubble { HoldToOpenTitle(onOpen = onOpenParent) }
    }
}

/** A white "chunky" bubble with a soft blue edge under it. */
@Composable
private fun Bubble(content: @Composable () -> Unit) {
    Box(Modifier.padding(bottom = 6.dp)) {
        Box(
            Modifier.matchParentSize().offset(y = 6.dp).clip(BUBBLE_SHAPE).background(Sky.CardEdge),
        )
        Box(
            Modifier.clip(BUBBLE_SHAPE).background(Color.White).padding(horizontal = 36.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

/** How long the adult must hold the title to open parent mode. */
private const val PARENT_HOLD_MS = 3_000

/**
 * The title. Holding it for [PARENT_HOLD_MS] calls [onOpen]. A small ring fills while the finger is down,
 * so the adult knows to keep holding. Lifting the finger (or moving it off the title) resets the ring.
 * - Why 3 seconds: a child taps or holds for a short time, so a normal tap never opens parent mode.
 * - The PIN screen is still the real lock. This only hides the entry.
 */
@Composable
private fun HoldToOpenTitle(onOpen: () -> Unit) {
    val currentOnOpen by rememberUpdatedState(onOpen)
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    Box(
        modifier = Modifier.pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    val hold = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(durationMillis = PARENT_HOLD_MS, easing = LinearEasing))
                        currentOnOpen()
                    }
                    tryAwaitRelease()
                    hold.cancel()
                    scope.launch { progress.snapTo(0f) }
                },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Text(GREETING, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
        if (progress.value > 0f) {
            // Outside the text, on the right, so the title does not move.
            CircularProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.align(Alignment.CenterEnd).offset(x = 64.dp).size(40.dp),
                strokeWidth = 4.dp,
            )
        }
    }
}

/** The greeting in the owl's bubble. */
internal const val GREETING = "Chào các em! Ai học trước nào?"

private val GREETING_OWL = 150.dp
private val BUBBLE_SHAPE = RoundedCornerShape(32.dp)
private val AVATAR = 196.dp
private val ISLAND_WIDTH = 340.dp
private val ISLAND_HEIGHT = 150.dp

/** How far the friend sinks into the island's grass. */
private val AVATAR_OVERLAP = 34.dp

// The island colors (grass, earth). The same as the mockup.
private val Grass = Color(0xFF7BD389)
private val GrassTop = Color(0xFF95E3A1)
private val Earth = Color(0xFFC98B5B)
private val EarthShade = Color(0xFFA86E42)
private val FlowerPink = Color(0xFFFF9DB0)
private val FlowerYellow = Color(0xFFFFD25E)
private val StreakOrange = Color(0xFFFF7A45)

/** Each island floats with its own timing, so the two children do not move together. */
private val BOB_MS = listOf(3_200, 3_600, 3_400, 3_800)

/**
 * One child: the friend on a floating island, the nickname and grade, and the streak.
 * The whole island is one button: a spring press and haptic feedback (BouncyBox).
 */
@Composable
private fun KidIsland(profile: KidProfile, streak: StreakInfo?, index: Int, onClick: () -> Unit) {
    val bob = rememberBob(BOB_MS[index % BOB_MS.size])
    BouncyBox(
        onClick = onClick,
        modifier = Modifier
            .width(ISLAND_WIDTH)
            .graphicsLayer { translationY = bob.value * 8.dp.toPx() }
            .semantics(mergeDescendants = true) {},
        onClickLabel = "Vào học",
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.TopCenter) {
                Island(Modifier.padding(top = AVATAR - AVATAR_OVERLAP).size(ISLAND_WIDTH, ISLAND_HEIGHT))
                val edge = profile.look?.color?.shades?.edge ?: Sky.CardEdge
                Box(Modifier.padding(bottom = 6.dp)) {
                    Box(Modifier.matchParentSize().offset(y = 6.dp).clip(CircleShape).background(edge))
                    KidAvatar(profile.look, profile.nickname, AVATAR)
                }
            }
            Spacer(Modifier.height(4.dp))
            // The pill may be wider than the island, so a long name and "Lớp N" stay on one line.
            // Why: on the real tablet a long nickname pushed "Lớp 4" onto two lines.
            Pill(Color.White, modifier = Modifier.wrapContentWidth(unbounded = true)) {
                Text(profile.nickname, style = MaterialTheme.typography.headlineMedium, maxLines = 1, softWrap = false)
                Text(
                    "  ·  Lớp ${profile.grade}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (streak != null && streak.days > 0) {
                Spacer(Modifier.height(10.dp))
                Pill(StreakOrange, verticalPadding = 6.dp) {
                    Text(
                        "🔥 ${streak.days} ngày",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun Pill(
    color: Color,
    modifier: Modifier = Modifier,
    verticalPadding: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    Row(
        modifier
            .clip(CircleShape).background(color).padding(horizontal = 28.dp, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** 0 → -1 → 0 (a small move up and back), slowly. Stands still with the system "remove animations" setting on, and in previews. */
@Composable
private fun rememberBob(periodMs: Int): State<Float> {
    val still = LocalInspectionMode.current || !ValueAnimator.areAnimatorsEnabled()
    if (still) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "island").animateFloat(
        initialValue = 0f,
        targetValue = -1f,
        animationSpec = infiniteRepeatable(tween(periodMs / 2, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bob",
    )
}

/** The floating island: earth below, grass on top, two small flowers. Drawn on a 260 × 120 grid. */
@Composable
private fun Island(modifier: Modifier) {
    Canvas(modifier) {
        val sx = size.width / 260f
        val sy = size.height / 120f
        val earth = Path().apply {
            moveTo(10 * sx, 40 * sy)
            quadraticTo(130 * sx, 10 * sy, 250 * sx, 40 * sy)
            quadraticTo(240 * sx, 70 * sy, 200 * sx, 80 * sy)
            quadraticTo(170 * sx, 118 * sy, 130 * sx, 118 * sy)
            quadraticTo(90 * sx, 118 * sy, 60 * sx, 80 * sy)
            quadraticTo(20 * sx, 70 * sy, 10 * sx, 40 * sy)
            close()
        }
        val shade = Path().apply {
            moveTo(60 * sx, 80 * sy)
            quadraticTo(90 * sx, 118 * sy, 130 * sx, 118 * sy)
            quadraticTo(170 * sx, 118 * sy, 200 * sx, 80 * sy)
            quadraticTo(160 * sx, 92 * sy, 130 * sx, 92 * sy)
            quadraticTo(100 * sx, 92 * sy, 60 * sx, 80 * sy)
            close()
        }
        drawPath(earth, Earth)
        drawPath(shade, EarthShade)
        drawOval(Grass, topLeft = Offset(8 * sx, 14 * sy), size = Size(244 * sx, 48 * sy))
        drawOval(GrassTop, topLeft = Offset(18 * sx, 16 * sy), size = Size(224 * sx, 34 * sy))
        drawCircle(FlowerPink, radius = 6 * sx, center = Offset(36 * sx, 32 * sy))
        drawCircle(FlowerYellow, radius = 6 * sx, center = Offset(224 * sx, 31 * sy))
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ProfileChooserPreview() {
    HomeworkBuddyTheme {
        SkyBackground(SkyStyle.FULL)
        ProfileChooserScreen(
            profiles = listOf(
                KidProfile("1", "Bé lớp 2", 2, KidLook(KidAnimal.TIGER, KidColor.YELLOW)),
                KidProfile("2", "Bé lớp 4", 4),
            ),
            streaks = mapOf("1" to StreakInfo(5, doneToday = false)),
            onPick = {},
            onOpenParent = {},
            onOpenTech = {},
            showTechButton = true,
        )
    }
}
