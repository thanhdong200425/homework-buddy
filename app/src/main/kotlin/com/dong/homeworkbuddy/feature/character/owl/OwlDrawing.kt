package com.dong.homeworkbuddy.feature.character.owl

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// The owl drawing in a 100 × 100 box (y goes down). Flat colors with a few soft shades.
// Shapes are big and round, so the owl still reads well at about 100 dp.

/** The feet stand on this line. Breathing and squash scale the owl around it. */
private const val GROUND = 93f

/** The head turns around this point. */
private const val NECK_X = 50f
private const val NECK_Y = 66f

private const val EYE_LEFT_X = 39.5f
private const val EYE_RIGHT_X = 60.5f
private const val EYE_Y = 46.5f

/** The wing shoulder on the left side. The right side is a mirror image. */
private const val SHOULDER_X = 29.5f
private const val SHOULDER_Y = 60f

/** The tassel hangs from this corner of the cap board. */
private const val TASSEL_X = 69.5f
private const val TASSEL_Y = 22f

/** The top edge of the open mouth, and how far the mouth opens at most (0..1 of its full height). */
private const val MOUTH_TOP = 58.5f
private const val MOUTH_MAX_OPEN = 0.75f

/** Below this value a part is not drawn (saves work, nothing visible changes). */
private const val HIDDEN = 0.01f

internal object OwlColors {
    const val BODY = 0xFFC68D55
    const val BODY_SHADE = 0xFFAA7240
    const val BELLY = 0xFFF8E8CC
    const val BELLY_MARK = 0xFFE3C59B
    const val FACE = 0xFFF7E4C3
    const val WING = 0xFFA36A3A
    const val WING_LINE = 0xFF8A5530
    const val TUFT = 0xFF9C6436
    const val EYE_RING = 0xFF8A5A30
    const val WHITE = 0xFFFFFFFF
    const val PUPIL = 0xFF2B1F18
    const val EYE_LINE = 0xFF3B2A1E
    const val BEAK = 0xFFF7A532
    const val MOUTH = 0xFF8E3B2E
    const val TONGUE = 0xFFF27F86
    const val SMILE = 0xFF5A3620
    const val BLUSH = 0xFFF59A8F
    const val FEET = 0xFFF29B38
    const val CAP = 0xFF2E3550
    const val CAP_TOP = 0xFF3B4466
    const val CAP_EDGE = 0xFF232940
    const val GOLD = 0xFFF6B92B
    const val GOLD_DARK = 0xFFD9970F
    const val SHADOW = 0xFF8A5A2B
    const val BUBBLE_LINE = 0xFFDCD3C3
    const val DOT = 0xFF6B7185
    const val SPARKLE_GOLD = 0xFFFFC53D
    const val SPARKLE_BLUE = 0xFF6FA8FF
    const val HEART = 0xFFFF7A93
}

/** All fixed shapes. Each one is built once. */
internal object OwlShapes {
    /** The left wing, with the shoulder at (0, 0), hanging down. */
    val wing = OwlPath.parse(
        "M 0 -1 C -5.5 0 -9.8 7.5 -9.4 15.5 C -9 20.5 -6 23.6 -2.8 22.8 C 1.4 21.4 4.2 14 3.8 7.5 " +
            "C 3.4 2.8 2.3 -1 0 -1 Z",
    )
    val wingFeathers = OwlPath.parse("M -7.6 15.2 Q -6.4 18.6 -3.6 19.8 M -4.4 10.6 Q -3.6 14.4 -0.8 15.8")

    /** The left ear tuft. Its base is hidden behind the head. */
    val tuft = OwlPath.parse("M 25.5 37 C 22.5 30 20.6 22.5 19.6 15.5 C 25.6 18.4 31.6 22.4 36.6 27.4 Z")

    /** A small "u" feather mark on the belly, around (0, 0). */
    val featherMark = OwlPath.parse("M -2.6 -0.8 Q 0 2 2.6 -0.8")

    /** Eye shapes around the eye center. */
    val closedEye = OwlPath.parse("M -6.8 0 Q 0 2.6 6.8 0")
    val happyEye = OwlPath.parse("M -6.6 2.4 Q 0 -6.2 6.6 2.4")

    val beak = OwlPath.parse("M 45.3 53.2 Q 50 51.2 54.7 53.2 Q 54.2 57.8 50 61.6 Q 45.8 57.8 45.3 53.2 Z")

    /** A closed smile line under the beak. */
    val smile = OwlPath.parse("M 45.2 60.2 Q 50 65.2 54.8 60.2")

