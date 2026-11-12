package com.dong.homeworkbuddy.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW

const val AI_NOTICE_TEXT =
    "Mình là trợ lý AI, không phải người thật. Mình có thể đọc sai, nên em kiểm tra giúp mình nhé!"

/**
 * Shown before every check session (and every review session in M3).
 * Why: Anthropic's rules for products used by children ask the app to say clearly that it is an AI.
 */
@Composable
fun AiNoticeScreen(onContinue: () -> Unit, modifier: Modifier = Modifier) {
    val speaker = rememberSpeaker()
    Box(modifier.fillMaxSize().padding(KidSize.ScreenPadding), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.widthIn(max = 900.dp),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(
                modifier = Modifier.padding(48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                Text("🤖", fontSize = 96.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    // A plain Text node, so TalkBack and UI tests can read the AI notice.
                    // heading(): TalkBack can jump straight to it.
                    Text(
                        AI_NOTICE_TEXT,
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    SpeakButton(AI_NOTICE_TEXT, speaker)
                }
                KidButton(text = "Bắt đầu", onClick = onContinue, modifier = Modifier.widthIn(min = 320.dp))
            }
        }
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AiNoticePreview() {
    HomeworkBuddyTheme { AiNoticeScreen(onContinue = {}) }
}
