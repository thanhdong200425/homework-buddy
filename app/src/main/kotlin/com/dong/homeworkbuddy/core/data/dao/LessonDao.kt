package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.data.entities.LessonEntity
import com.dong.homeworkbuddy.feature.help.NotifyResult
import java.time.Instant

/**
 * Lessons. Every update with a missing id changes nothing (no error).
 * - 'DRAFT', 'PENDING_REVIEW', … in the SQL are [com.dong.homeworkbuddy.feature.review.LessonStatus]
 *   names: Room saves enums by name.
 * - The state changes that need more than one table (saveExtraction, approve, …) are transactions in
 *   RoomLessonRepository. They use [byId] and [update].
 */
@Dao
interface LessonDao {
    @Insert
    suspend fun insert(lesson: LessonEntity)

    @Update
    suspend fun update(lesson: LessonEntity)

    @Query("SELECT * FROM lessons WHERE id = :id")
    suspend fun byId(id: String): LessonEntity?

    /** Its pages and review items go too (CASCADE). The page files stay: the repository deletes them. */
    @Query("DELETE FROM lessons WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT id FROM lessons WHERE status = 'DRAFT' AND createdAt < :before")
    suspend fun draftIdsBefore(before: Instant): List<String>

    /** Same rows as [draftIdsBefore]. Returns how many were deleted. */
    @Query("DELETE FROM lessons WHERE status = 'DRAFT' AND createdAt < :before")
    suspend fun deleteDraftsBefore(before: Instant): Int

    /**
     * PENDING_REVIEW → REJECTED. Other states do not change.
     * Why: a late tap must not hide a READY lesson from the reviews.
     */
    @Query(
        """
        UPDATE lessons SET status = 'REJECTED', reviewedAt = :at
        WHERE id = :id AND status = 'PENDING_REVIEW'
        """,
    )
    suspend fun reject(id: String, at: Instant)

    @Query("UPDATE lessons SET notifyResult = :result, notifiedAt = :at WHERE id = :id")
    suspend fun markNotified(id: String, result: NotifyResult, at: Instant)

    /**
     * PENDING_REVIEW lessons of all children with the nickname and the number of draft items.
     * - Newest submittedAt first. rowid breaks ties: SQLite gives each new row a larger rowid.
     * - COALESCE: submittedAt is never null for PENDING_REVIEW, but a null must not break the list.
     */
    @Query(
        """
        SELECT l.id AS id, l.profileId AS profileId, p.nickname AS nickname, l.title AS title,
            l.subject AS subject, l.extracted AS extracted,
            (SELECT COUNT(*) FROM review_items i WHERE i.lessonId = l.id) AS itemCount,
            COALESCE(l.submittedAt, l.createdAt) AS submittedAt
        FROM lessons l JOIN profiles p ON p.id = l.profileId
        WHERE l.status = 'PENDING_REVIEW'
        ORDER BY COALESCE(l.submittedAt, l.createdAt) DESC, l.rowid DESC
        """,
    )
    suspend fun pendingReview(): List<LessonSummaryRow>
}

/** Result of [LessonDao.pendingReview]. RoomLessonRepository maps it to LessonSummary. */
data class LessonSummaryRow(
    val id: String,
    val profileId: String,
    val nickname: String,
    val title: String,
    val subject: Subject,
    val extracted: Boolean,
    val itemCount: Int,
    val submittedAt: Instant,
)
