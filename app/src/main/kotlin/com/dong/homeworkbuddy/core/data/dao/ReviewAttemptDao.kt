package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import com.dong.homeworkbuddy.core.data.entities.ReviewAttemptEntity
import java.time.Instant

/** Review attempts are only added, never changed. */
@Dao
interface ReviewAttemptDao {
    @Insert
    suspend fun insert(attempt: ReviewAttemptEntity)

    @Query("SELECT COUNT(*) FROM review_sessions WHERE id = :id")
    suspend fun sessionCount(id: String): Int

    @Query("SELECT COUNT(*) FROM review_items WHERE id = :id")
    suspend fun itemCount(id: String): Int

    /**
     * Inserts [attempt] only when its session and its item exist. Returns true when it was saved.
     * - Why: both foreign keys are NOT NULL, so a missing id would make the insert fail (an exception).
     *   The contract says a missing id changes nothing.
     * - Why one transaction: the check and the insert cannot be split by a delete.
     */
    @Transaction
    suspend fun insertIfLinksExist(attempt: ReviewAttemptEntity): Boolean {
        if (sessionCount(attempt.sessionId) == 0 || itemCount(attempt.itemId) == 0) return false
        insert(attempt)
        return true
    }

    /** Oldest first. rowid breaks ties when two attempts have the same time. */
    @Query("SELECT * FROM review_attempts WHERE sessionId = :sessionId ORDER BY at ASC, rowid ASC")
    suspend fun forSession(sessionId: String): List<ReviewAttemptEntity>

    /** Every attempt of this child that showed a variant: the "shown" history of server/CONTRACT.md §18.1. */
    @Query(
        """
        SELECT a.itemId AS itemId, a.variantId AS variantId, a.at AS at
        FROM review_attempts a JOIN review_sessions s ON s.id = a.sessionId
        WHERE s.profileId = :profileId AND a.variantId IS NOT NULL
        ORDER BY a.at ASC, a.rowid ASC
        """,
    )
    suspend fun shownVariants(profileId: String): List<ShownVariantRow>

    /**
     * The different items this child answered in [from, to). Any attempt counts (also DONT_KNOW
     * and a failed grade). The caller gives the start and end of the Vietnam day.
     */
    @Query(
        """
        SELECT DISTINCT a.itemId
        FROM review_attempts a JOIN review_sessions s ON s.id = a.sessionId
        WHERE s.profileId = :profileId AND a.at >= :from AND a.at < :to
        """,
    )
    suspend fun answeredItemIds(profileId: String, from: Instant, to: Instant): List<String>
}

/** Result of [ReviewAttemptDao.shownVariants]. */
data class ShownVariantRow(val itemId: String, val variantId: String, val at: Instant)
