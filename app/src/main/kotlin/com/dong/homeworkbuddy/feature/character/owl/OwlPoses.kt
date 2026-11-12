package com.dong.homeworkbuddy.feature.character.owl

import com.dong.homeworkbuddy.feature.character.Mood
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Every mood loop repeats after this time. All periods below divide it (0.4, 0.8, 1.2, 1.6, 2.4,
 * 3.2, 4.8, 6.4, 9.6 s). So the clock can wrap at this time without a jump, and Float time stays exact.
 */
internal const val LOOP_MILLIS = 19_200L
internal const val LOOP_SECONDS = LOOP_MILLIS / 1000f

private const val BREATH_PERIOD = 3.2f
private const val BLINK_CYCLE = 4.8f
private const val HAPPY_CYCLE = 2.4f
private const val CHEER_CYCLE = 1.6f
private const val THINK_CYCLE = 2.4f
private const val ENCOURAGE_CYCLE = 2.4f

private const val HAPPY_WING = 28f
private const val CHEER_WING = 130f
private const val WAVE_WING = 120f
private const val THINK_TILT = -9f
private const val ENCOURAGE_TILT = 4f
private const val THINK_LOOK_X = 0.6f
private const val THINK_LOOK_Y = -0.75f

/** The pose of each mood: a still pose and a pose over time. Pure math, no Android. */
internal object OwlPoses {
    /** The pose when animations are off, and in previews. It shows the main idea of the mood. */
    fun still(mood: Mood): OwlPose = when (mood) {
        Mood.IDLE -> OwlPose()

        Mood.HAPPY -> OwlPose(
            happyEyes = 1f,
            smile = 1f,
            blush = 0.9f,
            leftWing = HAPPY_WING,
            rightWing = HAPPY_WING,
        )

        Mood.CHEER -> OwlPose(
            happyEyes = 1f,
            smile = 1f,
            beakOpen = 1f,
            blush = 1f,
            leftWing = CHEER_WING,
            rightWing = CHEER_WING,
            sparkles = 1f,
            twinkleA = 1f,
            twinkleB = 0.75f,
        )

        Mood.THINK -> OwlPose(
            headTilt = THINK_TILT,
            lookX = THINK_LOOK_X,
            lookY = THINK_LOOK_Y,
            bubble = 1f,
            dot1 = 1f,
            dot2 = 1f,
            dot3 = 1f,
        )

        Mood.ENCOURAGE -> OwlPose(
            headTilt = ENCOURAGE_TILT,
            smile = 0.85f,
            blush = 0.75f,
            rightWing = WAVE_WING,
            heart = 1f,
        )
    }

    /** The pose of [mood] at [t] seconds after the mood started. */
    fun at(mood: Mood, t: Float): OwlPose {
        val time = t.mod(LOOP_SECONDS)
        return when (mood) {
            Mood.IDLE -> idle(time)
            Mood.HAPPY -> happy(time)
            Mood.CHEER -> cheer(time)
            Mood.THINK -> think(time)
            Mood.ENCOURAGE -> encourage(time)
        }
    }

    /** Calm: slow breathing, a blink every 4.8 s, the eyes look around a little, the tassel sways. */
    private fun idle(t: Float): OwlPose {
        val breath = wave(t, BREATH_PERIOD)
        return OwlPose(
            scaleX = 1f - 0.008f * breath,
            scaleY = 1f + 0.018f * breath,
            eyeOpen = blink(t),
            lookX = 0.25f * wave(t, 9.6f),
            lookY = 0.12f * wave(t, 6.4f),
            leftWing = REST_WING + 2f * breath,
            rightWing = REST_WING + 2f * breath,
            tassel = 5f * wave(t, 2.4f),
        )
    }

    /** Two small hops, then a short rest. Happy eyes, a smile, the wings flap a little. */
    private fun happy(t: Float): OwlPose {
        val c = t.mod(HAPPY_CYCLE)
        val breath = wave(t, BREATH_PERIOD)
        val lift = hop(c, 0.12f, 0.52f, 4f) + hop(c, 0.60f, 0.94f, 2.6f)
        // Squash before the first hop, between the hops, and after the last landing.
        val squash = 0.05f * bump(c, 0f, 0.12f) + 0.07f * bump(c, 0.52f, 0.60f) + 0.05f * bump(c, 0.94f, 1.10f)
        val flap = 12f * wave(c, 0.4f) * bump(c, 0.05f, 1.15f)
        return OwlPose(
            lift = lift,
            scaleX = 1f - 0.008f * breath + squash,
            scaleY = 1f + 0.018f * breath - squash,
            happyEyes = 1f,
            smile = 1f,
            blush = 0.9f,
            leftWing = HAPPY_WING + flap,
            rightWing = HAPPY_WING + flap,
            tassel = 6f * wave(c, 1.2f),
        )
    }

