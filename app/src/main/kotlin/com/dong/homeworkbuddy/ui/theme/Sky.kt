package com.dong.homeworkbuddy.ui.theme

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalInspectionMode
import com.dong.homeworkbuddy.core.time.Holiday
import kotlin.math.PI
import kotlin.math.sin

// The "floating islands" sky (docs/design/icon-splash-welcome-ideas-v2.html, direction A).
// The same colors as the launcher icon and the splash screen (tools/art/make_art.py, res/values/colors.xml).

/** Sky colors. Large areas stay soft; strong colors are only on small things. */
object Sky {
    val Top = Color(0xFF6CC1FF)
    val Middle = Color(0xFFA9DBFF)
    val Peach = Color(0xFFFFE3CC)
    val MenuTop = Color(0xFF9AD3FF)
    val MenuMiddle = Color(0xFFD6EEFF)
    val SoftTop = Color(0xFFEAF6FF)
    val Cream = Color(0xFFFFF9F0)
    val Sun = Color(0xFFFFF6C8)
    val Cloud = Color.White

    /** The darker bottom edge of white "chunky" cards and pills on the sky. */
    val CardEdge = Color(0xFFCFE0EE)
}

enum class SkyStyle {
    /** The welcome screen: full sky with the sun and drifting clouds. */
    FULL,

    /** KidMenu and the friend picker: sky on top, cream at the bottom, a few clouds. */
    MENU,

    /** Every other child screen: a light blue tint at the top only, no clouds. Text stays easy to read. */
    SOFT,
}

/**
 * The background of the child screens. Draws behind the content, never takes taps.
 * - Clouds drift very slowly (40–70 s for one trip), so they do not pull the child's attention.
 * - With the system "remove animations" setting on (and in previews), the clouds stand still.
 * - [holiday] shifts the colors. Tết uses a warm cream sky. On [SkyStyle.FULL] and [SkyStyle.MENU]
 *   it also hangs a few shapes from the top. Falling pieces are drawn by [HolidayFall], in front of
 *   the screen, so they can cross the cards the way petals do.
 */
@Composable
fun SkyBackground(style: SkyStyle, holiday: Holiday = Holiday.NONE, modifier: Modifier = Modifier) {
    val still = LocalInspectionMode.current || !ValueAnimator.areAnimatorsEnabled()
    val drift = if (style == SkyStyle.SOFT || still) {
        remember { mutableFloatStateOf(0.35f) }
    } else {
        rememberDrift()
    }
    val look = lookFor(holiday)
    Canvas(modifier.fillMaxSize()) {
        drawRect(brushFor(style, size, look))
        when (style) {
            SkyStyle.FULL -> {
                drawSun(Offset(size.width * 0.86f, size.height * 0.14f), size.minDimension * 0.08f, look.sun)
                CLOUDS_FULL.forEach { drawCloud(it, drift.value) }
            }

            SkyStyle.MENU -> CLOUDS_MENU.forEach { drawCloud(it, drift.value) }

            SkyStyle.SOFT -> Unit
        }
        if (style != SkyStyle.SOFT) drawHoliday(holiday, style)
    }
}

/** One loop value 0..1 for all clouds. Each cloud has its own speed and start (see [CloudSpec]). */
@Composable
private fun rememberDrift(): State<Float> {
    val transition = rememberInfiniteTransition(label = "sky")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(DRIFT_LOOP_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "clouds",
    )
}

private fun brushFor(style: SkyStyle, size: Size, look: SkyLook): Brush = when (style) {
    SkyStyle.FULL -> Brush.verticalGradient(
        0f to look.fullTop,
        0.5f to look.fullMiddle,
        1f to look.fullBottom,
        endY = size.height,
    )

    SkyStyle.MENU -> Brush.verticalGradient(
        0f to look.menuTop,
        0.38f to look.menuMiddle,
        0.75f to Sky.Cream,
        endY = size.height,
    )

    SkyStyle.SOFT -> Brush.verticalGradient(0f to look.softTop, 0.45f to Sky.Cream, endY = size.height)
}

