package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Query
import java.time.Instant

/** Photos that are already in R2. */
@Dao
interface PhotoUploadDao {
    @Query("SELECT COUNT(*) FROM photo_uploads WHERE photoId = :photoId")
    suspend fun count(photoId: String): Int

    /**
     * Safe to call many times. OR REPLACE is fine here: photo_uploads has no sync trigger
     * (see SyncTables.kt for why the sync triggers never use it).
     */
    @Query("INSERT OR REPLACE INTO photo_uploads (photoId, uploadedAt) VALUES (:photoId, :at)")
    suspend fun markUploaded(photoId: String, at: Instant)
}