    /** The open mouth under the beak (a "D" shape) and its tongue. Top edge at [MOUTH_TOP]. */
    val mouth = OwlPath.parse("M 44.6 58.5 Q 50 60.2 55.4 58.5 Q 55 68.5 50 68.8 Q 45 68.5 44.6 58.5 Z")
    val tongue = OwlPath.parse("M 46.6 66.2 Q 50 63.2 53.4 66.2 Q 52.4 68.6 50 68.7 Q 47.6 68.6 46.6 66.2 Z")

    /** The graduation cap: the part on the head, the flat board, and the tassel. */
    val capBase = OwlPath.parse("M 36.5 23 L 63.5 23 L 63 30.5 Q 50 34 37 30.5 Z")
    val capBoard = OwlPath.parse("M 28 21.5 L 50 14.5 L 72 21.5 L 50 28.5 Z")
    val tasselCord = OwlPath.parse("M 50 21.5 L $TASSEL_X $TASSEL_Y")
    val tasselString = OwlPath.parse("M $TASSEL_X $TASSEL_Y L $TASSEL_X 29.5")
    val tasselEnd = OwlPath.parse("M 68 29.4 L 71 29.4 L 71.9 35 Q 69.5 36.4 67.1 35 Z")

    /** A four-point sparkle and a five-point star, size 1 around (0, 0). */
    val sparkle = OwlPath.parse(
        "M 0 -1 Q 0.16 -0.16 1 0 Q 0.16 0.16 0 1 Q -0.16 0.16 -1 0 Q -0.16 -0.16 0 -1 Z",
    )
    val star = starPath(points = 5, inner = 0.48f)

    /** A heart, size 1 around (0, 0). */
    val heart = OwlPath.parse(
        "M 0 0.9 C -0.3 0.68 -1 0.22 -1 -0.28 C -1 -0.72 -0.42 -0.98 0 -0.5 " +
            "C 0.42 -0.98 1 -0.72 1 -0.28 C 1 0.22 0.3 0.68 0 0.9 Z",
    )

    private fun starPath(points: Int, inner: Float): OwlPath {
        val commands = ArrayList<PathCommand>()
        for (i in 0 until points * 2) {
            val radius = if (i % 2 == 0) 1f else inner
            val angle = -PI / 2 + i * PI / points
            val x = (radius * cos(angle)).toFloat()
            val y = (radius * sin(angle)).toFloat()
            commands += if (i == 0) PathCommand.MoveTo(x, y) else PathCommand.LineTo(x, y)
        }
        commands += PathCommand.Close
        return OwlPath(commands)
    }
}

/** One star or sparkle around the cheering owl. */
private class Sparkle(
    val x: Float,
    val y: Float,
    val size: Float,
    val groupA: Boolean,
    val isStar: Boolean,
    val color: Long,
)

private val SPARKLES = listOf(
    Sparkle(12f, 14f, 5.5f, groupA = true, isStar = false, color = OwlColors.SPARKLE_GOLD),
    Sparkle(88f, 17f, 5f, groupA = false, isStar = true, color = OwlColors.SPARKLE_GOLD),
    Sparkle(93f, 61f, 3.8f, groupA = true, isStar = false, color = OwlColors.SPARKLE_BLUE),
    Sparkle(7f, 62f, 3.8f, groupA = false, isStar = false, color = OwlColors.SPARKLE_BLUE),
    Sparkle(88f, 79f, 3.6f, groupA = false, isStar = true, color = OwlColors.SPARKLE_GOLD),
    Sparkle(13f, 82f, 3.4f, groupA = true, isStar = true, color = OwlColors.SPARKLE_GOLD),
)

/** Belly marks as x, y pairs. */
private val BELLY_MARKS = floatArrayOf(43.5f, 74.5f, 50f, 74.5f, 56.5f, 74.5f, 46.8f, 81f, 53.2f, 81f)

/** Toes as x, y pairs (left foot; the right foot is a mirror image). */
private val TOES = floatArrayOf(39.6f, 91.3f, 42.6f, 91.8f, 45.6f, 91.3f)

/** Draws the owl for one [pose] in the [OWL_BOX] × [OWL_BOX] box. */
internal fun drawOwl(canvas: OwlCanvas, pose: OwlPose) {
    with(canvas) {
        drawShadow(pose)
        layer {
            translate(0f, -pose.lift)
            scale(pose.scaleX, pose.scaleY, 50f, GROUND)
            drawBody()
            drawWing(pose.leftWing, mirrored = false)
            drawWing(pose.rightWing, mirrored = true)
            layer {
                translate(0f, pose.headDrop)
                rotate(pose.headTilt, NECK_X, NECK_Y)
                drawHead(pose)
            }
        }
        drawBubble(pose)
        drawSparkles(pose)
        drawHeart(pose)
    }
}

