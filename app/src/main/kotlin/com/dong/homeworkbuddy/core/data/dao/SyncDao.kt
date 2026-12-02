package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.SyncOutboxEntity
import com.dong.homeworkbuddy.core.data.entities.SyncStateEntity
import kotlinx.coroutines.flow.Flow

/**
 * The outbox and the sync state. The SQLite triggers write the outbox; this DAO only reads it and
 * deletes acked entries. Reading a batch with its rows is raw SQL in core/sync/RoomSyncStore.
 */
@Dao
interface SyncDao {
    /** Emits again after each change of the outbox. SyncScheduler starts a push when it is above 0. */
    @Query("SELECT COUNT(*) FROM sync_outbox")
    fun outboxCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_outbox")
    suspend fun outboxCount(): Int

    @Query("SELECT * FROM sync_outbox ORDER BY seq ASC, rowid ASC")
    suspend fun outbox(): List<SyncOutboxEntity>

    /**
     * Deletes the entry only when its seq is still [seq]. Returns 1 when it was deleted.
     * Why the seq: a change during the push gives the entry a new seq. That newer change must be sent too.
     */
    @Query("DELETE FROM sync_outbox WHERE tableName = :tableName AND rowId = :rowId AND seq = :seq")
    suspend fun deleteEntry(tableName: String, rowId: String, seq: Long): Int

    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun state(): SyncStateEntity?

    /** Call it only inside a write transaction, and set it back to false in the same transaction. */
    @Query("UPDATE sync_state SET applying = :applying WHERE id = 1")
    suspend fun setApplying(applying: Boolean)

    @Query("SELECT pullCursor FROM sync_state WHERE id = 1")
    suspend fun pullCursor(): Long?

    @Query("UPDATE sync_state SET pullCursor = :cursor WHERE id = 1")
    suspend fun setPullCursor(cursor: Long)

    @Query("UPDATE sync_state SET reviewQueueRestored = 1 WHERE id = 1")
    suspend fun markReviewQueueRestored()

    @Query("UPDATE sync_state SET reviewVariantsRestored = 1 WHERE id = 1")
    suspend fun markReviewVariantsRestored()
}
