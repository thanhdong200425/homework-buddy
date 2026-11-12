package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import com.dong.homeworkbuddy.core.data.entities.QuestionEntity
import java.time.Instant

@Dao
interface QuestionDao {
    @Query("SELECT * FROM questions WHERE sessionId = :sessionId ORDER BY questionIndex ASC")
    suspend fun forSession(sessionId: String): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE id = :id")
    suspend fun byId(id: String): QuestionEntity?

    @Insert
    suspend fun insertAll(questions: List<QuestionEntity>)

    /**
     * Questions the child confirmed (confirmedAnswer not null) in sessions with [from] <= startedAt <= [to],
     * and how many of them the child had to fix (readFixedByKid = 1). Both 0 when there are none.
     */
    @Query(
        """
        SELECT COUNT(*) AS confirmed, COALESCE(SUM(q.readFixedByKid), 0) AS readFixedByKid
        FROM questions q JOIN check_sessions s ON s.id = q.sessionId
        WHERE s.startedAt >= :from AND s.startedAt <= :to AND q.confirmedAnswer IS NOT NULL
        """,
    )
    suspend fun confirmedCounts(from: Instant, to: Instant): ConfirmedCounts

    @Update
    suspend fun update(question: QuestionEntity)

    /** Their attempts go too (CASCADE). */
    @Query("DELETE FROM questions WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: String)

    /**
     * Deletes the old questions of the session and inserts [questions], in one transaction.
     * Why: if the app stops in the middle, the session keeps the old questions, never half of each.
     */
    @Transaction
    suspend fun replaceForSession(sessionId: String, questions: List<QuestionEntity>) {
        deleteForSession(sessionId)
        insertAll(questions)
    }
}

/** Result of [QuestionDao.confirmedCounts]. */
data class ConfirmedCounts(val confirmed: Int, val readFixedByKid: Int)
