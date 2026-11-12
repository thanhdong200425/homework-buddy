package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity

/**
 * One row that must go to the server (v2 sync). SQLite triggers write these rows (core/sync/SyncTables.kt).
 * - One entry per (table, row id): a new change of the same row replaces the entry with a new [seq].
 * - [op] is "U" (insert or update: send the whole row) or "D" (delete).
 * - The SyncWorker deletes an entry only when the server acked it and [seq] did not change meanwhile.
 */
@Entity(tableName = "sync_outbox", primaryKeys = ["tableName", "rowId"])
data class SyncOutboxEntity(
    val tableName: String,
    val rowId: String,
    val op: String,
    // From sync_state.nextSeq. It only grows, so a newer change always has a larger number.
    val seq: Long,
)
