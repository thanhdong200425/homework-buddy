package com.dong.homeworkbuddy.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.R
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.KidLook

// The child's friend (one of the 12 zodiac animals) and color (server/CONTRACT.md §20).
// The animal pictures are vector drawables made by tools/art/make_art.py.

/** The three shades of a [KidColor]: the strong color, a light circle behind the friend, and a darker edge. */
data class KidShades(val main: Color, val light: Color, val edge: Color)

val KidColor.shades: KidShades
    get() = when (this) {
        KidColor.BLUE -> KidShades(Color(0xFF3FA0FF), Color(0xFFD6EBFF), Color(0xFFA9CFF5))
        KidColor.GREEN -> KidShades(Color(0xFF34C77B), Color(0xFFC9F2D3), Color(0xFF8ED7A2))
        KidColor.ORANGE -> KidShades(Color(0xFFFF7A45), Color(0xFFFFDCC8), Color(0xFFF2B08E))
        KidColor.PINK -> KidShades(Color(0xFFFF6FBE), Color(0xFFFFDDEE), Color(0xFFF2A9CF))
        KidColor.PURPLE -> KidShades(Color(0xFF8A6BFF), Color(0xFFE4DCFF), Color(0xFFB9A8F2))
        KidColor.YELLOW -> KidShades(Color(0xFFFFB020), Color(0xFFFFE7A8), Color(0xFFF2C766))
    }

/** What a screen reader says for each color. */
val KidColor.label: String
    get() = when (this) {
        KidColor.BLUE -> "Xanh dương"
        KidColor.GREEN -> "Xanh lá"
        KidColor.ORANGE -> "Cam"
        KidColor.PINK -> "Hồng"
        KidColor.PURPLE -> "Tím"
        KidColor.YELLOW -> "Vàng"
    }

@get:DrawableRes
val KidAnimal.drawable: Int
    get() = when (this) {
        KidAnimal.RAT -> R.drawable.kid_animal_rat
        KidAnimal.OX -> R.drawable.kid_animal_ox
        KidAnimal.TIGER -> R.drawable.kid_animal_tiger
        KidAnimal.CAT -> R.drawable.kid_animal_cat
        KidAnimal.DRAGON -> R.drawable.kid_animal_dragon
        KidAnimal.SNAKE -> R.drawable.kid_animal_snake
        KidAnimal.HORSE -> R.drawable.kid_animal_horse
        KidAnimal.GOAT -> R.drawable.kid_animal_goat
        KidAnimal.MONKEY -> R.drawable.kid_animal_monkey
        KidAnimal.ROOSTER -> R.drawable.kid_animal_rooster
        KidAnimal.DOG -> R.drawable.kid_animal_dog
        KidAnimal.PIG -> R.drawable.kid_animal_pig
    }

/** Circle color for a child without a look yet. */
private val NoLookCircle = Color.White

/**
 * The child's friend in a light circle of the child's color.
 * A child with no look yet ([look] null) gets the first letter of [nickname], as before §20.
 */
@Composable
fun KidAvatar(look: KidLook?, nickname: String, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(look?.color?.shades?.light ?: NoLookCircle),
        contentAlignment = Alignment.Center,
    ) {
        if (look != null) {
            Image(
                painterResource(look.animal.drawable),
                contentDescription = look.animal.label,
                // fillMaxSize: the vector is 100dp, so without it the animal stays small in a big circle.
                modifier = Modifier.fillMaxSize().padding(size * 0.06f),
            )
        } else {
            Text(
                nickname.trim().take(1).uppercase().ifEmpty { "?" },
                fontSize = (size.value * 0.5f).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** How deep a pressed chunky item sinks, and how much it shrinks. */
private const val PRESSED_SCALE = 0.95f

/**
 * A "chunky" tappable item: a darker [edge] under the item, a spring press (scale 0.95) and haptic feedback.
 * - The item itself is [content] on [color] with [shape]. The edge shows [edgeHeight] below it.
 * - Why a spring: the user's UI taste asks for playful, tactile taps; tween looks flat.
 */
@Composable
fun ChunkyBox(
    onClick: () -> Unit,
    color: Color,
    edge: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    edgeHeight: Dp = 6.dp,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    BouncyBox(onClick, modifier.padding(bottom = edgeHeight), enabled, role, onClickLabel) {
        // The edge: the same shape, moved down. Drawn first, so it sits under the item.
        Box(Modifier.matchParentSize().offset(y = edgeHeight).clip(shape).background(edge))
        Box(Modifier.clip(shape).background(color), propagateMinConstraints = true) { content() }
    }
}

/**
 * A tappable box with a spring press (scale 0.95) and haptic feedback, and no ripple.
 * Children get the box's minimum size ([Box] propagateMinConstraints), so a fixed width reaches them.
 */
@Composable
fun BouncyBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) PRESSED_SCALE else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = role,
                onClickLabel = onClickLabel,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            },
        propagateMinConstraints = true,
        content = content,
    )
}