private fun DrawScope.drawSun(center: Offset, radius: Float, color: Color) {
    drawCircle(
        Brush.radialGradient(
            0f to color,
            0.55f to color,
            1f to color.copy(alpha = 0f),
            center = center,
            radius = radius * 1.8f,
        ),
        radius = radius * 1.8f,
        center = center,
    )
}

/**
 * One cloud.
 * - [y] and [width] are parts of the screen height and width.
 * - [loops]: how many trips across the screen in one [DRIFT_LOOP_MS] loop. 1 = slowest.
 * - [start]: where the cloud is when the loop starts (0..1).
 */
private data class CloudSpec(val y: Float, val width: Float, val alpha: Float, val loops: Int, val start: Float)

// One loop is 4 minutes. A cloud with loops = 4 crosses in 60 s, loops = 6 in 40 s.
private const val DRIFT_LOOP_MS = 240_000

private val CLOUDS_FULL = listOf(
    CloudSpec(y = 0.08f, width = 0.16f, alpha = 0.9f, loops = 5, start = 0.1f),
    CloudSpec(y = 0.30f, width = 0.11f, alpha = 0.75f, loops = 4, start = 0.55f),
    CloudSpec(y = 0.62f, width = 0.20f, alpha = 0.7f, loops = 4, start = 0.8f),
)

private val CLOUDS_MENU = listOf(
    CloudSpec(y = 0.04f, width = 0.14f, alpha = 0.85f, loops = 4, start = 0.3f),
    CloudSpec(y = 0.14f, width = 0.09f, alpha = 0.7f, loops = 4, start = 0.75f),
)

private fun DrawScope.drawCloud(spec: CloudSpec, drift: Float) {
    val w = size.width * spec.width
    val h = w / 2f
    // The cloud enters on the left (x = -w) and leaves on the right (x = width).
    val trip = (spec.start + drift * spec.loops) % 1f
    val x = -w + trip * (size.width + w)
    translate(left = x, top = size.height * spec.y) {
        drawPath(cloudPath(w, h), Sky.Cloud.copy(alpha = spec.alpha))
    }
}

/** The cloud of the launcher icon (tools/art/make_art.py CLOUD), drawn in a [w] × [h] box. */
private fun cloudPath(w: Float, h: Float): Path {
    val sx = w / 120f
    val sy = h / 60f
    return Path().apply {
        moveTo(20 * sx, 50 * sy)
        quadraticTo(4 * sx, 50 * sy, 6 * sx, 37 * sy)
        quadraticTo(8 * sx, 25 * sy, 22 * sx, 27 * sy)
        quadraticTo(24 * sx, 10 * sy, 44 * sx, 12 * sy)
        quadraticTo(56 * sx, 0f, 72 * sx, 10 * sy)
        quadraticTo(90 * sx, 4 * sy, 96 * sx, 22 * sy)
        quadraticTo(116 * sx, 22 * sy, 114 * sx, 38 * sy)
        quadraticTo(112 * sx, 50 * sy, 98 * sx, 50 * sy)
        close()
    }
}

/** Colors for one holiday. They stay close to the everyday sky. The splash XML colors match [fullTop]. */
private data class SkyLook(
    val fullTop: Color,
    val fullMiddle: Color,
    val fullBottom: Color,
    val menuTop: Color,
    val menuMiddle: Color,
    val softTop: Color,
    val sun: Color,
)

