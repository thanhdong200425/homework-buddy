package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant

/**
 * One "check homework" session of one child.
 * - Deleting the profile deletes its sessions (and by CASCADE their photos, questions and attempts).
 */
@Entity(
    tableName = "check_sessions",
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
data class CheckSessionEntity(
    @PrimaryKey val id: String,
    val profileId: String,
    // Epoch millis (see Converters).
    val startedAt: Instant,
    // Null while the session is open. The streak (M4) counts only sessions with a value here.
    val completedAt: Instant?,
)
