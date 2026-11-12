package com.dong.homeworkbuddy.core.time

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The only place that knows the current time and "today".
 *
 * - All dates use [ZONE] (Vietnam time), never the device time zone.
 * - Why: the tablet zone can be wrong or change, but streaks and review due dates must not move.
 */
interface AppClock {
    fun now(): Instant

    /** Today's date in [ZONE]. */
    fun today(): LocalDate = dateOf(now())

    /** The date of [instant] in [ZONE]. */
    fun dateOf(instant: Instant): LocalDate = instant.atZone(ZONE).toLocalDate()

    companion object {
        val ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    }
}

/** The real clock. Only the instant comes from [clock]. Its zone is not used. */
class SystemAppClock(private val clock: Clock = Clock.systemUTC()) : AppClock {
    override fun now(): Instant = clock.instant()
}

/** A clock for tests. Change [instant] to move time. */
class FixedAppClock(var instant: Instant) : AppClock {
    override fun now(): Instant = instant
}
