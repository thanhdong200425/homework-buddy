package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.feature.check.AttemptSource
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import java.io.File
import java.time.Instant

// The contract for M2: "call the older sibling" (help requests, Telegram) and parent mode.
// Built by three parts at the same time: data (Room), logic (worker + ViewModels), UI (screens).
// Change this file only on purpose.

enum class HelpStatus { OPEN, RESOLVED }

/**
 * What happened with the Telegram message for a request. Null = not tried yet.
 * v2: the tablet does not send Telegram any more (the server does), so new rows keep null.
 * The column stays for old rows and for the sync.
 */
enum class NotifyResult { SENT, NO_CONFIG, FAILED }

data class HelpRequest(
    val id: String,
    val profileId: String,
    val sessionId: String?,
    /** Null for a page-level request (for example the photo could not be read). */
    val questionId: String?,
    val reason: HelpReason,
    val status: HelpStatus,
    val createdAt: Instant,
    val notifyResult: NotifyResult?,
    val notifiedAt: Instant?,
    val resolvedAt: Instant?,
    /** A short note from the parent for the child. "" when none. */
    val parentNote: String,
    /** True after the child has seen the parent's answer on the "Anh/chị đã xem" screen. */
    val seenByKid: Boolean,
    /** REVIEW_EXPLAIN only: the review item the child asked about. Null for other reasons. */
    val reviewItemId: String?,
    /** REVIEW_EXPLAIN only: the review session of the tap. Null for other reasons. */
    val reviewSessionId: String?,
    /** REVIEW_EXPLAIN only: the variant the child saw (server/CONTRACT.md §18). Null = the root question. */
    val reviewVariantId: String? = null,
)

/** The review card of a REVIEW_EXPLAIN request, for "Anh/chị đã xem" (server/CONTRACT.md §16). */
data class ReviewHelpInfo(val question: String, val answer: String)

data class AttemptRecord(val answer: String, val source: AttemptSource, val correct: Boolean?, val at: Instant)

/** Everything the parent needs to decide one request. */
data class HelpRequestDetail(
    val request: HelpRequest,
    val profile: KidProfile,
    /** Null for a page-level request, or when the question was deleted. */
    val question: CheckQuestion?,
    /** The answer pages of the session, in save order. */
    val answerPhotos: List<File>,
    /** The newest retake photo of the question, if any. */
    val fixPhoto: File?,
    val attempts: List<AttemptRecord>,
    /**
     * REVIEW_EXPLAIN only: the question and answer the child saw (the variant when reviewVariantId is set,
     * else the review item). Null for other reasons, or when the item or the variant is gone.
     */
    val review: ReviewHelpInfo?,
)

/** Help requests in Room. Used by the requester and parent mode. */
interface HelpRepository {
    suspend fun create(
        profileId: String,
        sessionId: String?,
        questionId: String?,
        reason: HelpReason,
        at: Instant,
    ): HelpRequest

    suspend fun get(id: String): HelpRequest?

    suspend fun markNotified(id: String, result: NotifyResult, at: Instant)

    /** OPEN requests, newest first. All reasons: parent mode leaves out REVIEW_EXPLAIN itself. */
    suspend fun open(): List<HelpRequest>

    suspend fun detail(id: String): HelpRequestDetail?

    /** Marks the request RESOLVED with the parent's note. The question itself is updated by the caller. */
    suspend fun resolve(id: String, note: String, at: Instant)

    /**
     * RESOLVED requests of this child that the child has not seen yet, oldest first.
     * A REVIEW_EXPLAIN request with an empty note (explained in person) is not in the list.
     */
    suspend fun unseenResolved(profileId: String): List<HelpRequestDetail>

    suspend fun markSeen(ids: List<String>)
}

/** Numbers for the parent home screen. */
data class ParentStats(
    val costThisMonthMicroUsd: Long,
    val aiCallsThisMonth: Int,
    /** Questions the children confirmed in the last 30 days. */
    val confirmedQuestions30d: Int,
    /** Of those, how many the child had to fix because the app read them wrong. */
    val readFixedByKid30d: Int,
)

/** Read-only data for parent mode. */
interface ParentDataSource {
    /** Month and "30 days" are counted in Vietnam time (AppClock.ZONE), up to [now]. */
    suspend fun stats(now: Instant): ParentStats

    suspend fun latestAiCalls(limit: Int): List<AiCallRecord>
}
