package com.dong.homeworkbuddy.feature.look

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import com.dong.homeworkbuddy.ui.BouncyBox
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.drawable
import com.dong.homeworkbuddy.ui.label
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.shades
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.SkyBackground
import com.dong.homeworkbuddy.ui.theme.SkyStyle
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW

private val CARD_SHAPE = RoundedCornerShape(40.dp)
private val ANIMAL = 128.dp
private val GAP = 24.dp
private val SWATCH = 60.dp
private val Ink = Color(0xFF1F2430)
private val MessageColor = Color(0xFFC2410C)

/** How many friends in one row. 12 friends = 2 rows. */
private const val PER_ROW = 6

/** The card is as wide as one row of friends, so the grid is centered and nothing stretches. */
private val CARD_CONTENT = ANIMAL * PER_ROW + GAP * (PER_ROW - 1)

/**
 * The friend picker (server/CONTRACT.md §20): 12 zodiac friends in 2 rows, 6 colors, and "Xong!".
 * All friends show on the light shade of the picked color, so the child sees the result at once.
 * The sky is drawn by AppNavigation (SkyStyle.MENU).
 */
@Composable
fun LookPickerScreen(state: LookUiState, actions: LookActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val speaker = rememberSpeaker()
    Column(modifier.fillMaxSize().padding(KidSize.ScreenPadding)) {
        KidButton(
            text = "Quay lại",
            onClick = onBack,
            style = KidButtonStyle.Text,
            icon = Icons.AutoMirrored.Filled.ArrowBack,
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .clip(CARD_SHAPE)
                    .background(Color.White)
                    .padding(horizontal = 40.dp, vertical = 24.dp)
                    .width(CARD_CONTENT),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    OwlCharacter(Mood.IDLE, Modifier.size(96.dp))
                    Column(Modifier.weight(1f)) {
                        Text(LookTexts.TITLE, style = MaterialTheme.typography.headlineLarge)
                        // The message takes the place of the subtitle, so the card keeps its height.
                        // Why: the card already fills the tablet screen, a new line at the bottom would be cut.
                        val message = state.message
                        Text(
                            message ?: LookTexts.SUBTITLE,
                            style = MaterialTheme.typography.titleMedium,
                            color = if (message != null) MessageColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SpeakButton("${LookTexts.TITLE} ${LookTexts.SUBTITLE}", speaker)
                }
                if (state.loading) {
                    Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(72.dp), strokeWidth = 6.dp)
                    }
                } else {
                    KidAnimal.entries.chunked(PER_ROW).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                            row.forEach { animal ->
                                AnimalChoice(animal, state.color, animal == state.animal, enabled = !state.busy) {
                                    actions.onPickAnimal(animal)
                                }
                            }
                        }
                    }
                    ColorRow(state, actions)
                }
            }
        }
    }
}

@Composable
private fun AnimalChoice(
    animal: KidAnimal,
    color: KidColor,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shades = color.shades
    BouncyBox(
        onClick = onClick,
        enabled = enabled,
        role = Role.RadioButton,
        modifier = Modifier.width(ANIMAL).semantics(mergeDescendants = true) { this.selected = selected },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Box(
                    Modifier
                        .size(ANIMAL)
                        .clip(CircleShape)
                        .background(shades.light)
                        .then(if (selected) Modifier.border(6.dp, shades.main, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(animal.drawable),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                    )
                }
                if (selected) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-4).dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(shades.main),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White)
                    }
                }
            }
            Text(animal.label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ColorRow(state: LookUiState, actions: LookActions) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(LookTexts.COLOR_LABEL, style = MaterialTheme.typography.titleLarge)
        KidColor.entries.forEach { color ->
            val selected = color == state.color
            BouncyBox(
                onClick = { actions.onPickColor(color) },
                enabled = !state.busy,
                role = Role.RadioButton,
                modifier = Modifier
                    .size(SWATCH)
                    .semantics {
                        this.selected = selected
                        contentDescription = color.label
                    },
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .then(if (selected) Modifier.border(4.dp, Ink, CircleShape).padding(7.dp) else Modifier)
                        .clip(CircleShape)
                        .background(color.shades.main),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        KidButton(
            text = LookTexts.SAVE,
            onClick = actions::onSave,
            style = KidButtonStyle.Positive,
            enabled = state.canSave,
            icon = Icons.Filled.Check,
        )
    }
}

@Preview(device = TABLET_PREVIEW)
@Composable
private fun LookPickerPreview() {
    HomeworkBuddyTheme {
        SkyBackground(SkyStyle.MENU)
        LookPickerScreen(
            state = LookUiState(loading = false, nickname = "Na", animal = KidAnimal.TIGER, color = KidColor.GREEN),
            actions = object : LookActions {
                override fun onPickAnimal(animal: KidAnimal) = Unit

                override fun onPickColor(color: KidColor) = Unit

                override fun onSave() = Unit
            },
            onBack = {},
        )
    }
}
