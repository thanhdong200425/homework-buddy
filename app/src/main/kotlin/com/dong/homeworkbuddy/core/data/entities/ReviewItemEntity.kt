package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import java.time.LocalDate

/**
 * One review question of a lesson. Same fields as [com.dong.homeworkbuddy.feature.review.ReviewItem],
 * plus [position].
 * - The draft items of a PENDING_REVIEW lesson are rows here too. Only items of READY lessons are used
 *   in review sessions (every query joins lessons and checks the status).
 * - lesson deleted → the item is deleted (CASCADE).
 * - profile deleted → the item is deleted (CASCADE). The lesson goes too, so this is only a second path.
 * - [profileId] is a copy of the lesson's profileId.
 *   Why: the review queries filter by child, and this way they use the index on review_items.
 */
@Entity(
    tableName = "review_items",
    foreignKeys = [
        ForeignKey(
            entity = LessonEntity::class,
            parentColumns = ["id"],
            childColumns = ["lessonId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    // One index per foreign key. dueDate: the "Ôn bài" button counts the due items.
    indices = [
        Index(value = ["lessonId"]),
        Index(value = ["profileId"]),
        Index(value = ["dueDate"]),
    ],
)
data class ReviewItemEntity(
    // UUID made on the tablet. Approving a lesson makes new rows with new ids.
    @PrimaryKey val id: String,
    val lessonId: String,
    val profileId: String,
    // 0-based order in the lesson: the order Claude wrote the drafts, or the order of the parent's list.
    val position: Int,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
    val sourceQuote: String,
    // Saved by name: "BOOK", "GENERATED", "PARENT" or "SIMILAR".
    val origin: ReviewOrigin,
    // Which review this is (server/CONTRACT.md §18): 1..4. Drafts have 1. Old cards can still have 1..3.
    val box: Int,
    // Epoch day (see Converters), so SQL can compare it with today. Null for a new card.
    val dueDate: LocalDate?,
    // Null when never reviewed.
    val lastResultCorrect: Boolean?,
    // A smaller number means an older card. Drafts have 0: approve() sets the real value.
    val createdOrder: Long,
    // v6. SIMILAR items: the id of the item it was made from (the root of its group). Else null.
    // Only the server sets it (pull, bootstrap). No foreign key: the server already checked it.
    // Last column, because MIGRATION_5_6 adds it at the end of the table.
    val similarOf: String?,
    @ColumnInfo(defaultValue = "0") val retired: Boolean = false,
    @ColumnInfo(defaultValue = "0") val skipRevision: Int = 0,
    @ColumnInfo(defaultValue = "0") val skippedRevision: Int = 0,
    // v8 (§18). True after any answer that was not FIRST_TRY. Only goes from false to true.
    @ColumnInfo(defaultValue = "0") val everWrong: Boolean = false,
    // v8. The day this retired item was used as a bonus card (epoch day). Null = never.
    val bonusDate: LocalDate? = null,
    // v8. The parent retired it on the web. Such an item is never a bonus card. Only the server sets it.
    @ColumnInfo(defaultValue = "0") val retiredByParent: Boolean = false,
)
