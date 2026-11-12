package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import java.time.Instant

/** A photo that is already in R2 (`PUT /api/device/photos/<photoId>` answered 204). Not synced. */
@Entity(tableName = "photo_uploads")
data class PhotoUploadEntity(
    // The id of the photos or lesson_pages row (also the file name without ".jpg").
    @PrimaryKey val photoId: String,
    val uploadedAt: Instant,
)
