package com.dong.homeworkbuddy.feature.play

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import com.dong.homeworkbuddy.ui.KidMessageCard
import com.dong.homeworkbuddy.ui.KidTone
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW

/** Same words as the review feedback, so the child sees one sentence for this button. */
private const val ASK_EXPLAIN = "🙋 Nhờ anh/chị giải thích"
private const val EXPLAIN_SENT = "✅ Mình đã nhắn anh/chị rồi. Anh/chị sẽ giải thích cho em sau nhé."
private const val TRAY_TITLE = "Khối của em"
private const val DONE_TEXT = "Em đặt hết rồi!"

/**
 * The place screen between two review cards. The question stays on the review screen.
 * The child taps a shape, then taps the cell where that shape's top-left should sit.
 */
@Composable
fun PlaceBoard(
    play: PlayUiState,
    dealing: Boolean,
    isLast: Boolean,
    explainRequested: Boolean,
    busy: Boolean,
    onSelect: (Int) -> Unit,
    onTapCell: (Int, Int) -> Unit,
    onAskExplain: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speaker = rememberSpeaker()
    val mood = when {
        play.locked -> Mood.ENCOURAGE
        play.clearText != null -> Mood.CHEER
        else -> Mood.HAPPY
    }
    val canContinue = !dealing && play.tray.isEmpty()
    Box(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AwardRow(play, mood, speaker)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    BlockGrid(play.grid, onTap = { row, col -> if (!dealing) onTapCell(row, col) })
                }
                Text(
                    play.rejectText ?: PlayRules.PLACE_HINT,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (play.rejectText != null) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Column(
                Modifier.width(360.dp).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(TRAY_TITLE, style = MaterialTheme.typography.headlineSmall)
                Column(
                    Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    when {
                        dealing -> CircularProgressIndicator(Modifier.size(72.dp).align(Alignment.CenterHorizontally))

                        play.tray.isEmpty() -> Text(
                            if (play.locked) PlayRules.LOCK_TEXT else DONE_TEXT,
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        else -> play.tray.forEach { piece ->
                            TrayPieceButton(
                                piece = piece,
                                selected = piece.id == play.selectedId,
                                onClick = { onSelect(piece.id) },
                            )
                        }
                    }
                }
                if (explainRequested) {
                    KidMessageCard(EXPLAIN_SENT, KidTone.Good, speaker)
                } else {
                    KidButton(
                        text = ASK_EXPLAIN,
                        onClick = onAskExplain,
                        style = KidButtonStyle.Outlined,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (canContinue) {
                    KidButton(
                        text = if (isLast) "Xem kết quả" else "Câu tiếp theo",
                        onClick = onNext,
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
    }
}

@Composable
private fun AwardRow(play: PlayUiState, mood: Mood, speaker: Speaker) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        OwlCharacter(mood, Modifier.size(88.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (play.awardText.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(play.awardText, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    SpeakButton(play.awardText, speaker)
                }
            }
            Text(
                PlayRules.scoreLine(play.score),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (play.clearText != null) {
                Text(
                    play.clearText,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

@Composable
private fun BlockGrid(grid: List<List<BlockColor?>>, onTap: (Int, Int) -> Unit) {
    BoxWithConstraints {
        val gap = 6.dp
        val cells = grid.size.coerceAtLeast(1)
        val side = minOf(maxWidth, maxHeight)
        val cell = (side - gap * (cells - 1)) / cells
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            grid.forEachIndexed { row, line ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    line.forEachIndexed { col, color ->
                        BlockCell(color, cell, tag = "block-cell-$row-$col", onClick = { onTap(row, col) })
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockCell(color: BlockColor?, size: Dp, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val fill = color?.paint() ?: Color.White
    Box(
        Modifier
            .size(size)
            .testTag(tag)
            .clip(shape)
            .background(fill)
            .then(
                if (color == null) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
    )
}

@Composable
private fun TrayPieceButton(piece: TrayPiece, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).testTag("tray-piece-${piece.id}"),
        shape = shape,
        border = if (selected) BorderStroke(4.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                Color.White
            },
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PieceGlyph(piece.kind, piece.color.paint(), 22.dp)
            if (selected) {
                Text(
                    "Đang chọn",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun PieceGlyph(kind: PieceKind, color: Color, cell: Dp) {
    val cells = kind.cells()
    val rows = cells.maxOf { it.row } + 1
    val cols = cells.maxOf { it.col } + 1
    Column {
        for (row in 0 until rows) {
            Row {
                for (col in 0 until cols) {
                    val on = cells.any { it.row == row && it.col == col }
                    Box(
                        Modifier
                            .size(cell)
                            .padding(1.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (on) color else Color.Transparent),
                    )
                }
            }
        }
    }
}

private fun BlockColor.paint(): Color = when (this) {
    BlockColor.BLUE -> Color(0xFF2563EB)
    BlockColor.AMBER -> Color(0xFFF59E0B)
    BlockColor.GREEN -> Color(0xFF16A34A)
    BlockColor.PURPLE -> Color(0xFF7C3AED)
    BlockColor.TEAL -> Color(0xFF0F766E)
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun PlaceBoardPreview() {
    val grid = BlockGame.emptyGrid().mapIndexed { row, line ->
        line.mapIndexed { col, cell -> if (row == 7 && col < 4) BlockColor.BLUE else cell }
    }
    HomeworkBuddyTheme {
        PlaceBoard(
            play = PlayUiState(
                score = 4,
                grid = grid,
                tray = listOf(
                    TrayPiece(1, PieceKind.T, BlockColor.AMBER),
                    TrayPiece(2, PieceKind.SQUARE, BlockColor.GREEN),
                    TrayPiece(3, PieceKind.DOMINO, BlockColor.PURPLE),
                ),
                selectedId = 1,
                awardText = PlayRules.FIRST_TRY_TEXT,
            ),
            dealing = false,
            isLast = false,
            explainRequested = false,
            busy = false,
            onSelect = {},
            onTapCell = { _, _ -> },
            onAskExplain = {},
            onNext = {},
        )
    }
}
