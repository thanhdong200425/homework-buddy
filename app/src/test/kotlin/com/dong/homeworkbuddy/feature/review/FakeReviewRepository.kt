package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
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
        val variantId: String? = null,
    )

    data class Schedule(
        val itemId: String,
        val box: Int,
        val dueDate: LocalDate,
        val lastResultCorrect: Boolean,
        val retired: Boolean = false,
        val everWrong: Boolean = false,
    )

    /** READY variants by item id (§18). */
    var variants: Map<String, List<ReviewVariant>> = emptyMap()

    /** The shown history by item id (§18). */
    var shown: Map<String, List<ShownVariant>> = emptyMap()

    /** Ids of the items answered today (§18 bonus slots and candidates). */
    var answeredToday: Set<String> = emptySet()

    /** Every bonus mark saved with an attempt, as (itemId, mark). */
    val bonusMarks = mutableListOf<Pair<String, BonusMark>>()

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

    override suspend fun pool(profileId: String, today: LocalDate): ReviewPool =
        ReviewPool(entries(profileId), variants, shown, answeredToday)

    data class ExplainRow(
        val profileId: String,
        val sessionId: String,
        val itemId: String,
        val at: Instant,
        val variantId: String? = null,
    )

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
        variantId: String?,
    ): AppResult<Unit> {
        explainCalls++
        explainThrows?.let { throw it }
        explainError?.let { return AppResult.Error(it) }
        if (itemId in openExplainItems || explainRows.any { it.itemId == itemId }) return AppResult.Ok(Unit)
        explainRows += ExplainRow(profileId, sessionId, itemId, at, variantId)
        return AppResult.Ok(Unit)
    }

    override suspend fun startSession(profileId: String, at: Instant): String {
        val id = "rs${sessions.size + 1}"
        sessions += id to at
        return id
    }

    /** The subject of every consumeSkips call (null = all subjects). */
    val consumedSubjects = mutableListOf<Subject?>()

    /** Like the Room version: [subject] null = every skip of the child, else only items of that subject. */
    override suspend fun consumeSkips(profileId: String, subject: Subject?) {
        consumedSubjects += subject
        entryList = entryList.map { entry ->
            val mine = entry.item.profileId == profileId && (subject == null || entry.subject == subject)
            if (mine) entry.copy(item = entry.item.copy(skipNext = false)) else entry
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
        schedule: ReviewSchedule?,
        variantId: String?,
        bonus: BonusMark?,
    ) {
        attempts += Attempt(sessionId, itemId, answer, source, verdict, note, at, variantId)
        if (schedule != null) {
            schedules += Schedule(
                itemId,
                schedule.box,
                schedule.dueDate,
                schedule.lastResultCorrect,
                schedule.retired,
                schedule.everWrong,
            )
        }
        if (bonus != null) bonusMarks += itemId to bonus
    }

    override suspend fun completeSession(sessionId: String, at: Instant) {
        completed += sessionId to at
    }
}
