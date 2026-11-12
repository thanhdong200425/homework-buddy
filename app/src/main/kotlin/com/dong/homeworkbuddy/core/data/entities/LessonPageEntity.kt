package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One page photo of a lesson. The JPEG file is in filesDir; this row only knows where.
 * - lesson deleted → the page row is deleted (CASCADE). RoomLessonRepository deletes the file.
 * - No position column: the pages are read in rowid order, which is the save order (same as photos).
 */
@Entity(
    tableName = "lesson_pages",
    foreignKeys = [
        ForeignKey(
            entity = LessonEntity::class,
            parentColumns = ["id"],
            childColumns = ["lessonId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["lessonId"])],
)
data class LessonPageEntity(
    // UUID made on the tablet. It is also the file name.
    @PrimaryKey val id: String,
    val lessonId: String,
    // Relative to filesDir, for example "lessons/<lessonId>/<photoId>.jpg".
    // Why relative: the absolute filesDir path can change (app restore, other user), the relative one does not.
    val path: String,
)
