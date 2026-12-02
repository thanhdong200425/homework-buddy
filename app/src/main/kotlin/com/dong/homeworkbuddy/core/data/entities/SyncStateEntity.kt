package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * The one row (id = 1) with the sync state of this install. The triggers read and write it.
 * - [applying] is true only inside the write transaction that applies server data (pull, decisions,
 *   bootstrap). The triggers then add nothing to the outbox, so server data is not pushed back.
 *   AppDatabase resets it to false each time the database opens.
 * - [nextSeq] only grows. The triggers add 1 before each change they record.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    // Always 1.
    @PrimaryKey val id: Int,
    // UUID made by the migration or on a fresh install. The server keeps it next to each row it gets.
    val installId: String,
    val applying: Boolean,
    val nextSeq: Long,
    // The highest change_feed seq this tablet has applied (GET /sync/pull?after=…).
    val pullCursor: Long,
    @ColumnInfo(defaultValue = "0") val reviewQueueRestored: Boolean = false,
    // v8: true after the first pull that stored the full list of READY review variants (§18.2).
    @ColumnInfo(defaultValue = "0") val reviewVariantsRestored: Boolean = false,
)
