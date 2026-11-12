package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.SyncNoticeEntity

@Dao
interface SyncNoticeDao {
    @Insert
    suspend fun insert(notice: SyncNoticeEntity)

    /** Oldest first. rowid breaks ties when two notes have the same time. */
    @Query("SELECT * FROM sync_notices WHERE seen = 0 ORDER BY at ASC, rowid ASC")
    suspend fun unseen(): List<SyncNoticeEntity>

    @Query("UPDATE sync_notices SET seen = 1 WHERE id = :id")
    suspend fun markSeen(id: String)
}
