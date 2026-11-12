package com.dong.homeworkbuddy.feature.character.owl

import com.dong.homeworkbuddy.feature.character.Mood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier
import kotlin.math.abs

class OwlPosesTest {
    /** Every Float value of a pose, by name. Reflection, so a new field is checked too. */
    private fun values(pose: OwlPose): Map<String, Float> = OwlPose::class.java.declaredFields
        .filter { it.type == Float::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers) }
        .associate { field ->
            field.isAccessible = true
            field.name to field.getFloat(pose)
        }

    /** The biggest normal change of each value in 2 ms. A bigger change would look like a jump. */
    private fun maxStep(name: String): Float = when (name) {
        "headTilt", "leftWing", "rightWing", "tassel" -> 0.5f
        "lift", "headDrop", "heartRise" -> 0.2f
        else -> 0.05f
    }

    @Test
    fun idleStillPoseIsTheCalmDefault() {
        assertEquals(OwlPose(), OwlPoses.still(Mood.IDLE))
    }

    @Test
    fun stillPosesShowEachMoodIdea() {
        val happy = OwlPoses.still(Mood.HAPPY)
        assertEquals(1f, happy.happyEyes)
        assertTrue(happy.smile > 0.5f)

        val cheer = OwlPoses.still(Mood.CHEER)
        assertTrue(cheer.leftWing > 100f && cheer.rightWing > 100f)
        assertEquals(1f, cheer.beakOpen)
        assertEquals(1f, cheer.sparkles)

        val think = OwlPoses.still(Mood.THINK)
        assertTrue(think.headTilt != 0f)
        assertTrue("eyes look up", think.lookY < 0f)
        assertEquals(1f, think.bubble)
        assertEquals(listOf(1f, 1f, 1f), listOf(think.dot1, think.dot2, think.dot3))

        val encourage = OwlPoses.still(Mood.ENCOURAGE)
        assertTrue("one wing waves", encourage.rightWing > 90f && encourage.leftWing < 20f)
        assertTrue(encourage.smile > 0.5f)
        assertTrue(encourage.heart > 0.5f)
    }

    @Test
    fun posesChangeSmoothlyAlsoAtTheLoopWrap() {
        val dt = 0.002f
        for (mood in Mood.entries) {
            var t = 0f
            var previous = values(OwlPoses.at(mood, 0f))
            // Go past the loop length, so the wrap back to 0 is checked too.
            while (t < LOOP_SECONDS + 0.5f) {
                t += dt
                val now = values(OwlPoses.at(mood, t))
                for ((name, value) in now) {
                    val step = abs(value - previous.getValue(name))
                    assertTrue("$mood $name jumps by $step at $t s", step <= maxStep(name))
                }
                previous = now
            }
        }
    }

    @Test
    fun loopsRepeatAfterLoopSeconds() {
        for (mood in Mood.entries) {
            for (t in listOf(0.1f, 0.5f, 1.234f, 3.08f, 7.7f)) {
                val first = values(OwlPoses.at(mood, t))
                val later = values(OwlPoses.at(mood, t + LOOP_SECONDS))
                for ((name, value) in first) {
                    assertEquals("$mood $name at $t s", value, later.getValue(name), 0.01f)
                }
            }
        }
    }

    @Test
    fun loopAtTimeZeroIsCloseToTheCalmStart() {
        // A mood starts from a calm frame, so the blend from the old mood looks soft.
        for (mood in Mood.entries) {
            val start = OwlPoses.at(mood, 0f)
            assertEquals("$mood lift", 0f, start.lift, 0.001f)
            assertEquals("$mood eyes", 1f, start.eyeOpen, 0.001f)
        }
    }

    @Test
    fun blinkIsShortAndRegular() {
        assertEquals(1f, blink(1f), 0f)
        assertTrue("closed in the middle of a blink", blink(3.08f) < 0.05f)
        assertTrue("next cycle blinks too", blink(4.8f + 3.08f) < 0.05f)
        // Once per loop there is a second blink right after the first.
        assertTrue(blink(2 * 4.8f + 3.38f) < 0.05f)
        assertEquals(1f, blink(3.38f), 0f)
        // Eyes are open most of the time.
        var closedSamples = 0
        val samples = 19_200
        for (i in 0 until samples) if (blink(i * LOOP_SECONDS / samples) < 0.5f) closedSamples++
        assertTrue("closed ${closedSamples * 100f / samples} % of the time", closedSamples < samples / 20)
    }

    @Test
    fun hopsGoUpAndComeBack() {
        fun maxLift(mood: Mood): Float {
            var best = 0f
            var t = 0f
            while (t < LOOP_SECONDS) {
                val lift = OwlPoses.at(mood, t).lift
                assertTrue("$mood is never below the ground", lift >= 0f)
                best = maxOf(best, lift)
                t += 0.005f
            }
            return best
        }
        val happy = maxLift(Mood.HAPPY)
        val cheer = maxLift(Mood.CHEER)
        assertTrue("happy hop $happy", happy in 2f..5f)
        assertTrue("cheer jumps higher: $cheer", cheer > happy)
        assertEquals(0f, maxLift(Mood.IDLE), 0f)
        assertEquals(0f, OwlPoses.at(Mood.HAPPY, 1.5f).lift, 0f)
    }

    @Test
    fun thinkDotsAppearOneByOneThenStartAgain() {
        fun dots(t: Float) = OwlPoses.at(Mood.THINK, t).let { listOf(it.dot1, it.dot2, it.dot3) }
        assertEquals(listOf(0f, 0f, 0f), dots(0.1f))
        val one = dots(0.4f)
        assertTrue(one[0] > 0.9f && one[1] == 0f && one[2] == 0f)
        val two = dots(0.8f)
        assertTrue(two[1] > 0.9f && two[2] == 0f)
        assertTrue(dots(1.3f).all { it > 0.9f })
        assertTrue("faded out before the next cycle", dots(2.3f).all { it < 0.01f })
    }

    @Test
    fun encourageWavesOneWingAndNods() {
        var minWave = Float.MAX_VALUE
        var maxWave = -Float.MAX_VALUE
        var maxNod = 0f
        var t = 0f
        while (t < 2.4f) {
            val pose = OwlPoses.at(Mood.ENCOURAGE, t)
            minWave = minOf(minWave, pose.rightWing)
            maxWave = maxOf(maxWave, pose.rightWing)
            maxNod = maxOf(maxNod, pose.headDrop)
            assertTrue("the other wing stays down", pose.leftWing < 20f)
            t += 0.01f
        }
        assertTrue("the wing moves: $minWave..$maxWave", maxWave - minWave > 20f)
        assertTrue("a nod: $maxNod", maxNod > 1f)
    }

    @Test
    fun lerpMixesEveryValue() {
        val a = OwlPoses.still(Mood.IDLE)
        val b = OwlPoses.still(Mood.CHEER)
        assertEquals(a, lerp(a, b, 0f))
        assertEquals(b, lerp(a, b, 1f))
        val half = values(lerp(a, b, 0.5f))
        val va = values(a)
        val vb = values(b)
        for ((name, value) in half) {
            assertEquals(name, (va.getValue(name) + vb.getValue(name)) / 2f, value, 0.0001f)
        }
        // A changed value really changes: lerp does not forget any field.
        val changed = OwlPose(
            lift = 9f, scaleX = 9f, scaleY = 9f, headTilt = 9f, headDrop = 9f, eyeOpen = 9f, happyEyes = 9f,
            lookX = 9f, lookY = 9f, beakOpen = 9f, smile = 9f, blush = 9f, leftWing = 9f, rightWing = 9f,
            tassel = 9f, sparkles = 9f, twinkleA = 9f, twinkleB = 9f, bubble = 9f, dot1 = 9f, dot2 = 9f,
            dot3 = 9f, heart = 9f, heartRise = 9f,
        )
        assertTrue(values(changed).values.all { it == 9f })
        assertEquals(changed, lerp(OwlPose(), changed, 1f))
    }
}
