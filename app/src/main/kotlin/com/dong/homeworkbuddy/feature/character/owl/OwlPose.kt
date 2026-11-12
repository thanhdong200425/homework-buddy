package com.dong.homeworkbuddy.feature.character.owl

/** The wing angle when the owl is calm. 0 = the wing hangs straight down. */
internal const val REST_WING = 6f

/**
 * One frame of the owl as plain numbers. The drawing reads only this class.
 * Two poses can be mixed with [lerp], so a mood change has no jump.
 *
 * Units: lengths are in the owl's 100 × 100 box, angles are in degrees, all other values are 0..1.
 * "Left" and "right" are as the child sees the owl.
 */
internal data class OwlPose(
    /** How far the whole owl is off the ground (a jump). */
    val lift: Float = 0f,
    /** Width scale of the owl, around the feet (breathing, squash). */
    val scaleX: Float = 1f,
    /** Height scale of the owl, around the feet. */
    val scaleY: Float = 1f,
    /** Head rotation around the neck. Negative: the top of the head goes to the left. */
    val headTilt: Float = 0f,
    /** The head moves down by this much (a nod). */
    val headDrop: Float = 0f,
    /** 1 = eyes open, 0 = eyes closed (a blink). */
    val eyeOpen: Float = 1f,
    /** 1 = happy closed eyes, drawn as two arcs. */
    val happyEyes: Float = 0f,
    /** Where the pupils look, -1..1. Negative = to the left. */
    val lookX: Float = 0f,
    /** Where the pupils look, -1..1. Negative = up. */
    val lookY: Float = 0f,
    /** 1 = the beak is wide open. */
    val beakOpen: Float = 0f,
    /** 1 = a small smile. */
    val smile: Float = 0f,
    /** Pink cheeks. */
    val blush: Float = 0.35f,
    /** Left wing raise in degrees. 0 = down at the side, about 130 = up in the air. */
    val leftWing: Float = REST_WING,
    /** Right wing raise in degrees. */
    val rightWing: Float = REST_WING,
    /** Tassel swing on the cap, in degrees. */
    val tassel: Float = 0f,
    /** Stars and sparkles around the owl. */
    val sparkles: Float = 0f,
    /** Size of the first group of sparkles (they twinkle). */
    val twinkleA: Float = 1f,
    /** Size of the second group of sparkles. */
    val twinkleB: Float = 1f,
    /** The thought bubble. */
    val bubble: Float = 0f,
    /** The three dots in the thought bubble. */
    val dot1: Float = 0f,
    val dot2: Float = 0f,
    val dot3: Float = 0f,
    /** The small heart. */
    val heart: Float = 0f,
    /** The heart moves up by this much (it floats). */
    val heartRise: Float = 0f,
)

/** Mixes two poses. [f] = 0 gives [a], [f] = 1 gives [b]. */
internal fun lerp(a: OwlPose, b: OwlPose, f: Float): OwlPose {
    fun mix(x: Float, y: Float) = x + (y - x) * f
    return OwlPose(
        lift = mix(a.lift, b.lift),
        scaleX = mix(a.scaleX, b.scaleX),
        scaleY = mix(a.scaleY, b.scaleY),
        headTilt = mix(a.headTilt, b.headTilt),
        headDrop = mix(a.headDrop, b.headDrop),
        eyeOpen = mix(a.eyeOpen, b.eyeOpen),
        happyEyes = mix(a.happyEyes, b.happyEyes),
        lookX = mix(a.lookX, b.lookX),
        lookY = mix(a.lookY, b.lookY),
        beakOpen = mix(a.beakOpen, b.beakOpen),
        smile = mix(a.smile, b.smile),
        blush = mix(a.blush, b.blush),
        leftWing = mix(a.leftWing, b.leftWing),
        rightWing = mix(a.rightWing, b.rightWing),
        tassel = mix(a.tassel, b.tassel),
        sparkles = mix(a.sparkles, b.sparkles),
        twinkleA = mix(a.twinkleA, b.twinkleA),
        twinkleB = mix(a.twinkleB, b.twinkleB),
        bubble = mix(a.bubble, b.bubble),
        dot1 = mix(a.dot1, b.dot1),
        dot2 = mix(a.dot2, b.dot2),
        dot3 = mix(a.dot3, b.dot3),
        heart = mix(a.heart, b.heart),
        heartRise = mix(a.heartRise, b.heartRise),
    )
}