private fun lookFor(holiday: Holiday): SkyLook = when (holiday) {
    Holiday.NONE -> SkyLook(Sky.Top, Sky.Middle, Sky.Peach, Sky.MenuTop, Sky.MenuMiddle, Sky.SoftTop, Sky.Sun)

    Holiday.NEW_YEAR -> SkyLook(
        Color(0xFF7EC8FF),
        Color(0xFFC5E6FF),
        Color(0xFFFFE8C2),
        Color(0xFFB4DEFF),
        Color(0xFFE3F3FF),
        Color(0xFFF3F8FF),
        Sky.Sun,
    )

    // Warm cream, like a Tết header: gold petals read on it, and the blue sky would hide them.
    Holiday.TET -> SkyLook(
        Color(0xFFFFF0D0),
        Color(0xFFFFF6E6),
        Color(0xFFFFE4C4),
        Color(0xFFFFF3DC),
        Color(0xFFFFF8EE),
        Color(0xFFFFF6EC),
        Color(0xFFFFF3C4),
    )

    Holiday.CHILDRENS_DAY -> SkyLook(
        Color(0xFF5BB6FF),
        Color(0xFFB7E2FF),
        Color(0xFFFFE4D2),
        Color(0xFFA8D9FF),
        Color(0xFFE0F3FF),
        Color(0xFFE7F5FF),
        Sky.Sun,
    )

    Holiday.MID_AUTUMN -> SkyLook(
        Color(0xFF7EADD8),
        Color(0xFFC5D6EE),
        Color(0xFFFFE6C8),
        Color(0xFFB7CDE6),
        Color(0xFFE7F0F8),
        Color(0xFFEEF3F8),
        Color(0xFFFFF6D8),
    )

    Holiday.CHRISTMAS -> SkyLook(
        Color(0xFF9FD0EE),
        Color(0xFFD5E8F6),
        Color(0xFFF4EFE6),
        Color(0xFFC5DFF2),
        Color(0xFFEAF3FA),
        Color(0xFFF4F8FB),
        Sky.Sun,
    )
}

private val LanternRed = Color(0xFFE24B4B)
private val LanternGold = Color(0xFFFFB703)
private val BalloonPink = Color(0xFFFF8FAB)
private val BalloonGreen = Color(0xFF7BD389)
private val BalloonYellow = Color(0xFFFFD25E)
private val StarGold = Color(0xFFFFD56A)

/** Shapes hung from the top edge. [SkyStyle.MENU] uses fewer. Falling pieces are [HolidayFall]. */
private fun DrawScope.drawHoliday(holiday: Holiday, style: SkyStyle) {
    val menu = style == SkyStyle.MENU
    val unit = size.minDimension
    when (holiday) {
        Holiday.NONE, Holiday.CHRISTMAS -> Unit

        Holiday.NEW_YEAR -> {
            drawStar(0.08f, 0.06f, unit * 0.016f)
            drawStar(0.16f, 0.11f, unit * 0.011f)
            if (!menu) drawStar(0.78f, 0.08f, unit * 0.014f)
        }

        Holiday.TET -> {
            val height = unit * if (menu) 0.046f else 0.058f
            // The menu has a back button at the left, so the lanterns start further in.
            val left = if (menu) 0.16f else 0.08f
            drawLantern(left, 0f, height, LanternRed)
            drawLantern(left + 0.12f, 0f, height * 0.82f, LanternRed)
            drawEnvelope(left + 0.22f, 0f, height * 0.62f)
            if (!menu) {
                drawLantern(0.58f, 0f, height * 0.78f, LanternRed)
                drawEnvelope(0.68f, 0f, height * 0.55f)
            }
            drawMaiTree(if (menu) 0.93f else 0.94f, height * 1.7f)
        }

        Holiday.CHILDRENS_DAY -> {
            drawBalloon(0.08f, 0.10f, unit * 0.028f, BalloonPink)
            if (!menu) {
                drawBalloon(0.16f, 0.16f, unit * 0.022f, BalloonGreen)
                drawBalloon(0.92f, 0.12f, unit * 0.024f, BalloonYellow)
            }
        }

        Holiday.MID_AUTUMN -> {
            drawCircle(
                Color(0xFFFFF6D8),
                radius = unit * 0.035f,
                center = Offset(size.width * 0.92f, size.height * 0.08f),
            )
            drawLantern(0.08f, 0.01f, unit * 0.05f, LanternGold)
        }
    }
}

private fun DrawScope.drawStar(x: Float, y: Float, radius: Float) {
    drawPath(starPath(size.width * x, size.height * y, radius), StarGold)
}

private fun starPath(cx: Float, cy: Float, radius: Float): Path {
    val inner = radius * 0.42f
    return Path().apply {
        moveTo(cx, cy - radius)
        lineTo(cx + inner, cy - inner)
        lineTo(cx + radius, cy)
        lineTo(cx + inner, cy + inner)
        lineTo(cx, cy + radius)
        lineTo(cx - inner, cy + inner)
        lineTo(cx - radius, cy)
        lineTo(cx - inner, cy - inner)
        close()
    }
}

