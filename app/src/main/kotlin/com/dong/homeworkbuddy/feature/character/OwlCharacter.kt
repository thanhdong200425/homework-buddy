package com.dong.homeworkbuddy.feature.character

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.feature.character.owl.ComposeOwlCanvas
import com.dong.homeworkbuddy.feature.character.owl.OwlMotion
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW

/** What a screen reader says for the owl. */
private const val OWL_DESCRIPTION = "Bạn cú"

/**
 * The owl. Its size comes from [modifier] (for example `Modifier.size(320.dp)` on KidMenu,
 * `Modifier.size(120.dp)` in a corner). It draws inside a square, keeps its aspect ratio, and is centered.
 * A change of [mood] blends smoothly into the new animation.
 *
 * - Drawn in code (no image files). The animation values are read in the draw phase, so the owl
 *   redraws every frame but does not recompose.
 * - With the system "remove animations" setting on, it shows a still pose for the mood.
 * - Not clickable and not focusable. A screen reader reads [OWL_DESCRIPTION].
 */
@Composable
fun OwlCharacter(mood: Mood, modifier: Modifier = Modifier) {
    // Previews show the still pose: it shows the idea of each mood better than frame 0 of the loop.
    val inPreview = LocalInspectionMode.current
    val motion = remember {
        OwlMotion(mood, animateAtStart = !inPreview && ValueAnimator.areAnimatorsEnabled())
    }
    val canvas = remember { ComposeOwlCanvas() }
    LaunchedEffect(mood) { motion.changeTo(mood) }
    if (!inPreview) {
        LaunchedEffect(motion) { motion.runClock() }
    }
    Canvas(modifier, contentDescription = OWL_DESCRIPTION) {
        canvas.draw(this, motion.pose())
    }
}

private class MoodProvider : PreviewParameterProvider<Mood> {
    override val values = Mood.entries.asSequence()
}

@Preview(widthDp = 360, heightDp = 360, showBackground = true, backgroundColor = 0xFFFFF9F0)
@Composable
private fun OwlMoodPreview(@PreviewParameter(MoodProvider::class) mood: Mood) {
    HomeworkBuddyTheme {
        OwlCharacter(mood, Modifier.size(360.dp))
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true, backgroundColor = 0xFFFFF9F0)
@Composable
private fun OwlAllMoodsPreview() {
    HomeworkBuddyTheme {
        Column(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Mood.entries.forEach { mood ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        OwlCharacter(mood, Modifier.size(230.dp))
                        Text(mood.name, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            // The corner size used during check, review and add-lesson.
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Mood.entries.forEach { mood -> OwlCharacter(mood, Modifier.size(100.dp)) }
            }
        }
    }
}
