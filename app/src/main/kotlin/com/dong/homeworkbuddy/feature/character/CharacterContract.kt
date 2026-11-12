package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.core.time.AppClock
import java.time.Instant

// The contract for M4: the owl character (2D, drawn with Compose) and the streak per child.
// Decisions (user, 2026-11-11):
// - 2D owl drawn in code, no Blender and no 3D engine (lighter, free, no asset files).
// - The owl is big on KidMenu with the streak, and small in a corner during check, review and add-lesson.
// - CHEER after the first finished session of the day ("🔥 Chuỗi N ngày!"), with extra praise at the
//   milestones in [StreakMilestones].
// Built by three parts at the same time:
// - owl: OwlCharacter.kt (the drawing and the 5 animations)
// - logic: RoomStreakSource, celebration in CheckFlowViewModel and ReviewViewModel, tests
// - ui: KidMenu with the big owl and the streak, the small owl in the flows, the celebration on Summary
// Change this file only on purpose.

/** What the owl shows. Each mood has its own animation. */
enum class Mood {
    /** Calm: breathing and blinking. */
    IDLE,

    /** A right answer: a small happy jump. */
    HAPPY,

    /** A streak celebration: a big jump with wings up and small stars. */
    CHEER,

    /** The app is reading or grading: head tilt, eyes up, "…" bubble. */
    THINK,

    /** A wrong answer or an error: a kind nod, one wing waves. Never sad or scary. */
    ENCOURAGE,
}

/** The streak for KidMenu. [days] comes from [StreakCalculator.current]. */
data class StreakInfo(val days: Int, val doneToday: Boolean)

/**
 * Set on the Summary step when this session was the child's first finished session today.
 * [milestone] is true when [days] is in [StreakMilestones.DAYS].
 */
data class StreakCelebration(val days: Int, val milestone: Boolean)

object StreakMilestones {
    val DAYS: Set<Int> = setOf(5, 10, 20, 30, 50, 100)
}

/** The finished sessions of one child. RoomStreakSource reads check_sessions and review_sessions. */
fun interface StreakSource {
    /** completedAt of every finished check session and review session of this child, in any order. */
    suspend fun completedTimes(profileId: String): List<Instant>
}

/** Pure streak helpers on top of [StreakCalculator]. Dates use [AppClock] (Vietnam time). */
object Streaks {
    fun info(completedTimes: List<Instant>, clock: AppClock): StreakInfo {
        val today = clock.today()
        val doneDays = StreakCalculator.doneDays(completedTimes, clock)
        return StreakInfo(days = StreakCalculator.current(doneDays, today), doneToday = today in doneDays)
    }

    /**
     * Call it right after a session was saved as completed ([completedTimes] includes it).
     * Returns a celebration only when exactly one finished session is on today's date: the one just saved.
     * Why count sessions and not compare streaks: the streak can stay the same on a weekend or grow by
     * one on a weekday, but "first session today" is what the child should feel.
     */
    fun celebration(completedTimes: List<Instant>, clock: AppClock): StreakCelebration? {
        val today = clock.today()
        val todayCount = completedTimes.count { clock.dateOf(it) == today }
        if (todayCount != 1) return null
        val days = info(completedTimes, clock).days
        return StreakCelebration(days = days, milestone = days in StreakMilestones.DAYS)
    }
}