private fun DrawScope.drawLantern(x: Float, y: Float, height: Float, color: Color) {
    val cx = size.width * x
    val top = size.height * y
    val width = height * 0.72f
    val bodyTop = top + height * 0.16f
    val bodyHeight = height * 0.62f
    drawLine(
        color,
        start = Offset(cx, top),
        end = Offset(cx, bodyTop),
        strokeWidth = height * 0.035f,
    )
    drawRoundRect(
        color,
        topLeft = Offset(cx - width * 0.28f, bodyTop - height * 0.07f),
        size = Size(width * 0.56f, height * 0.09f),
        cornerRadius = CornerRadius(height * 0.02f),
    )
    drawRoundRect(
        color,
        topLeft = Offset(cx - width / 2f, bodyTop),
        size = Size(width, bodyHeight),
        cornerRadius = CornerRadius(width / 2f, width / 2f),
    )
    drawCircle(
        Color.White.copy(alpha = 0.35f),
        radius = width * 0.12f,
        center = Offset(cx - width * 0.16f, bodyTop + bodyHeight * 0.38f),
    )
    val tasselTop = bodyTop + bodyHeight
    drawLine(color, Offset(cx, tasselTop), Offset(cx, tasselTop + height * 0.16f), strokeWidth = height * 0.03f)
}

private fun DrawScope.drawBalloon(x: Float, y: Float, radius: Float, color: Color) {
    val center = Offset(size.width * x, size.height * y)
    drawCircle(color, radius = radius, center = center)
    drawCircle(
        Color.White.copy(alpha = 0.4f),
        radius = radius * 0.18f,
        center = center + Offset(-radius * 0.32f, -radius * 0.32f),
    )
    val knot = center + Offset(0f, radius)
    drawPath(
        Path().apply {
            moveTo(knot.x - radius * 0.12f, knot.y)
            lineTo(knot.x + radius * 0.12f, knot.y)
            lineTo(knot.x, knot.y + radius * 0.18f)
            close()
        },
        color,
    )
    drawPath(
        Path().apply {
            moveTo(knot.x, knot.y + radius * 0.16f)
            quadraticTo(knot.x + radius * 0.4f, knot.y + radius * 0.9f, knot.x, knot.y + radius * 1.5f)
        },
        color.copy(alpha = 0.8f),
        style = Stroke(width = radius * 0.06f),
    )
}

private val EnvelopeRed = Color(0xFFE23D3D)
private val SealGold = Color(0xFFF6C445)
private val PotRed = Color(0xFFD4533C)
private val Trunk = Color(0xFF8A5A32)
private val Blossom = Color(0xFFFFC83D)
private val LeafGreen = Color(0xFF7DBE4A)

private fun DrawScope.drawEnvelope(x: Float, y: Float, height: Float) {
    val cx = size.width * x
    val top = size.height * y
    val width = height * 0.72f
    drawLine(EnvelopeRed, Offset(cx, top), Offset(cx, top + height * 0.22f), strokeWidth = height * 0.045f)
    val bodyTop = top + height * 0.18f
    drawRoundRect(
        EnvelopeRed,
        topLeft = Offset(cx - width / 2f, bodyTop),
        size = Size(width, height * 0.82f),
        cornerRadius = CornerRadius(height * 0.08f),
    )
    drawCircle(SealGold, radius = width * 0.16f, center = Offset(cx, bodyTop + height * 0.38f))
}

