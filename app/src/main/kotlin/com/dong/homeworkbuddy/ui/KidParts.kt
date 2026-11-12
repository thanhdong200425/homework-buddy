package com.dong.homeworkbuddy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.ui.theme.KidSize

// Small parts for the M3 child screens (add a lesson, review). The check flow has its own private copies.

/** A big spinner with a short text, for steps where the child waits for the AI. */
@Composable
fun KidWaiting(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
    ) {
        CircularProgressIndicator(Modifier.size(120.dp), strokeWidth = 10.dp)
        Text(text, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
        Text("Em chờ một chút nhé.", style = MaterialTheme.typography.bodyLarge)
    }
}

enum class KidTone { Good, Warning, Neutral }

/** A card with one short message and an optional 🔊 button. */
@Composable
fun KidMessageCard(text: String, tone: KidTone, speaker: Speaker?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val container = when (tone) {
        KidTone.Good -> colors.tertiaryContainer
        KidTone.Warning -> colors.secondaryContainer
        KidTone.Neutral -> colors.surfaceContainerLowest
    }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (speaker != null) SpeakButton(text, speaker)
        }
    }
}

/** One number on a summary screen, for example "3 · Đúng ngay". */
@Composable
fun KidCountCard(label: String, count: Int, color: Color, modifier: Modifier = Modifier) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = color),
        modifier = modifier.widthIn(min = 220.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp).align(Alignment.CenterHorizontally),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("$count", style = MaterialTheme.typography.displayLarge)
            Text(label, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
    }
}
