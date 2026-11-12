package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.feature.check.PhotoKind

/** One photo of a session. The JPEG file is in filesDir; this row only knows where. */
@Entity(
    tableName = "photos",
    foreignKeys = [
        ForeignKey(
            entity = CheckSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionId"])],
)
data class PhotoEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    // Saved by name: "TASK", "ANSWER" or "FIX".
    val kind: PhotoKind,
    // Relative to filesDir, for example "photos/<sessionId>/<photoId>.jpg".
    // Why relative: the absolute filesDir path can change (app restore, other user), the relative one does not.
    val path: String,
)