/** A small apricot tree in a red pot, hung in the top corner like a Tết header. */
private fun DrawScope.drawMaiTree(x: Float, height: Float) {
    val cx = size.width * x
    val top = height * 0.02f
    val potWidth = height * 0.42f
    val potTop = top + height * 0.72f
    drawRoundRect(
        PotRed,
        Offset(cx - potWidth / 2f, potTop),
        Size(potWidth, height * 0.16f),
        CornerRadius(height * 0.04f),
    )
    drawLine(Trunk, Offset(cx, potTop), Offset(cx, top + height * 0.28f), strokeWidth = height * 0.035f)
    drawLine(
        Trunk,
        Offset(cx, top + height * 0.42f),
        Offset(cx - height * 0.22f, top + height * 0.22f),
        strokeWidth = height * 0.028f,
    )
    drawLine(
        Trunk,
        Offset(cx, top + height * 0.38f),
        Offset(cx + height * 0.24f, top + height * 0.16f),
        strokeWidth = height * 0.028f,
    )
    val blooms = listOf(
        0f to 0.16f,
        -0.22f to 0.20f,
        0.24f to 0.14f,
        -0.08f to 0.06f,
        0.12f to 0.30f,
        -0.16f to 0.34f,
        0.18f to 0.32f,
    )
    blooms.forEachIndexed { index, (dx, dy) ->
        val color = if (index % 4 == 0) LeafGreen else Blossom
        val radius = height * if (index % 3 == 0) 0.075f else 0.055f
        drawCircle(color, radius, Offset(cx + height * dx, top + height * dy))
    }
}

/**
 * Petals, snow or confetti in front of the child screens. They fall slowly and sway a little.
 * With animations off they stay scattered, so a screenshot still shows them.
 * The canvas has no pointer input, so taps pass through to the screen underneath.
 */
@Composable
fun HolidayFall(holiday: Holiday, style: SkyStyle, modifier: Modifier = Modifier) {
    if (holiday == Holiday.NONE) return
    val still = LocalInspectionMode.current || !ValueAnimator.areAnimatorsEnabled()
    val fall = if (still) {
        remember { mutableFloatStateOf(0f) }
    } else {
        rememberFall()
    }
    Canvas(modifier.fillMaxSize()) {
        drawFalling(holiday, style, fall.value, still)
    }
}

@Composable
private fun rememberFall(): State<Float> {
    val transition = rememberInfiniteTransition(label = "leaves")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(FALL_LOOP_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "fall",
    )
}

private const val FALL_LOOP_MS = 18_000

private enum class FallKind { PETAL, SNOW, STAR, CONFETTI }

private data class Leaf(
    val x: Float,
    val phase: Float,
    val speed: Float,
    val size: Float,
    val sway: Float,
    val spin: Float,
    val alpha: Float,
    val kind: Int,
)

private val LEAVES = listOf(
    Leaf(0.04f, 0.02f, 0.70f, 0.010f, 0.010f, 40f, 0.90f, 0),
    Leaf(0.11f, 0.18f, 1.05f, 0.014f, 0.016f, 70f, 0.75f, 1),
    Leaf(0.17f, 0.41f, 0.80f, 0.008f, 0.012f, 25f, 0.55f, 2),
    Leaf(0.23f, 0.07f, 1.20f, 0.016f, 0.018f, 90f, 0.85f, 3),
    Leaf(0.29f, 0.63f, 0.75f, 0.011f, 0.014f, 50f, 0.70f, 0),
    Leaf(0.34f, 0.28f, 0.95f, 0.009f, 0.010f, 35f, 0.50f, 1),
    Leaf(0.40f, 0.84f, 1.10f, 0.013f, 0.020f, 80f, 0.80f, 2),
    Leaf(0.46f, 0.12f, 0.65f, 0.007f, 0.012f, 20f, 0.45f, 3),
    Leaf(0.52f, 0.47f, 1.00f, 0.015f, 0.015f, 60f, 0.88f, 0),
    Leaf(0.57f, 0.73f, 0.85f, 0.010f, 0.018f, 45f, 0.65f, 1),
    Leaf(0.63f, 0.09f, 1.15f, 0.012f, 0.012f, 75f, 0.78f, 2),
    Leaf(0.68f, 0.55f, 0.72f, 0.008f, 0.014f, 30f, 0.50f, 3),
    Leaf(0.74f, 0.33f, 0.90f, 0.017f, 0.016f, 100f, 0.82f, 0),
    Leaf(0.79f, 0.91f, 1.05f, 0.011f, 0.010f, 55f, 0.70f, 1),
    Leaf(0.84f, 0.22f, 0.78f, 0.009f, 0.018f, 40f, 0.60f, 2),
    Leaf(0.89f, 0.66f, 1.25f, 0.013f, 0.014f, 85f, 0.86f, 3),
    Leaf(0.94f, 0.15f, 0.88f, 0.008f, 0.012f, 28f, 0.48f, 0),
    Leaf(0.08f, 0.77f, 1.00f, 0.012f, 0.020f, 65f, 0.72f, 1),
    Leaf(0.21f, 0.51f, 0.68f, 0.015f, 0.015f, 48f, 0.80f, 2),
    Leaf(0.48f, 0.38f, 1.18f, 0.010f, 0.012f, 72f, 0.58f, 3),
    Leaf(0.71f, 0.04f, 0.82f, 0.014f, 0.016f, 36f, 0.76f, 0),
    Leaf(0.96f, 0.44f, 0.96f, 0.011f, 0.010f, 58f, 0.64f, 1),
)

