package com.dong.homeworkbuddy.feature.reward

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import java.time.Instant
import java.time.LocalDate

/**
 * "Phần thưởng của em": big cards for the rewards the child can still use, and below them the used ones
 * in a lighter style. [Dùng] opens a dialog first, because a used reward is gone (no undo).
 * @param onBack back to KidMenu.
 */
@Composable
fun RewardsScreen(state: RewardsUiState, actions: RewardsActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            KidButton(
                text = "Quay lại",
                onClick = onBack,
                style = KidButtonStyle.Text,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
            )
            Text(
                RewardTexts.SCREEN_TITLE,
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        state.message?.let { MessageCard(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading -> CircularProgressIndicator(
                    Modifier.align(Alignment.Center).size(96.dp),
                    strokeWidth = 8.dp,
                )

                state.unused.isEmpty() && state.used.isEmpty() -> Text(
                    RewardTexts.EMPTY,
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )

                else -> RewardGrid(state, actions)
            }
        }
    }
    state.confirm?.let { ConfirmDialog(it, state.busy, actions) }
}

@Composable
private fun MessageCard(text: String) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
    }
}

@Composable
private fun RewardGrid(state: RewardsUiState, actions: RewardsActions) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 360.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        items(state.unused, key = { it.id }) { grant ->
            UnusedCard(grant, enabled = !state.busy, onUse = { actions.onUse(grant) })
        }
        if (state.used.isNotEmpty()) {
            item(key = USED_HEADER_KEY, span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    RewardTexts.USED_HEADER,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                )
            }
            items(state.used, key = { it.id }) { UsedCard(it) }
        }
    }
}

/** A reward the child can still use: big emoji, the title, when it was earned, and [Dùng]. */
@Composable
private fun UnusedCard(grant: RewardGrant, enabled: Boolean, onUse: () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(grant.emoji, fontSize = 96.sp)
            Text(grant.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                rewardEarnedLine(grant),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            KidButton(
                text = RewardTexts.USE,
                onClick = onUse,
                enabled = enabled,
                style = KidButtonStyle.Positive,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A used reward: smaller, flat and lighter, so the child sees at once that it is gone. Nothing to tap. */
@Composable
private fun UsedCard(grant: RewardGrant) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp).alpha(USED_ALPHA),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(grant.emoji, fontSize = 48.sp)
            Column(Modifier.weight(1f)) {
                Text(
                    grant.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                grant.usedAt?.let {
                    Text(
                        rewardUsedLine(it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * "Dùng phần thưởng này?". [Dùng] is disabled while the decision is on the way.
 * KidButton instead of a plain TextButton: it is the same button type, but at least 72 dp tall.
 */
@Composable
private fun ConfirmDialog(grant: RewardGrant, busy: Boolean, actions: RewardsActions) {
    AlertDialog(
        onDismissRequest = actions::onCancel,
        title = { Text(RewardTexts.CONFIRM_TITLE) },
        text = { Text(rewardConfirmText(grant), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            KidButton(
                text = RewardTexts.CONFIRM_YES,
                onClick = actions::onConfirm,
                enabled = !busy,
                style = KidButtonStyle.Positive,
            )
        },
        dismissButton = {
            KidButton(text = RewardTexts.CONFIRM_LATER, onClick = actions::onCancel, style = KidButtonStyle.Text)
        },
    )
}

private const val USED_HEADER_KEY = "used-header"
private const val USED_ALPHA = 0.7f

// ---------- Previews ----------

private object PreviewActions : RewardsActions {
    override fun onUse(grant: RewardGrant) = Unit

    override fun onConfirm() = Unit

    override fun onCancel() = Unit
}

private val PREVIEW_ICE_CREAM = RewardGrant("g1", "🍦", "Ăn kem", 3, LocalDate.of(2026, 11, 12), usedAt = null)
private val PREVIEW_PIZZA = RewardGrant("g2", "🍕", "Ăn pizza với cả nhà", 5, LocalDate.of(2026, 11, 14), usedAt = null)
private val PREVIEW_USED = RewardGrant(
    "g3",
    "📺",
    "Xem hoạt hình 30 phút",
    3,
    LocalDate.of(2026, 11, 3),
    usedAt = Instant.parse("2026-11-05T11:00:00Z"),
)

@Composable
private fun PreviewRewards(state: RewardsUiState) {
    HomeworkBuddyTheme { RewardsScreen(state = state, actions = PreviewActions, onBack = {}) }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun RewardsPreview() = PreviewRewards(
    RewardsUiState(
        loading = false,
        unused = listOf(PREVIEW_PIZZA, PREVIEW_ICE_CREAM),
        used = listOf(PREVIEW_USED),
        message = "Em đã dùng 📺 Xem hoạt hình 30 phút!",
    ),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun RewardsConfirmPreview() = PreviewRewards(
    RewardsUiState(loading = false, unused = listOf(PREVIEW_ICE_CREAM), confirm = PREVIEW_ICE_CREAM),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun RewardsEmptyPreview() = PreviewRewards(RewardsUiState(loading = false))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun RewardsLoadingPreview() = PreviewRewards(RewardsUiState())
