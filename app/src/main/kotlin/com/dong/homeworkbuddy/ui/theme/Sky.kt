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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalInspectionMode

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
 */
@Composable
fun SkyBackground(style: SkyStyle, modifier: Modifier = Modifier) {
    val still = LocalInspectionMode.current || !ValueAnimator.areAnimatorsEnabled()
    val drift = if (style == SkyStyle.SOFT || still) {
        remember { mutableFloatStateOf(0.35f) }
    } else {
        rememberDrift()
    }
    Canvas(modifier.fillMaxSize()) {
        drawRect(brushFor(style, size))
        when (style) {
            SkyStyle.FULL -> {
                drawSun(Offset(size.width * 0.86f, size.height * 0.14f), size.minDimension * 0.08f)
                CLOUDS_FULL.forEach { drawCloud(it, drift.value) }
            }

            SkyStyle.MENU -> CLOUDS_MENU.forEach { drawCloud(it, drift.value) }

            SkyStyle.SOFT -> Unit
        }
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

private fun brushFor(style: SkyStyle, size: Size): Brush = when (style) {
    SkyStyle.FULL -> Brush.verticalGradient(
        0f to Sky.Top,
        0.5f to Sky.Middle,
        1f to Sky.Peach,
        endY = size.height,
    )

    SkyStyle.MENU -> Brush.verticalGradient(
        0f to Sky.MenuTop,
        0.38f to Sky.MenuMiddle,
        0.75f to Sky.Cream,
        endY = size.height,
    )

    SkyStyle.SOFT -> Brush.verticalGradient(0f to Sky.SoftTop, 0.45f to Sky.Cream, endY = size.height)
}

private fun DrawScope.drawSun(center: Offset, radius: Float) {
    drawCircle(
        Brush.radialGradient(
            0f to Sky.Sun,
            0.55f to Sky.Sun,
            1f to Sky.Sun.copy(alpha = 0f),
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
