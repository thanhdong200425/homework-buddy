package com.dong.homeworkbuddy.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.character.StreakInfo

// M4: the owl and the streak on the child screens. The owl drawing itself is in OwlCharacter.kt.

/** Owl sizes on the screens. */
object OwlSize {
    /** KidMenu: the big owl next to the 3 choices. */
    val Menu = 280.dp

    /** The small owl in a corner of the check, review and add-lesson flows. */
    val Corner = 104.dp

    /** A Summary step without a streak celebration (HAPPY). */
    val Summary = 160.dp

    /** A Summary step with the streak celebration (CHEER). */
    val Cheer = 200.dp
}

/** Space between the screen edge and the owl on steps where it sits in [CornerOwlBox]. */
private val CORNER_PADDING = 24.dp

/** The small owl. It has no click action, so a tap on it never does anything. */
@Composable
fun CornerOwl(mood: Mood, modifier: Modifier = Modifier) {
    OwlCharacter(mood, modifier.size(OwlSize.Corner))
}

/**
 * A full-screen step with the small owl in the top-start corner.
 * Use it only for steps with centered content (waiting, errors, "sent"), so the owl covers nothing.
 */
@Composable
fun CornerOwlBox(mood: Mood, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize()) {
        content()
        CornerOwl(mood, Modifier.align(Alignment.TopStart).padding(CORNER_PADDING))
    }
}

/** True while the on-screen keyboard is open. Steps with a text field hide the small owl then. */
@Composable
fun keyboardOpen(): Boolean {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    // derivedStateOf: the caller recomposes only when the answer changes, not on every frame of the
    // keyboard animation.
    val open by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    return open
}

// ---------- Streak on KidMenu ----------

/** The streak text on KidMenu. [title] is null while there is no streak yet. */
data class StreakLines(val title: String?, val message: String)

/** Shown under the streak: the streak rule skips Saturday and Sunday (StreakCalculator). */
const val STREAK_WEEKEND_NOTE = "Thứ Bảy, Chủ nhật nghỉ không bị mất chuỗi."

fun streakLines(streak: StreakInfo): StreakLines = when {
    streak.doneToday -> StreakLines(streakTitle(streak.days), "Hôm nay em đã học rồi, giỏi lắm!")
    streak.days > 0 -> StreakLines(streakTitle(streak.days), "Hôm nay làm 1 bài để giữ chuỗi nhé!")
    else -> StreakLines(title = null, message = "Hôm nay làm 1 bài để bắt đầu chuỗi nhé!")
}

/** What 🔊 reads on KidMenu. No emoji: a voice reads "🔥" badly or not at all. */
fun streakSpeech(streak: StreakInfo): String {
    val lines = streakLines(streak)
    val title = if (lines.title != null) "Chuỗi ${streak.days} ngày." else null
    return listOfNotNull(title, lines.message, STREAK_WEEKEND_NOTE).joinToString(" ")
}

private fun streakTitle(days: Int) = "🔥 Chuỗi $days ngày"

// ---------- Celebration on Summary ----------

/** The big line of the celebration card, for example "🔥 Chuỗi 5 ngày!". */
fun celebrationTitle(celebration: StreakCelebration): String = "🔥 Chuỗi ${celebration.days} ngày!"

/** The extra praise on a milestone day (StreakMilestones.DAYS). Null on other days. */
fun celebrationPraise(celebration: StreakCelebration): String? =
    if (celebration.milestone) "Tuyệt vời! Em đã học ${celebration.days} ngày liền!" else null

/** What 🔊 reads on the celebration card. No emoji, like [streakSpeech]. */
fun celebrationSpeech(celebration: StreakCelebration): String =
    listOfNotNull("Chuỗi ${celebration.days} ngày!", celebrationPraise(celebration)).joinToString(" ")

/**
 * The top of a Summary step.
 * - With a [celebration]: a bigger owl ([mood] is CHEER) next to the "🔥 Chuỗi N ngày!" card.
 * - Without one: only the owl ([mood] is HAPPY).
 */
@Composable
fun SummaryOwl(mood: Mood, celebration: StreakCelebration?, speaker: Speaker, modifier: Modifier = Modifier) {
    if (celebration == null) {
        OwlCharacter(mood, modifier.size(OwlSize.Summary))
        return
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        OwlCharacter(mood, Modifier.size(OwlSize.Cheer))
        CelebrationCard(celebration, speaker)
    }
}

@Composable
private fun CelebrationCard(celebration: StreakCelebration, speaker: Speaker) {
    val colors = MaterialTheme.colorScheme
    val praise = celebrationPraise(celebration)
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer,
        ),
        border = BorderStroke(3.dp, colors.secondary),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(celebrationTitle(celebration), style = MaterialTheme.typography.displaySmall)
                if (praise != null) Text(praise, style = MaterialTheme.typography.titleLarge)
            }
            SpeakButton(celebrationSpeech(celebration), speaker)
        }
    }
}
