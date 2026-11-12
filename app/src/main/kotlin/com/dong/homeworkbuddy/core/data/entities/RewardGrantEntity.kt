package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant
import java.time.LocalDate

/**
 * A reward the child earned (server/CONTRACT.md §15).
 * - Written only from server changes: pull, the answer of a reward.use decision, and bootstrap.
 * - Not synced: no sync triggers, and it is not in SYNC_TABLES. The server owns this data.
 * - profile deleted → its grants are deleted (CASCADE).
 */
@Entity(
    tableName = "reward_grants",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    // One index for the foreign key: KidMenu and the rewards screen read the grants of one child.
    indices = [Index(value = ["profileId"])],
)
data class RewardGrantEntity(
    // UUID made by the server.
    @PrimaryKey val id: String,
    val profileId: String,
    // emoji, title and streakDays are a copy from the moment the child earned it.
    val emoji: String,
    val title: String,
    val streakDays: Int,
    // Vietnam date: the day the streak reached streakDays.
    val earnedOn: LocalDate,
    // When the server made the grant.
    val earnedAt: Instant,
    // Null = not used yet.
    val usedAt: Instant?,
    // Tablet only: false until the child closed the "new reward" popup.
    val seenByKid: Boolean,
)
