package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import com.dong.homeworkbuddy.core.data.entities.ReviewAttemptEntity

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
}