/** A soft shadow on the ground. It gets smaller when the owl jumps. */
private fun OwlCanvas.drawShadow(pose: OwlPose) {
    val k = (1f - pose.lift / 18f).coerceIn(0.4f, 1f)
    oval(50f, 94.6f, 21f * k * pose.scaleX, 2.4f * k, OwlColors.SHADOW, alpha = 0.14f * k)
}

private fun OwlCanvas.drawBody() {
    // A darker oval behind a lighter one gives a soft shade at the bottom right.
    oval(50f, 70.5f, 26f, 21.5f, OwlColors.BODY_SHADE)
    oval(48.8f, 69.6f, 24.8f, 20.4f, OwlColors.BODY)
    oval(50f, 75f, 16.5f, 14f, OwlColors.BELLY)
    for (i in 0 until BELLY_MARKS.size step 2) {
        layer {
            translate(BELLY_MARKS[i], BELLY_MARKS[i + 1])
            stroke(OwlShapes.featherMark, OwlColors.BELLY_MARK, 1.3f)
        }
    }
    for (i in 0 until TOES.size step 2) {
        oval(TOES[i], TOES[i + 1], 2.2f, 1.8f, OwlColors.FEET)
        oval(100f - TOES[i], TOES[i + 1], 2.2f, 1.8f, OwlColors.FEET)
    }
}

/** [raise] is in degrees: 0 = down at the side. The right wing is the left wing in a mirror. */
private fun OwlCanvas.drawWing(raise: Float, mirrored: Boolean) {
    // A raised wing moves out a little, so the big head does not hide it.
    val out = (raise / 130f).coerceIn(0f, 1.2f)
    layer {
        if (mirrored) scale(-1f, 1f, 50f, 0f)
        translate(SHOULDER_X - 3.5f * out, SHOULDER_Y - 1.5f * out)
        rotate(raise, 0f, 0f)
        fill(OwlShapes.wing, OwlColors.WING)
        stroke(OwlShapes.wingFeathers, OwlColors.WING_LINE, 1.1f)
    }
}

private fun OwlCanvas.drawHead(pose: OwlPose) {
    // Ear tufts first, so the head covers their base.
    fill(OwlShapes.tuft, OwlColors.TUFT)
    layer {
        scale(-1f, 1f, 50f, 0f)
        fill(OwlShapes.tuft, OwlColors.TUFT)
    }
    oval(50f, 45.5f, 28f, 23f, OwlColors.BODY_SHADE)
    oval(48.9f, 44.6f, 26.9f, 22f, OwlColors.BODY)
    // The light face: two circles around the eyes.
    oval(EYE_LEFT_X, EYE_Y, 13.8f, 13.8f, OwlColors.FACE)
    oval(EYE_RIGHT_X, EYE_Y, 13.8f, 13.8f, OwlColors.FACE)
    if (pose.blush > HIDDEN) {
        oval(30f, 57f, 4.6f, 2.7f, OwlColors.BLUSH, alpha = 0.7f * pose.blush)
        oval(70f, 57f, 4.6f, 2.7f, OwlColors.BLUSH, alpha = 0.7f * pose.blush)
    }
    drawEye(EYE_LEFT_X, pose)
    drawEye(EYE_RIGHT_X, pose)
    drawBeak(pose)
    drawCap(pose)
}

private fun OwlCanvas.drawEye(cx: Float, pose: OwlPose) {
    val cy = EYE_Y
    val open = (pose.eyeOpen * (1f - pose.happyEyes)).coerceIn(0f, 1f)
    if (open > HIDDEN) {
        layer {
            scale(1f, open, cx, cy)
            oval(cx, cy, 10.6f, 10.6f, OwlColors.EYE_RING)
            oval(cx, cy, 9.6f, 9.6f, OwlColors.WHITE)
            val px = cx + 3.2f * pose.lookX.coerceIn(-1f, 1f)
            val py = cy + 3f * pose.lookY.coerceIn(-1f, 1f)
            oval(px, py, 5.6f, 5.6f, OwlColors.PUPIL)
            oval(px - 1.9f, py - 2f, 2.1f, 2.1f, OwlColors.WHITE)
            oval(px + 2f, py + 1.9f, 0.95f, 0.95f, OwlColors.WHITE)
        }
    }
    // A closed lid line while blinking.
    val lid = (1f - pose.eyeOpen) * (1f - pose.happyEyes)
    if (lid > HIDDEN) {
        layer {
            translate(cx, cy)
            stroke(OwlShapes.closedEye, OwlColors.EYE_LINE, 2.3f, alpha = min(1f, lid * 1.5f))
        }
    }
    if (pose.happyEyes > HIDDEN) {
        layer {
            translate(cx, cy)
            stroke(OwlShapes.happyEye, OwlColors.EYE_LINE, 2.6f, alpha = pose.happyEyes)
        }
    }
}

