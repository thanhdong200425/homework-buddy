package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.core.ai.AiCallKind
import java.time.Instant

/**
 * One AI call. Same fields as [com.dong.homeworkbuddy.core.ai.AiCallRecord].
 * - No foreign key: the log must stay when sessions or profiles are deleted.
 */
@Entity(
    tableName = "ai_call_logs",
    // The parent screen sums the cost since a date, so it filters by [at].
    indices = [Index(value = ["at"])],
)
data class AiCallLogEntity(
    @PrimaryKey val id: String,
    val kind: AiCallKind,
    val model: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val costMicroUsd: Long,
    val ok: Boolean,
    val errorKind: String?,
    val errorDetail: String?,
    // When the call started.
    val at: Instant,
    val durationMs: Long,
    // At most RoomAiCallLogger.MAX_RESPONSE_CHARS characters.
    val responseText: String?,
)
