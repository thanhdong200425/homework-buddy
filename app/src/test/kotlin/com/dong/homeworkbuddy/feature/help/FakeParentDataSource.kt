package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.ai.AiCallRecord
import java.time.Instant

/** A [ParentDataSource] for tests: fixed stats and a fixed AI log. It records each call. */
class FakeParentDataSource(
    var stats: ParentStats = ParentStats(
        costThisMonthMicroUsd = 12_345,
        aiCallsThisMonth = 7,
        confirmedQuestions30d = 20,
        readFixedByKid30d = 2,
    ),
    var aiCalls: List<AiCallRecord> = emptyList(),
) : ParentDataSource {
    val statsCalls = mutableListOf<Instant>()
    val aiLogLimits = mutableListOf<Int>()

    override suspend fun stats(now: Instant): ParentStats {
        statsCalls += now
        return stats
    }

    override suspend fun latestAiCalls(limit: Int): List<AiCallRecord> {
        aiLogLimits += limit
        return aiCalls.take(limit)
    }
}
