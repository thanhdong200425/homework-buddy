package com.dong.homeworkbuddy.feature.character

import com.dong.homeworkbuddy.core.data.AppDatabase
import java.time.Instant

/**
 * Reads the finished sessions of one child from Room: check sessions and review sessions.
 * - Only rows with a completedAt count. An open session (the child stopped in the middle) does not.
 * - It can throw a database error. The ViewModels catch it, so a streak error never blocks Summary.
 */
class RoomStreakSource(private val db: AppDatabase) : StreakSource {
    override suspend fun completedTimes(profileId: String): List<Instant> =
        db.checkSessionDao().completedAtOfFinished(profileId) +
            db.reviewSessionDao().completedAtOfFinished(profileId)
}
