package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.data.entities.ReviewItemEntity
import java.time.LocalDate

/**
 * Review items: the drafts of PENDING_REVIEW lessons and the cards of READY lessons.
 * - The review queries ([entries], [dueCount]) join lessons and keep only READY lessons.
 *   Why: drafts and items of REJECTED lessons are in the same table and must never show up.
 * - 'READY' in the SQL is a LessonStatus name: Room saves enums by name.
 */
@Dao
interface ReviewItemDao {
    @Insert
    suspend fun insertAll(items: List<ReviewItemEntity>)

    /** Their attempts go too (CASCADE). */
    @Query("DELETE FROM review_items WHERE lessonId = :lessonId")
    suspend fun deleteForLesson(lessonId: String)

    /**
     * Deletes the old items of the lesson and inserts [items], in one transaction.
     * Why: if the app stops in the middle, the lesson keeps the old items, never half of each.
     */
    @Transaction
    suspend fun replaceForLesson(lessonId: String, items: List<ReviewItemEntity>) {
        deleteForLesson(lessonId)
        insertAll(items)
    }

    /** In lesson order. rowid breaks ties (it should not happen: positions are 0, 1, 2, …). */
    @Query("SELECT * FROM review_items WHERE lessonId = :lessonId ORDER BY position ASC, rowid ASC")
    suspend fun forLesson(lessonId: String): List<ReviewItemEntity>

    /** A missing id changes nothing. */
    @Query(
        """
        UPDATE review_items SET box = :box, dueDate = :dueDate, lastResultCorrect = :lastResultCorrect
        WHERE id = :id
        """,
    )
    suspend fun updateSchedule(id: String, box: Int, dueDate: LocalDate, lastResultCorrect: Boolean)

    /** All items of the child's READY lessons, oldest card first, with the lesson data. */
    @Query(
        """
        SELECT i.*, l.title AS lessonTitle, l.subject AS lessonSubject, l.sourceText AS lessonText
        FROM review_items i JOIN lessons l ON l.id = i.lessonId
        WHERE i.profileId = :profileId AND l.status = 'READY'
        ORDER BY i.createdOrder ASC, i.rowid ASC
        """,
    )
    suspend fun entries(profileId: String): List<ReviewEntryRow>

    /**
     * New items (dueDate null) and due items (dueDate <= [today]) of the child's READY lessons.
     * dueDate and [today] are both epoch days (see Converters), so SQL compares numbers.
     */
    @Query(
        """
        SELECT COUNT(*) FROM review_items i JOIN lessons l ON l.id = i.lessonId
        WHERE i.profileId = :profileId AND l.status = 'READY'
            AND (i.dueDate IS NULL OR i.dueDate <= :today)
        """,
    )
    suspend fun dueCount(profileId: String, today: LocalDate): Int
}

/** Result of [ReviewItemDao.entries]. RoomLessonRepository maps it to ReviewEntry. */
data class ReviewEntryRow(
    @Embedded val item: ReviewItemEntity,
    val lessonTitle: String,
    val lessonSubject: Subject,
    val lessonText: String,
)
