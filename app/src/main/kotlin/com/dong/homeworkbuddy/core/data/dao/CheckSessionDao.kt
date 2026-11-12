package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.CheckSessionEntity
import java.time.Instant

@Dao
interface CheckSessionDao {
    @Insert
    suspend fun insert(session: CheckSessionEntity)

    @Query("SELECT * FROM check_sessions WHERE id = :id")
    suspend fun byId(id: String): CheckSessionEntity?

    @Query("UPDATE check_sessions SET completedAt = :completedAt WHERE id = :id")
    suspend fun complete(id: String, completedAt: Instant)

    /** The end time of every finished session of one child, oldest first. The M4 streak uses it. */
    @Query(
        """
        SELECT completedAt FROM check_sessions
        WHERE profileId = :profileId AND completedAt IS NOT NULL
        ORDER BY completedAt ASC
        """,
    )
    suspend fun completedAtOfFinished(profileId: String): List<Instant>
}
