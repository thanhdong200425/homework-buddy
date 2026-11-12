package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.ReviewSessionEntity
import java.time.Instant

@Dao
interface ReviewSessionDao {
    @Insert
    suspend fun insert(session: ReviewSessionEntity)

    @Query("SELECT * FROM review_sessions WHERE id = :id")
    suspend fun byId(id: String): ReviewSessionEntity?

    /** A missing id changes nothing. */
    @Query("UPDATE review_sessions SET completedAt = :completedAt WHERE id = :id")
    suspend fun complete(id: String, completedAt: Instant)

    /** The end time of every finished review session of one child, oldest first. The M4 streak uses it. */
    @Query(
        """
        SELECT completedAt FROM review_sessions
        WHERE profileId = :profileId AND completedAt IS NOT NULL
        ORDER BY completedAt ASC
        """,
    )
    suspend fun completedAtOfFinished(profileId: String): List<Instant>
}
