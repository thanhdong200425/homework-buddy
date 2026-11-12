package com.dong.homeworkbuddy.feature.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.BuildConfig
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import kotlinx.coroutines.launch

/**
 * The home screen: one big card for each child.
 * @param profiles null while loading.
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
    waitingForServer: Boolean = false,
    showTechButton: Boolean = BuildConfig.DEBUG,
) {
    Box(modifier.fillMaxSize().padding(KidSize.ScreenPadding)) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(48.dp),
        ) {
            HoldToOpenTitle(onOpen = onOpenParent)
            when {
                profiles == null -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(96.dp), strokeWidth = 8.dp)
                    // First start after a (re)install: the profiles come from the server.
                    if (waitingForServer) {
                        Text(
                            "Đang kết nối máy chủ. Em nhờ anh/chị kiểm tra Wi-Fi nhé.",
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                profiles.isEmpty() -> Text(
                    "Chưa có hồ sơ nào. Em nhờ anh/chị tạo nhé.",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )

                else -> Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                    profiles.forEachIndexed { index, profile ->
                        ProfileCard(profile, CARD_COLORS[index % CARD_COLORS.size], onClick = { onPick(profile) })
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
        Text("Chào em! Em là ai?", style = MaterialTheme.typography.displayMedium, textAlign = TextAlign.Center)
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

// Each child gets a different color, so they find their card without reading.
private val CARD_COLORS = listOf(Color(0xFFDCE7FF), Color(0xFFFFE3EC), Color(0xFFD5F5DF), Color(0xFFFFEBC2))

@Composable
private fun ProfileCard(profile: KidProfile, color: Color, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.width(360.dp).height(380.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(shape = CircleShape, color = Color.White, modifier = Modifier.size(140.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        profile.nickname.trim().take(1).uppercase().ifEmpty { "?" },
                        fontSize = 72.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(profile.nickname, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
            Text("Lớp ${profile.grade}", style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ProfileChooserPreview() {
    HomeworkBuddyTheme {
        ProfileChooserScreen(
            profiles = listOf(KidProfile("1", "Bé lớp 2", 2), KidProfile("2", "Bé lớp 4", 4)),
            onPick = {},
            onOpenParent = {},
            onOpenTech = {},
            showTechButton = true,
        )
    }
}