    /** A big jump with the wings up, an open beak, and twinkling stars. */
    private fun cheer(t: Float): OwlPose {
        val c = t.mod(CHEER_CYCLE)
        val lift = hop(c, 0.22f, 0.74f, 7.5f)
        // Crouch, stretch in the air, squash on landing.
        val squash = 0.08f * bump(c, 0f, 0.22f) - 0.04f * bump(c, 0.22f, 0.74f) + 0.07f * bump(c, 0.74f, 0.94f)
        val flutter = 10f * wave(c, 0.4f)
        val twinkle = wave(t, 0.8f)
        return OwlPose(
            lift = lift,
            scaleX = 1f + squash,
            scaleY = 1f - squash,
            happyEyes = 1f,
            smile = 1f,
            beakOpen = 0.85f + 0.15f * wave(c, 0.8f),
            blush = 1f,
            leftWing = CHEER_WING + flutter,
            rightWing = CHEER_WING + flutter,
            tassel = 10f * wave(c, 0.8f),
            sparkles = 1f,
            twinkleA = 0.75f + 0.25f * twinkle,
            twinkleB = 0.75f - 0.25f * twinkle,
        )
    }

    /** Head tilt, eyes look up to the bubble, the dots appear one by one and start again. */
    private fun think(t: Float): OwlPose {
        val c = t.mod(THINK_CYCLE)
        val breath = wave(t, BREATH_PERIOD)
        val fadeOut = 1f - smoothstep(1.9f, 2.25f, c)
        return OwlPose(
            scaleX = 1f - 0.008f * breath,
            scaleY = 1f + 0.018f * breath,
            headTilt = THINK_TILT + 1.5f * wave(t, BREATH_PERIOD),
            eyeOpen = blink(t),
            lookX = THINK_LOOK_X + 0.06f * wave(t, 4.8f),
            lookY = THINK_LOOK_Y,
            leftWing = REST_WING + 2f * breath,
            rightWing = REST_WING + 2f * breath,
            tassel = 4f * wave(t, BREATH_PERIOD),
            bubble = 1f,
            dot1 = smoothstep(0.15f, 0.30f, c) * fadeOut,
            dot2 = smoothstep(0.55f, 0.70f, c) * fadeOut,
            dot3 = smoothstep(0.95f, 1.10f, c) * fadeOut,
        )
    }

    /** A kind nod, the right wing waves, a soft smile, and a small floating heart. */
    private fun encourage(t: Float): OwlPose {
        val c = t.mod(ENCOURAGE_CYCLE)
        val breath = wave(t, BREATH_PERIOD)
        val nod = bump(c, 0.3f, 0.9f)
        return OwlPose(
            scaleX = 1f - 0.008f * breath,
            scaleY = 1f + 0.018f * breath,
            headTilt = ENCOURAGE_TILT,
            headDrop = 2.4f * nod,
            eyeOpen = blink(t),
            smile = 0.85f,
            blush = 0.75f,
            leftWing = REST_WING + 2f * breath,
            rightWing = WAVE_WING + 15f * wave(c, 0.8f),
            tassel = 5f * wave(t, 2.4f) + 4f * nod,
            heart = 0.92f + 0.08f * wave(c, 1.2f),
            heartRise = 1.2f * wave(t, 2.4f),
        )
    }
}

/** 1 = eyes open. A blink at 3.0 s in every 4.8 s cycle; once per loop it is a double blink. */
internal fun blink(t: Float): Float {
    val index = floor(t / BLINK_CYCLE).toInt()
    val local = t - index * BLINK_CYCLE
    var closed = bump(local, 3.0f, 3.16f)
    if (index.mod(4) == 2) closed = max(closed, bump(local, 3.3f, 3.46f))
    return 1f - closed
}

/** A sine wave from -1 to 1. */
private fun wave(t: Float, period: Float): Float = sin(2f * PI.toFloat() * t / period)

/** Goes 0 → 1 → 0 between [start] and [end] (half a sine). 0 outside. */
private fun bump(t: Float, start: Float, end: Float): Float {
    if (t <= start || t >= end) return 0f
    return sin(PI.toFloat() * (t - start) / (end - start))
}

/** A jump between [start] and [end]: up to [height] and down again, like a ball. */
private fun hop(t: Float, start: Float, end: Float, height: Float): Float {
    if (t <= start || t >= end) return 0f
    val u = (t - start) / (end - start)
    return height * 4f * u * (1f - u)
}

/** 0 before [from], 1 after [to], a soft curve between. */
private fun smoothstep(from: Float, to: Float, x: Float): Float {
    val u = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}
