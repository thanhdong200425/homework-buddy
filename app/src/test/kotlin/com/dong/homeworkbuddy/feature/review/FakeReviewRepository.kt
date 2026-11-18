package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.KidProfile
import java.time.Instant
import java.time.LocalDate

/** An in-memory [ReviewRepository] for tests. It records every call that changes data. */
class FakeReviewRepository(
    var profiles: List<KidProfile> = listOf(KidProfile(id = "kid-2", nickname = "Na", grade = 2)),
    var entryList: List<ReviewEntry> = emptyList(),
) : ReviewRepository {
    data class Attempt(
        val sessionId: String,
        val itemId: String,
        val answer: String,
        val source: AnswerSource,
        val verdict: Verdict?,
        val note: String,
        val at: Instant,
    )

    data class Schedule(
        val itemId: String,
        val box: Int,
        val dueDate: LocalDate,
        val lastResultCorrect: Boolean,
        val retired: Boolean = false,
    )

    val sessions = mutableListOf<Pair<String, Instant>>()
    val attempts = mutableListOf<Attempt>()
    val schedules = mutableListOf<Schedule>()
    val completed = mutableListOf<Pair<String, Instant>>()

    /** When set, [entries] throws it. */
    var entriesError: Exception? = null

    override suspend fun profile(id: String): KidProfile? = profiles.firstOrNull { it.id == id }

    override suspend fun entries(profileId: String): List<ReviewEntry> {
        entriesError?.let { throw it }
        return entryList.filter { it.item.profileId == profileId }
    }

    data class ExplainRow(val profileId: String, val sessionId: String, val itemId: String, val at: Instant)

    /** The saved REVIEW_EXPLAIN rows. */
    val explainRows = mutableListOf<ExplainRow>()

    /** Every call of [requestExplain], also the ones that saved nothing. */
    var explainCalls = 0

    /** Items with an OPEN REVIEW_EXPLAIN request from before the test. */
    val openExplainItems = mutableSetOf<String>()

    /** When set, [requestExplain] returns this error and saves nothing. */
    var explainError: AppError? = null

    /** When set, [requestExplain] throws it (a broken implementation). The ViewModel must still not crash. */
    var explainThrows: Exception? = null

    /** Like the Room version: no new row when the item has an OPEN request. */
    override suspend fun requestExplain(
        profileId: String,
        sessionId: String,
        itemId: String,
        at: Instant,
    ): AppResult<Unit> {
        explainCalls++
        explainThrows?.let { throw it }
        explainError?.let { return AppResult.Error(it) }
        if (itemId in openExplainItems || explainRows.any { it.itemId == itemId }) return AppResult.Ok(Unit)
        explainRows += ExplainRow(profileId, sessionId, itemId, at)
        return AppResult.Ok(Unit)
    }

    override suspend fun startSession(profileId: String, at: Instant): String {
        val id = "rs${sessions.size + 1}"
        sessions += id to at
        return id
    }

    override suspend fun consumeSkips(profileId: String) {
        entryList = entryList.map { entry ->
            if (entry.item.profileId == profileId) entry.copy(item = entry.item.copy(skipNext = false)) else entry
        }
    }

    override suspend fun addAttempt(
        sessionId: String,
        itemId: String,
        answer: String,
        source: AnswerSource,
        verdict: Verdict?,
        note: String,
        at: Instant,
        schedule: ReviewCard?,
    ) {
        attempts += Attempt(sessionId, itemId, answer, source, verdict, note, at)
        if (schedule != null) {
            val day = schedule.dueDate ?: at.atZone(AppClock.ZONE).toLocalDate()
            updateSchedule(itemId, schedule.box, day, requireNotNull(schedule.lastResultCorrect), schedule.retired)
        }
    }

    override suspend fun updateSchedule(
        itemId: String,
        box: Int,
        dueDate: LocalDate,
        lastResultCorrect: Boolean,
        retired: Boolean,
    ) {
        schedules += Schedule(itemId, box, dueDate, lastResultCorrect, retired)
    }

    override suspend fun completeSession(sessionId: String, at: Instant) {
        completed += sessionId to at
    }
}
