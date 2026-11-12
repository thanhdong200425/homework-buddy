package com.dong.homeworkbuddy.feature.character.owl

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.MotionDurationScale
import com.dong.homeworkbuddy.feature.character.Mood
import kotlinx.coroutines.flow.collectLatest
import kotlin.coroutines.coroutineContext

/** How long a mood change blends from the old pose into the new animation. */
private const val BLEND_MILLIS = 450

private const val NOT_STARTED = Long.MIN_VALUE
private const val LOOP_NANOS = LOOP_MILLIS * 1_000_000L

/**
 * The animation state of one owl. All values are snapshot state, and [pose] is read only in the
 * draw phase. So a new frame only redraws the owl; it does not recompose it.
 *
 * @param animateAtStart false when the system "remove animations" setting is on, or in a preview.
 */
@Stable
internal class OwlMotion(initialMood: Mood, animateAtStart: Boolean) {
    private var mood by mutableStateOf(initialMood)

    /** The pose at the moment of the last mood change. Null when no blend is running. */
    private var fromPose by mutableStateOf<OwlPose?>(null)
    private val blend = Animatable(1f)

    private var frameNanos by mutableLongStateOf(0L)
    private var moodStartNanos by mutableLongStateOf(NOT_STARTED)

    /** False: show [OwlPoses.still] for the mood, no loop. */
    var animate by mutableStateOf(animateAtStart)
        private set

    /** The pose to draw now. Call it in the draw phase. */
    fun pose(): OwlPose {
        val target = if (animate) OwlPoses.at(mood, secondsInMood()) else OwlPoses.still(mood)
        val from = fromPose ?: return target
        return lerp(from, target, blend.value)
    }

    /**
     * Starts the new mood. The old pose stays as the start of a short blend, so there is no jump.
     * When a second change comes during a blend, it starts from the pose shown at that moment.
     */
    suspend fun changeTo(newMood: Mood) {
        if (newMood == mood) return
        fromPose = pose()
        mood = newMood
        moodStartNanos = NOT_STARTED
        blend.snapTo(0f)
        // With "remove animations" on, Compose ends this tween at once (duration scale 0).
        blend.animateTo(1f, tween(BLEND_MILLIS, easing = FastOutSlowInEasing))
        fromPose = null
    }

    /**
     * The frame clock. It runs only while animations are on, and it watches the system setting
     * through [MotionDurationScale] (Compose puts it in the effect coroutine context).
     */
    suspend fun runClock() {
        val durationScale = coroutineContext[MotionDurationScale]
        snapshotFlow { durationScale == null || durationScale.scaleFactor > 0f }
            .collectLatest { on ->
                animate = on
                if (!on) return@collectLatest
                moodStartNanos = NOT_STARTED
                while (true) {
                    withInfiniteAnimationFrameNanos { now ->
                        if (moodStartNanos == NOT_STARTED) moodStartNanos = now
                        frameNanos = now
                    }
                }
            }
    }

    private fun secondsInMood(): Float {
        val start = moodStartNanos
        if (start == NOT_STARTED) return 0f
        // Wrap at the loop length: every mood loop fits it, and Float seconds stay exact.
        val elapsed = (frameNanos - start).coerceAtLeast(0L) % LOOP_NANOS
        return elapsed / 1_000_000_000f
    }
}
