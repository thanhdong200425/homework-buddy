package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.AiCallLogEntity
import java.time.Instant

@Dao
interface AiCallLogDao {
    @Insert
    suspend fun insert(log: AiCallLogEntity)

    /** Total cost in micro-USD of the calls that started at [since] or later. 0 when there are none. */
    @Query("SELECT COALESCE(SUM(costMicroUsd), 0) FROM ai_call_logs WHERE at >= :since")
    suspend fun costSince(since: Instant): Long

    /** Number and total cost of the calls with [from] <= at <= [to]. Both 0 when there are none. */
    @Query(
        """
        SELECT COUNT(*) AS calls, COALESCE(SUM(costMicroUsd), 0) AS costMicroUsd
        FROM ai_call_logs WHERE at >= :from AND at <= :to
        """,
    )
    suspend fun totalsBetween(from: Instant, to: Instant): AiCallTotals

    /** Newest first, for the AI log in parent mode. */
    @Query("SELECT * FROM ai_call_logs ORDER BY at DESC, rowid DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<AiCallLogEntity>
}

/** Result of [AiCallLogDao.totalsBetween]. */
data class AiCallTotals(val calls: Int, val costMicroUsd: Long)
