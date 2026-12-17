package com.dong.homeworkbuddy.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import com.dong.homeworkbuddy.feature.character.StreakInfo
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.review.ReviewAvailability
import com.dong.homeworkbuddy.feature.review.ReviewLimits
import com.dong.homeworkbuddy.feature.reward.RewardGrant
import com.dong.homeworkbuddy.feature.reward.RewardMenuInfo
import com.dong.homeworkbuddy.feature.reward.RewardTexts
import com.dong.homeworkbuddy.feature.reward.rewardPopupLine
import com.dong.homeworkbuddy.feature.reward.rewardsButtonText
import com.dong.homeworkbuddy.ui.ChunkyBox
import com.dong.homeworkbuddy.ui.KidAvatar
import com.dong.homeworkbuddy.ui.OwlSize
import com.dong.homeworkbuddy.ui.STREAK_WEEKEND_NOTE
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.shades
import com.dong.homeworkbuddy.ui.streakLines
import com.dong.homeworkbuddy.ui.streakSpeech
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.Sky
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import java.time.LocalDate

private const val NOTHING_DUE_TEXT = "Hôm nay chưa có câu cần ôn"

/**
 * Left column on the Tab S10 FE. The row under the back button is about 1224 dp wide
 * (1316 − 2 × 32 padding − 28 gap). 0.26 of that is about 318 dp, enough for the 280 dp owl.
 */
private const val LEFT_COLUMN_WEIGHT = 0.26f

private const val RIGHT_COLUMN_WEIGHT = 0.74f

/** Compact photo cards under the review row. */
private val PHOTO_CARD_HEIGHT = 124.dp

/** Teal edge, so Xếp hình does not look like "Ôn bài" (green) or "Ôn Tiếng Anh" (purple). */
private val PLAY_EDGE = Color(0xFF7ED9D0)

private val CHECK_EDGE = Color(0xFFBFD9FF)

private val ADD_EDGE = Color(0xFFFFE0A6)

/**
 * The owl is smaller when the rewards button is under the streak.
 * Why: owl + streak + button must fit the 823 dp tall screen, also with a 2-line streak message.
 */
private val OWL_WITH_REWARDS = 216.dp

/**
 * The child's menu after picking a profile.
 * The owl and the streak sit in the left column. On the right, "Ôn bài & Chơi" is a row of large cards
 * (Ôn bài, Ôn Tiếng Anh when there is English, and Xếp hình). "Chụp bài" is two compact cards under that.
 * @param profile null while loading.
 * @param reviewAvailability the upcoming review for this child. Null while loading.
 * @param englishAvailability the same for English lessons only (§19). The "🇬🇧 Ôn Tiếng Anh" card shows only
 *   when it has cards or all its cards were skipped ([englishCardCount]). Null: no card.
 * @param onEnglishReview opens an English-only review session.
 * @param onPlay opens Xếp hình: the same due cards as "Ôn bài", with the block board. The card stays off
 *   while the count is loading or when there is no question today (also when every due card was skipped).
 * @param streak the child's streak. Null while loading or when it could not be loaded: then no streak line.
 * @param rewards the child's earned rewards. Null while loading or when they could not be loaded.
 *   The "🎁 Phần thưởng (n)" button shows only when the child has at least one (used or not).
 *   A popup shows the rewards in [RewardMenuInfo.newOnes].
 * @param onRewards opens the rewards screen.
 * @param onNewRewardsSeen the child closed the popup ([Xem phần thưởng] or [Đóng]): mark them as seen.
 * @param onBack back to the profile chooser.
 * @param onChangeLook opens the friend picker ("Đổi bạn", server/CONTRACT.md §20).
 */
