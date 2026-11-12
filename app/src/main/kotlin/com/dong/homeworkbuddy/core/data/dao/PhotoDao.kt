package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.PhotoEntity
import com.dong.homeworkbuddy.feature.check.PhotoKind

@Dao
interface PhotoDao {
    @Insert
    suspend fun insert(photo: PhotoEntity)

    /**
     * Photos of one kind, in the order they were saved (page 1 first).
     * Why rowid: SQLite gives each new row a larger rowid, so it keeps the insert order.
     * The random UUID ids have no order.
     */
    @Query("SELECT * FROM photos WHERE sessionId = :sessionId AND kind = :kind ORDER BY rowid ASC")
    suspend fun forSession(sessionId: String, kind: PhotoKind): List<PhotoEntity>
}
