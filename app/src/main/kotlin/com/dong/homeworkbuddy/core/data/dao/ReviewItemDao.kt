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
 * - The review query ([entries]) joins lessons and keeps only READY lessons.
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

    /** One item, or null. KidResults reads the card of a REVIEW_EXPLAIN request with it. */
    @Query("SELECT * FROM review_items WHERE id = :id")
    suspend fun byId(id: String): ReviewItemEntity?

    /** In lesson order. rowid breaks ties (it should not happen: positions are 0, 1, 2, …). */
    @Query("SELECT * FROM review_items WHERE lessonId = :lessonId ORDER BY position ASC, rowid ASC")
    suspend fun forLesson(lessonId: String): List<ReviewItemEntity>

    /** A missing id changes nothing. retired and everWrong only go from false to true. */
    @Query(
        """
        UPDATE review_items SET box = :box, dueDate = :dueDate, lastResultCorrect = :lastResultCorrect,
            retired = max(retired, :retired), everWrong = max(everWrong, :everWrong)
        WHERE id = :id
        """,
    )
    suspend fun updateSchedule(
        id: String,
        box: Int,
        dueDate: LocalDate,
        lastResultCorrect: Boolean,
        retired: Boolean = false,
        everWrong: Boolean = false,
    )

    /**
     * A bonus card got its final outcome (server/CONTRACT.md §18.1): only bonusDate and everWrong change.
     * bonusDate keeps the later day, like the server merge (null counts as smaller).
     */
    @Query(
        """
        UPDATE review_items SET bonusDate = max(coalesce(bonusDate, :bonusDate), :bonusDate),
            everWrong = max(everWrong, :everWrong)
        WHERE id = :id
        """,
    )
    suspend fun markBonus(id: String, bonusDate: LocalDate, everWrong: Boolean)

    /** Server data: every value only grows, so an older change never undoes a newer one. */
    @Query(
        """
        UPDATE review_items SET retired = max(retired, :retired), skipRevision = max(skipRevision, :skipRevision),
            skippedRevision = max(skippedRevision, :skippedRevision),
            retiredByParent = max(retiredByParent, :retiredByParent)
        WHERE id = :id
        """,
    )
    suspend fun applyQueue(
        id: String,
        retired: Boolean,
        skipRevision: Int,
        skippedRevision: Int,
        retiredByParent: Boolean = false,
    )

    @Query(
        """
        UPDATE review_items SET skippedRevision = skipRevision
        WHERE profileId = :profileId AND retired = 0 AND skippedRevision < skipRevision
        """,
    )
    suspend fun consumeSkips(profileId: String)

    /**
     * Like [consumeSkips], but only items of lessons of [subject] (the English-only session, CONTRACT.md §19).
     * Skips of other subjects wait for the next normal session.
     */
    @Query(
        """
        UPDATE review_items SET skippedRevision = skipRevision
        WHERE profileId = :profileId AND retired = 0 AND skippedRevision < skipRevision
          AND lessonId IN (SELECT id FROM lessons WHERE subject = :subject)
        """,
    )
    suspend fun consumeSkips(profileId: String, subject: Subject)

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
}

/** Result of [ReviewItemDao.entries]. RoomLessonRepository maps it to ReviewEntry. */
data class ReviewEntryRow(
    @Embedded val item: ReviewItemEntity,
    val lessonTitle: String,
    val lessonSubject: Subject,
    val lessonText: String,
)
