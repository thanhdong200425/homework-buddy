package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.AttemptEntity

/** Attempts are only added, never changed. */
@Dao
interface AttemptDao {
    @Insert
    suspend fun insert(attempt: AttemptEntity)

    /** Oldest first. rowid breaks ties when two attempts have the same time. */
    @Query("SELECT * FROM attempts WHERE questionId = :questionId ORDER BY at ASC, rowid ASC")
    suspend fun forQuestion(questionId: String): List<AttemptEntity>
}