@Composable
fun KidMenuScreen(
    profile: KidProfile?,
    reviewAvailability: ReviewAvailability?,
    streak: StreakInfo?,
    rewards: RewardMenuInfo?,
    onCheck: () -> Unit,
    onReview: () -> Unit,
    onAddLesson: () -> Unit,
    onRewards: () -> Unit,
    onNewRewardsSeen: () -> Unit,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    englishAvailability: ReviewAvailability? = null,
    onEnglishReview: () -> Unit = {},
    onChangeLook: () -> Unit = {},
) {
    val speaker = rememberSpeaker()
    val greeting = if (profile == null) "Em muốn làm gì?" else "Chào ${profile.nickname}! Em muốn làm gì?"
    Column(modifier.fillMaxSize().padding(KidSize.ScreenPadding)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KidButton(
                text = "Quay lại",
                onClick = onBack,
                style = KidButtonStyle.Text,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
            )
            Spacer(Modifier.weight(1f))
            if (profile != null) ChangeLookButton(profile, onChangeLook)
        }
        // Below "Quay lại": owl on the left, the two groups on the right.
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            OwlPanel(
                streak,
                rewards,
                onRewards,
                speaker,
                Modifier.weight(LEFT_COLUMN_WEIGHT).fillMaxHeight(),
            )
            Column(
                Modifier.weight(RIGHT_COLUMN_WEIGHT).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        greeting,
                        style = MaterialTheme.typography.displaySmall,
                        textAlign = TextAlign.Start,
                        // fill = false: a long nickname wraps, and 🔊 keeps its place.
                        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    )
                    SpeakButton(greeting, speaker)
                }
                SectionLabel("Ôn bài & Chơi")
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ReviewCard(reviewAvailability, onReview, Modifier.weight(1f).fillMaxHeight())
                    englishCardCount(englishAvailability)?.let { count ->
                        EnglishReviewCard(count, onEnglishReview, Modifier.weight(1f).fillMaxHeight())
                    }
                    PlayCard(reviewAvailability, onPlay, Modifier.weight(1f).fillMaxHeight())
                }
                SectionLabel("Chụp bài")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PhotoCard(
                        emoji = "📝",
                        title = "Kiểm tra bài tập",
                        note = "Chụp bài em đã làm",
                        color = CHECK_EDGE,
                        onClick = onCheck,
                        modifier = Modifier.weight(1f),
                    )
                    PhotoCard(
                        emoji = "📚",
                        title = "Thêm bài mới",
                        note = "Chụp bài học trong sách",
                        color = ADD_EDGE,
                        onClick = onAddLesson,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    val newOnes = rewards?.newOnes.orEmpty()
    if (newOnes.isNotEmpty()) {
        NewRewardsDialog(
            newOnes = newOnes,
            onOpen = {
                onNewRewardsSeen()
                onRewards()
            },
            onClose = onNewRewardsSeen,
        )
    }
}

/**
 * The big owl and, under it, the streak and the rewards button. HAPPY when the child has finished a
 * session today.
 */
