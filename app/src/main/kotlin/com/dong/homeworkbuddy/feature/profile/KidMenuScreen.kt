package com.dong.homeworkbuddy.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.review.ReviewLimits
import com.dong.homeworkbuddy.ui.OwlSize
import com.dong.homeworkbuddy.ui.STREAK_WEEKEND_NOTE
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.streakLines
import com.dong.homeworkbuddy.ui.streakSpeech
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW

private const val NOTHING_DUE_TEXT = "Hôm nay chưa có câu cần ôn"

/**
 * The owl and streak column. The 3 choices share the rest: (1252 - 360 - 32 - 2 × 20) / 3 = 273 dp each
 * on the Tab S10 FE (1316 dp wide, minus 2 × 32 dp padding).
 */
private val OWL_PANEL_WIDTH = 360.dp

/**
 * The child's menu after picking a profile: check homework, review, or add a new lesson.
 * The big owl and the streak sit on the left of the 3 choices (M4).
 * @param profile null while loading.
 * @param dueCount new or due review items of this child. Null while loading.
 * @param streak the child's streak. Null while loading or when it could not be loaded: then no streak line.
 * @param onBack back to the profile chooser.
 */
@Composable
fun KidMenuScreen(
    profile: KidProfile?,
    dueCount: Int?,
    streak: StreakInfo?,
    onCheck: () -> Unit,
    onReview: () -> Unit,
    onAddLesson: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speaker = rememberSpeaker()
    val greeting = if (profile == null) "Em muốn làm gì?" else "Chào ${profile.nickname}! Em muốn làm gì?"
    Column(modifier.fillMaxSize().padding(KidSize.ScreenPadding)) {
        KidButton(
            text = "Quay lại",
            onClick = onBack,
            style = KidButtonStyle.Text,
            icon = Icons.AutoMirrored.Filled.ArrowBack,
        )
        // The rest is centered in the space below "Quay lại", so it never covers that button.
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                OwlPanel(streak, speaker, Modifier.width(OWL_PANEL_WIDTH))
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(40.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        // Centered also when the Row takes the full width because of the weight below.
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    ) {
                        Text(
                            greeting,
                            style = MaterialTheme.typography.displaySmall,
                            textAlign = TextAlign.Center,
                            // fill = false: a long nickname wraps, and 🔊 keeps its place.
                            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                        )
                        SpeakButton(greeting, speaker)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        MenuCard(
                            emoji = "📝",
                            title = "Kiểm tra bài tập",
                            note = "Chụp bài em đã làm",
                            color = Color(0xFFDCE7FF),
                            onClick = onCheck,
                            modifier = Modifier.weight(1f),
                        )
                        ReviewCard(dueCount, onReview, Modifier.weight(1f))
                        MenuCard(
                            emoji = "📚",
                            title = "Thêm bài mới",
                            note = "Chụp bài học trong sách",
                            color = Color(0xFFFFEBC2),
                            onClick = onAddLesson,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** The big owl and, under it, the streak. HAPPY when the child has finished a session today. */
@Composable
private fun OwlPanel(streak: StreakInfo?, speaker: Speaker, modifier: Modifier = Modifier) {
    val mood = if (streak?.doneToday == true) Mood.HAPPY else Mood.IDLE
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        OwlCharacter(mood, Modifier.size(OwlSize.Menu))
        if (streak != null) StreakCard(streak, speaker)
    }
}

/** A flat card (no shadow), so it does not look like a 4th choice. Only 🔊 can be tapped. */
@Composable
private fun StreakCard(streak: StreakInfo, speaker: Speaker) {
    val lines = streakLines(streak)
    val speech = streakSpeech(streak)
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 🔊 sits next to the first line, so the message below can use the full width.
            val firstLine = lines.title ?: lines.message
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    firstLine,
                    style = if (lines.title != null) {
                        MaterialTheme.typography.headlineSmall
                    } else {
                        MaterialTheme.typography.titleMedium
                    },
                    modifier = Modifier.weight(1f),
                )
                SpeakButton(speech, speaker)
            }
            if (lines.title != null) Text(lines.message, style = MaterialTheme.typography.titleMedium)
            Text(
                STREAK_WEEKEND_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReviewCard(dueCount: Int?, onReview: () -> Unit, modifier: Modifier = Modifier) {
    // A session has at most ReviewLimits.MAX_CARDS questions, so the card shows that many at most.
    val count = dueCount?.coerceAtMost(ReviewLimits.MAX_CARDS)
    MenuCard(
        emoji = "🧠",
        title = "Ôn bài",
        note = when {
            count == null -> null
            count == 0 -> NOTHING_DUE_TEXT
            else -> "Hôm nay có $count câu"
        },
        color = Color(0xFFD5F5DF),
        onClick = onReview,
        enabled = count != null && count > 0,
        loading = count == null,
        modifier = modifier,
    )
}

@Composable
private fun MenuCard(
    emoji: String,
    title: String,
    note: String?,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(360.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = color,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp, disabledElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp).alpha(if (enabled || loading) 1f else 0.7f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(emoji, fontSize = 96.sp)
            Spacer(Modifier.height(16.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            if (loading) {
                CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 4.dp)
            } else if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PreviewMenu(profile: KidProfile?, dueCount: Int?, streak: StreakInfo?) {
    HomeworkBuddyTheme {
        KidMenuScreen(profile, dueCount, streak, onCheck = {}, onReview = {}, onAddLesson = {}, onBack = {})
    }
}

/** No streak yet and nothing done today. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuPreview() = PreviewMenu(KidProfile("p1", "Bé lớp 2", 2), dueCount = 7, StreakInfo(0, false))

/** A streak, but nothing done today yet. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuNothingDuePreview() =
    PreviewMenu(KidProfile("p2", "Bé lớp 4", 4), dueCount = 0, StreakInfo(days = 12, doneToday = false))

/** Done today: the owl is HAPPY. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuDoneTodayPreview() =
    PreviewMenu(KidProfile("p1", "Bé lớp 2", 2), dueCount = 3, StreakInfo(days = 100, doneToday = true))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuLoadingPreview() = PreviewMenu(profile = null, dueCount = null, streak = null)
