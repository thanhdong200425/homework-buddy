package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant

/**
 * One review session of one child (M3).
 * - profile deleted → the session is deleted (CASCADE), and by CASCADE its attempts.
 */
@Entity(
    tableName = "review_sessions",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["profileId"])],
)
data class ReviewSessionEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    val profileId: String,
    val startedAt: Instant,
    // Null while the session is open. The streak (M4) counts only sessions with a value here.
    val completedAt: Instant?,
)