private fun OwlCanvas.drawBeak(pose: OwlPose) {
    val open = pose.beakOpen.coerceIn(0f, 1f)
    // The open mouth grows down from its top edge. At most 75 %: a full "D" looks too long.
    val mouthAlpha = (open / 0.15f).coerceIn(0f, 1f)
    if (open > HIDDEN) {
        layer {
            scale(1f, MOUTH_MAX_OPEN * open, 50f, MOUTH_TOP)
            fill(OwlShapes.mouth, OwlColors.MOUTH, mouthAlpha)
            fill(OwlShapes.tongue, OwlColors.TONGUE, mouthAlpha)
        }
    }
    // The closed smile fades out while the mouth opens.
    val smile = pose.smile.coerceIn(0f, 1f) * (1f - mouthAlpha)
    if (smile > HIDDEN) stroke(OwlShapes.smile, OwlColors.SMILE, 1.7f, smile)
    fill(OwlShapes.beak, OwlColors.BEAK)
}

private fun OwlCanvas.drawCap(pose: OwlPose) {
    layer {
        rotate(-6f, 50f, 26f)
        fill(OwlShapes.capBase, OwlColors.CAP)
        // The board: a darker copy a bit lower shows its edge. The stroke rounds the corners.
        layer {
            translate(0f, 1.6f)
            fill(OwlShapes.capBoard, OwlColors.CAP_EDGE)
            stroke(OwlShapes.capBoard, OwlColors.CAP_EDGE, 1.6f)
        }
        fill(OwlShapes.capBoard, OwlColors.CAP_TOP)
        stroke(OwlShapes.capBoard, OwlColors.CAP_TOP, 1.6f)
        stroke(OwlShapes.tasselCord, OwlColors.GOLD, 1.2f)
        layer {
            rotate(pose.tassel, TASSEL_X, TASSEL_Y)
            stroke(OwlShapes.tasselString, OwlColors.GOLD, 1.2f)
            fill(OwlShapes.tasselEnd, OwlColors.GOLD)
            oval(TASSEL_X, 29.9f, 1.8f, 0.9f, OwlColors.GOLD_DARK)
        }
        oval(50f, 21.5f, 1.7f, 1.7f, OwlColors.GOLD)
    }
}

/** The "…" thought bubble at the top right. It grows a little while it appears. */
private fun OwlCanvas.drawBubble(pose: OwlPose) {
    val a = pose.bubble.coerceIn(0f, 1f)
    if (a <= HIDDEN) return
    layer {
        val s = 0.6f + 0.4f * a
        scale(s, s, 74f, 32f)
        bubbleOval(74f, 31.5f, 1.8f, 1.8f, a)
        bubbleOval(78f, 25.5f, 2.8f, 2.8f, a)
        bubbleOval(85f, 12f, 11.5f, 8.5f, a)
        dot(79.5f, pose.dot1, a)
        dot(85f, pose.dot2, a)
        dot(90.5f, pose.dot3, a)
    }
}

private fun OwlCanvas.bubbleOval(cx: Float, cy: Float, rx: Float, ry: Float, alpha: Float) {
    oval(cx, cy, rx + 0.7f, ry + 0.7f, OwlColors.BUBBLE_LINE, alpha)
    oval(cx, cy, rx, ry, OwlColors.WHITE, alpha)
}

private fun OwlCanvas.dot(cx: Float, value: Float, alpha: Float) {
    val v = value.coerceIn(0f, 1f)
    if (v <= HIDDEN) return
    // A dot grows a little while it appears.
    val r = 1.9f * (0.6f + 0.4f * v)
    oval(cx, 12f, r, r, OwlColors.DOT, alpha * v)
}

private fun OwlCanvas.drawSparkles(pose: OwlPose) {
    val a = pose.sparkles.coerceIn(0f, 1f)
    if (a <= HIDDEN) return
    for (i in SPARKLES.indices) {
        val sp = SPARKLES[i]
        val size = sp.size * a * (if (sp.groupA) pose.twinkleA else pose.twinkleB)
        if (size <= HIDDEN) continue
        layer {
            translate(sp.x, sp.y)
            scale(size, size, 0f, 0f)
            val shape = if (sp.isStar) OwlShapes.star else OwlShapes.sparkle
            fill(shape, sp.color, a)
            // A thin stroke in the same color makes the star corners round.
            if (sp.isStar) stroke(shape, sp.color, 0.3f, a)
        }
    }
}

private fun OwlCanvas.drawHeart(pose: OwlPose) {
    val h = pose.heart.coerceIn(0f, 1.2f)
    if (h <= HIDDEN) return
    layer {
        translate(14f, 30f - pose.heartRise)
        scale(5f * h, 5f * h, 0f, 0f)
        fill(OwlShapes.heart, OwlColors.HEART, alpha = min(1f, h * 1.5f))
    }
}