@Composable
private fun OwlPanel(
    streak: StreakInfo?,
    rewards: RewardMenuInfo?,
    onRewards: () -> Unit,
    speaker: Speaker,
    modifier: Modifier = Modifier,
) {
    val mood = if (streak?.doneToday == true) Mood.HAPPY else Mood.IDLE
    val showRewards = rewards != null && rewards.total > 0
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        OwlCharacter(mood, Modifier.size(if (showRewards) OWL_WITH_REWARDS else OwlSize.Menu))
        if (streak != null) StreakCard(streak, speaker)
        if (showRewards) {
            KidButton(
                text = rewardsButtonText(rewards.unused),
                onClick = onRewards,
                style = KidButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * "🎉 Em nhận được phần thưởng!" with one line per new reward. Both buttons mark them as seen.
 * - A tap outside does not close it, so the child does not miss it by mistake. System Back = [Đóng].
 */
@Composable
private fun NewRewardsDialog(newOnes: List<RewardGrant>, onOpen: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(RewardTexts.POPUP_TITLE) },
        text = {
            // Many new rewards at once are rare. Scroll instead of growing past the screen.
            Column(
                modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                newOnes.forEach { Text(rewardPopupLine(it), style = MaterialTheme.typography.titleLarge) }
            }
        },
        confirmButton = { KidButton(text = RewardTexts.POPUP_OPEN, onClick = onOpen) },
        dismissButton = { KidButton(text = RewardTexts.POPUP_CLOSE, onClick = onClose, style = KidButtonStyle.Text) },
    )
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
            // The title uses the full width. 🔊 sits with the message, so "Chuỗi 100 ngày"
            // stays on one line in the narrow left column.
            if (lines.title != null) {
                Text(lines.title, style = MaterialTheme.typography.headlineSmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    lines.message,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                SpeakButton(speech, speaker)
            }
            Text(
                STREAK_WEEKEND_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReviewCard(availability: ReviewAvailability?, onReview: () -> Unit, modifier: Modifier = Modifier) {
    // A session has at most ReviewLimits.MAX_CARDS questions, so the card shows that many at most.
    val count = availability?.count?.coerceAtMost(ReviewLimits.MAX_CARDS)
    val allSkipped = availability?.allSkipped == true
    MenuCard(
        emoji = "🧠",
        title = "Ôn bài",
        note = when {
            count == null -> null
            count == 0 -> NOTHING_DUE_TEXT
            else -> "Hôm nay có $count câu"
        },
        color = Color(0xFFB5E6C2),
        onClick = onReview,
        enabled = allSkipped || (count != null && count > 0),
        loading = count == null,
        modifier = modifier,
    )
}

/**
 * The count on the "🇬🇧 Ôn Tiếng Anh" card (at most [ReviewLimits.MAX_CARDS]), or null when the card is hidden:
 * while loading, or with no English card today. All English cards skipped by the parent: 0, and the card
 * still opens (the session consumes the skips, §17), like "Ôn bài".
 */
internal fun englishCardCount(availability: ReviewAvailability?): Int? {
    if (availability == null) return null
    if (availability.count <= 0 && !availability.allSkipped) return null
    return availability.count.coerceIn(0, ReviewLimits.MAX_CARDS)
}

/** "🇬🇧 Ôn Tiếng Anh": an English-only review session (§19). Same look as "Ôn bài". */
@Composable
private fun EnglishReviewCard(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    MenuCard(
        emoji = "🇬🇧",
        title = "Ôn Tiếng Anh",
        note = if (count == 0) NOTHING_DUE_TEXT else "Hôm nay có $count câu",
        color = Color(0xFFD3C9FF), // the chunky edge under the white card, as strong as the other cards
        onClick = onClick,
        modifier = modifier,
    )
}

/** The child's friend and "Đổi bạn" (or "Chọn bạn" before the first pick), top right. */
@Composable
private fun ChangeLookButton(profile: KidProfile, onClick: () -> Unit) {
    ChunkyBox(
        onClick = onClick,
        color = Color.White,
        edge = profile.look?.color?.shades?.edge ?: Sky.CardEdge,
        shape = CircleShape,
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = 28.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KidAvatar(profile.look, profile.nickname, 64.dp)
            Text(
                if (profile.look == null) "Chọn bạn" else "Đổi bạn",
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** The darker bottom edge under the white menu cards. */
private val CARD_EDGE = 8.dp

/**
 * How many questions the "Xếp hình" tile shows, or null while that number is loading.
 * The tile turns on only when this is greater than 0. A day whose due cards were all skipped is 0:
 * "Ôn bài" still opens (it consumes the skips), and the game has no question to ask.
 * The count is at most one review session, same as the "Ôn bài" card.
 */
internal fun playQuestionCount(availability: ReviewAvailability?): Int? {
    if (availability == null) return null
    return availability.count.coerceIn(0, ReviewLimits.MAX_CARDS)
}

/** A short label above one group of cards. Quiet, so the cards stay the focus. */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp),
    )
}

/**
 * "Xếp hình" in the same row as the review cards. It opens the block game on today's due cards
 * (the same list as "Ôn bài", every subject). It does not open "Ôn bài" and it does not ask which mode.
 */
@Composable
private fun PlayCard(availability: ReviewAvailability?, onPlay: () -> Unit, modifier: Modifier = Modifier) {
    val count = playQuestionCount(availability)
    MenuCard(
        emoji = "🧩",
        title = "Xếp hình",
        note = when {
            count == null -> null
            count == 0 -> NOTHING_DUE_TEXT
            else -> "Hôm nay có $count câu\nĐúng 1 câu được 3 khối"
        },
        color = PLAY_EDGE,
        onClick = onPlay,
        enabled = count != null && count > 0,
        loading = count == null,
        modifier = modifier,
    )
}

/** A photo action: emoji on the left, title and note on the right. */
@Composable
private fun PhotoCard(
    emoji: String,
    title: String,
    note: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MenuBar(
        emoji = emoji,
        title = title,
        note = note,
        color = color,
        onClick = onClick,
        modifier = modifier.height(PHOTO_CARD_HEIGHT),
    )
}

/**
 * A wide bar: emoji and title on one line, with a chunky edge.
 */
@Composable
private fun MenuBar(
    emoji: String,
    title: String,
    note: String?,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Box(modifier.padding(bottom = CARD_EDGE)) {
        if (enabled) {
            Box(
                Modifier.matchParentSize().offset(y = CARD_EDGE).clip(MaterialTheme.shapes.extraLarge)
                    .background(color),
            )
        }
        Card(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(
                containerColor = Color.White,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp, disabledElevation = 0.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp)
                    .alpha(if (enabled || loading) 1f else 0.7f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(emoji, fontSize = 56.sp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall)
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 4.dp)
                    } else if (note != null) {
                        Text(
                            note,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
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
    // White card on the sky, with [color] as a chunky edge under it (docs/design, direction A).
    // Height comes from [modifier], so 2 or 3 cards in the review row stay the same size.
    Box(modifier.padding(bottom = CARD_EDGE)) {
        if (enabled) {
            Box(
                Modifier.matchParentSize().offset(y = CARD_EDGE).clip(MaterialTheme.shapes.extraLarge)
                    .background(color),
            )
        }
        Card(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(
                containerColor = Color.White,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp, disabledElevation = 0.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 20.dp)
                    .alpha(if (enabled || loading) 1f else 0.7f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(emoji, fontSize = 88.sp)
                Spacer(Modifier.height(12.dp))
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
}

@Composable
private fun PreviewMenu(
    profile: KidProfile?,
    dueCount: Int?,
    streak: StreakInfo?,
    rewards: RewardMenuInfo? = RewardMenuInfo(0, 0, emptyList()),
    englishCount: Int? = null,
) {
    HomeworkBuddyTheme {
        KidMenuScreen(
            profile,
            dueCount?.let { ReviewAvailability(it) },
            streak,
            rewards,
            onCheck = {},
            onReview = {},
            onAddLesson = {},
            onRewards = {},
            onNewRewardsSeen = {},
            onBack = {},
            onPlay = {},
            englishAvailability = englishCount?.let { ReviewAvailability(it) },
        )
    }
}

private val PREVIEW_REWARD = RewardGrant("g1", "🍦", "Ăn kem", 3, LocalDate.of(2026, 11, 12), usedAt = null)

/** No streak yet and nothing done today. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuPreview() = PreviewMenu(KidProfile("p1", "Bé lớp 2", 2), dueCount = 7, StreakInfo(0, false))

/** English cards today: "Ôn Tiếng Anh" joins Ôn bài and Xếp hình. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuEnglishPreview() = PreviewMenu(
    KidProfile("p2", "Bé lớp 4", 4),
    dueCount = 7,
    StreakInfo(days = 4, doneToday = false),
    englishCount = 3,
)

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

/** Two unused rewards: the button under the streak, and a smaller owl. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuRewardsPreview() = PreviewMenu(
    KidProfile("p1", "Bé lớp 2", 2),
    dueCount = 3,
    StreakInfo(days = 3, doneToday = false),
    RewardMenuInfo(unused = 2, total = 3, newOnes = emptyList()),
)

/** A reward that just came: the popup. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuNewRewardPreview() = PreviewMenu(
    KidProfile("p1", "Bé lớp 2", 2),
    dueCount = 3,
    StreakInfo(days = 3, doneToday = true),
    RewardMenuInfo(unused = 1, total = 1, newOnes = listOf(PREVIEW_REWARD)),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidMenuLoadingPreview() = PreviewMenu(profile = null, dueCount = null, streak = null, rewards = null)
