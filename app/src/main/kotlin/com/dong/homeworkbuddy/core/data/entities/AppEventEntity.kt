package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.core.common.AppEventKind
import java.time.Instant

/**
 * One app error (crash, network error, AI client error, …) for the web dashboard. Synced to the server.
 * - No foreign key: an event must stay when its profile is deleted.
 */
@Entity(tableName = "app_events")
data class AppEventEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    // Null when the error does not belong to one child.
    val profileId: String?,
    // Saved by name, for example "NETWORK".
    val kind: AppEventKind,
    // An error class name and a short code only. Never child text, never a token.
    val detail: String,
    val appVersion: String,
    val at: Instant,
)
