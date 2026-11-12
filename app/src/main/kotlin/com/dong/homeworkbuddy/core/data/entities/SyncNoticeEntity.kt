package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import java.time.Instant

/**
 * A short note for the parent about sync, for example "Bài này đã được xử lý trên web".
 * Parent mode shows the notes with [seen] = false. Not synced.
 */
@Entity(tableName = "sync_notices")
data class SyncNoticeEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    val text: String,
    val at: Instant,
    val seen: Boolean,
)
