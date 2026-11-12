package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.feature.help.NotifyResult
import com.dong.homeworkbuddy.feature.review.LessonStatus
import java.time.Instant

/**
 * One lesson that a child added (M3). Same fields as [com.dong.homeworkbuddy.feature.review.Lesson],
 * without the pages: they are rows in lesson_pages ([LessonPageEntity]).
 * - profile deleted → the lesson is deleted (CASCADE), and by CASCADE its pages and review items.
 */
@Entity(
    tableName = "lessons",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    // profileId: the foreign key (without an index, SQLite reads the whole table on each profile delete).
    // status: parent mode lists PENDING_REVIEW, reviews use READY, the clean-up deletes old DRAFT lessons.
    indices = [
        Index(value = ["profileId"]),
        Index(value = ["status"]),
    ],
)
data class LessonEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    val profileId: String,
    // Saved by name, for example "TIENG_VIET". KHAC while DRAFT or when Claude could not read the pages.
    val subject: Subject,
    // "" while DRAFT or when Claude could not read the pages.
    val title: String,
    // The printed lesson text that Claude copied. "" when not read.
    val sourceText: String,
    // Saved by name: "DRAFT", "PENDING_REVIEW", "READY" or "REJECTED".
    val status: LessonStatus,
    // True when Claude read the pages.
    val extracted: Boolean,
    val createdAt: Instant,
    // Null while DRAFT.
    val submittedAt: Instant?,
    // Null until the parent approves or rejects the lesson.
    val reviewedAt: Instant?,
    // Null until the Telegram worker has tried once.
    val notifyResult: NotifyResult?,
    val notifiedAt: Instant?,
)
