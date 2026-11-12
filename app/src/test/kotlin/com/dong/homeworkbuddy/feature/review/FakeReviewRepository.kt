package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.Verdict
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

    data class Schedule(val itemId: String, val box: Int, val dueDate: LocalDate, val lastResultCorrect: Boolean)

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

    override suspend fun dueCount(profileId: String, today: LocalDate): Int = entries(profileId).count {
        val due = it.item.dueDate
        due == null || !due.isAfter(today)
    }

    override suspend fun startSession(profileId: String, at: Instant): String {
        val id = "rs${sessions.size + 1}"
        sessions += id to at
        return id
    }

    override suspend fun addAttempt(
        sessionId: String,
        itemId: String,
        answer: String,
        source: AnswerSource,
        verdict: Verdict?,
        note: String,
        at: Instant,
    ) {
        attempts += Attempt(sessionId, itemId, answer, source, verdict, note, at)
    }

    override suspend fun updateSchedule(itemId: String, box: Int, dueDate: LocalDate, lastResultCorrect: Boolean) {
        schedules += Schedule(itemId, box, dueDate, lastResultCorrect)
    }

    override suspend fun completeSession(sessionId: String, at: Instant) {
        completed += sessionId to at
    }
}
