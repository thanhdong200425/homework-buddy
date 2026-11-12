package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.AppEventEntity

/** App errors. Only added: the trigger sends each new row to the server. */
@Dao
interface AppEventDao {
    @Insert
    suspend fun insert(event: AppEventEntity)

    /** Newest first. */
    @Query("SELECT * FROM app_events ORDER BY at DESC, rowid DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<AppEventEntity>
}
