package com.dong.homeworkbuddy.core.data

import com.dong.homeworkbuddy.core.ai.AiCallLogger
import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.data.dao.AiCallLogDao
import com.dong.homeworkbuddy.core.data.entities.AiCallLogEntity
import java.time.Instant
import java.util.UUID

/**
 * Saves every AI call in Room, for the AI log and the cost on the parent screen.
 * - ClaudeClient catches errors from [log], so a broken log never hides an answer from the child.
 */
class RoomAiCallLogger(private val dao: AiCallLogDao) : AiCallLogger {
    override suspend fun log(record: AiCallRecord) {
        dao.insert(
            AiCallLogEntity(
                id = UUID.randomUUID().toString(),
                kind = record.kind,
                model = record.model,
                inputTokens = record.inputTokens,
                outputTokens = record.outputTokens,
                costMicroUsd = record.costMicroUsd,
                ok = record.ok,
                errorKind = record.errorKind,
                errorDetail = record.errorDetail,
                at = record.at,
                durationMs = record.durationMs,
                responseText = record.responseText?.take(MAX_RESPONSE_CHARS),
            ),
        )
    }

    /** Total cost in micro-USD of the calls that started at [at] or later. */
    suspend fun costSince(at: Instant): Long = dao.costSince(at)

    companion object {
        /** Keeps the log small. A normal read or grade answer is much shorter. */
        const val MAX_RESPONSE_CHARS = 4_000
    }
}