private fun fallKind(holiday: Holiday): FallKind = when (holiday) {
    Holiday.CHRISTMAS -> FallKind.SNOW
    Holiday.NEW_YEAR -> FallKind.STAR
    Holiday.CHILDRENS_DAY -> FallKind.CONFETTI
    else -> FallKind.PETAL
}

private fun fallColor(holiday: Holiday, kind: Int): Color {
    val colors = when (holiday) {
        Holiday.TET -> listOf(Color(0xFFF0C43A), Color(0xFFE2B020), Color(0xFFFFD56A), Color(0xFFD4A017))

        Holiday.NEW_YEAR -> listOf(StarGold, Color(0xFFFFF6C8), Color(0xFFFFC857))

        Holiday.CHILDRENS_DAY -> listOf(BalloonPink, BalloonGreen, BalloonYellow, Color(0xFF7EC8FF))

        Holiday.MID_AUTUMN -> listOf(Color(0xFFE8A317), Color(0xFFD4782A), LanternGold)

        // A little blue, so the flakes still show on the cream homework screens.
        Holiday.CHRISTMAS -> listOf(Color(0xFFF7FBFF), Color(0xFFD6E8F6), Color(0xFFB7D4EC))

        Holiday.NONE -> return Color.Transparent
    }
    return colors[kind % colors.size]
}

private fun DrawScope.drawFalling(holiday: Holiday, style: SkyStyle, time: Float, still: Boolean) {
    val count = when (style) {
        SkyStyle.FULL -> LEAVES.size
        SkyStyle.MENU -> 16
        SkyStyle.SOFT -> 9
    }
    val sizeScale = if (style == SkyStyle.SOFT) 0.85f else 1f
    val alphaScale = if (style == SkyStyle.SOFT) 0.8f else 1f
    val kind = fallKind(holiday)
    LEAVES.take(count).forEach { leaf ->
        val progress = if (still) leaf.phase else (leaf.phase + time * leaf.speed) % 1f
        val sway = sin((progress * 2f + leaf.phase) * 2.0 * PI).toFloat() * size.width * leaf.sway
        val radius = size.minDimension * leaf.size * sizeScale
        val center = Offset(
            size.width * leaf.x + sway,
            progress * (size.height + radius * 4f) - radius * 2f,
        )
        drawPiece(
            kind,
            center,
            radius,
            rotation = leaf.spin * progress + leaf.phase * 40f,
            color = fallColor(holiday, leaf.kind).copy(alpha = leaf.alpha * alphaScale),
        )
    }
}

private fun DrawScope.drawPiece(kind: FallKind, center: Offset, radius: Float, rotation: Float, color: Color) {
    when (kind) {
        FallKind.SNOW -> drawCircle(color, radius, center)

        FallKind.STAR -> drawPath(starPath(center.x, center.y, radius), color)

        FallKind.PETAL -> rotate(rotation, center) {
            drawOval(
                color,
                topLeft = Offset(center.x - radius * 0.42f, center.y - radius),
                size = Size(radius * 0.84f, radius * 1.7f),
            )
        }

        FallKind.CONFETTI -> rotate(rotation, center) {
            drawRoundRect(
                color,
                topLeft = Offset(center.x - radius, center.y - radius * 0.35f),
                size = Size(radius * 2f, radius * 0.7f),
                cornerRadius = CornerRadius(radius * 0.2f),
            )
        }
    }
}
