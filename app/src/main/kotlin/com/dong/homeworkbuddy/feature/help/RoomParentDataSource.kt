package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.AiCallLogEntity
import com.dong.homeworkbuddy.core.time.AppClock
import java.time.Instant

/**
 * [ParentDataSource] with Room.
 * - "This month" starts on day 1 at 00:00 in Vietnam time (AppClock.ZONE), not in the device zone.
 * - "30 days" = from now minus 30 days (in AppClock.ZONE) to now. Both ends are included.
 * - Everything after [stats]' now is not counted (for example after a clock change).
 */
class RoomParentDataSource(private val db: AppDatabase) : ParentDataSource {
    override suspend fun stats(now: Instant): ParentStats {
        val local = now.atZone(AppClock.ZONE)
        val monthStart = local.toLocalDate().withDayOfMonth(1).atStartOfDay(AppClock.ZONE).toInstant()
        val thirtyDaysAgo = local.minusDays(30).toInstant()
        val calls = db.aiCallLogDao().totalsBetween(monthStart, now)
        val questions = db.questionDao().confirmedCounts(thirtyDaysAgo, now)
        return ParentStats(
            costThisMonthMicroUsd = calls.costMicroUsd,
            aiCallsThisMonth = calls.calls,
            confirmedQuestions30d = questions.confirmed,
            readFixedByKid30d = questions.readFixedByKid,
        )
    }

    /** Newest first. [limit] 0 or less gives an empty list (in SQLite, LIMIT -1 means "no limit"). */
    override suspend fun latestAiCalls(limit: Int): List<AiCallRecord> {
        if (limit <= 0) return emptyList()
        return db.aiCallLogDao().latest(limit).map { it.toRecord() }
    }

    private fun AiCallLogEntity.toRecord() = AiCallRecord(
        kind = kind,
        model = model,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        costMicroUsd = costMicroUsd,
        ok = ok,
        errorKind = errorKind,
        errorDetail = errorDetail,
        at = at,
        durationMs = durationMs,
        responseText = responseText,
    )
}
