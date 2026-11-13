package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import java.time.Instant

/**
 * An in-memory [HelpRepository] for tests. It records every call that changes data.
 *
 * [detail] gets the profile and the question from [profileOf] and [questionOf]. Tests connect them to a
 * FakeCheckRepository, or keep the defaults (profile "Na", grade 2; no question).
 */
class FakeHelpRepository(
    private val profileOf: suspend (
        HelpRequest,
    ) -> KidProfile? = { KidProfile(id = it.profileId, nickname = "Na", grade = 2) },
    private val questionOf: suspend (HelpRequest) -> CheckQuestion? = { null },
) : HelpRepository {
    data class Created(
        val profileId: String,
        val sessionId: String?,
        val questionId: String?,
        val reason: HelpReason,
        val at: Instant,
    )

    data class Notified(val id: String, val result: NotifyResult, val at: Instant)

    data class Resolved(val id: String, val note: String, val at: Instant)

    private val requests = linkedMapOf<String, HelpRequest>()
    val created = mutableListOf<Created>()
    val notified = mutableListOf<Notified>()
    val resolved = mutableListOf<Resolved>()

    /** When set, [create] throws it. */
    var createError: Exception? = null

    /** When set, [markNotified] throws it. */
    var markNotifiedError: Exception? = null

    /** When set, [get] throws it. */
    var getError: Exception? = null

    /** When set, [open] throws it. */
    var openError: Exception? = null

    override suspend fun create(
        profileId: String,
        sessionId: String?,
        questionId: String?,
        reason: HelpReason,
        at: Instant,
    ): HelpRequest {
        createError?.let { throw it }
        created += Created(profileId, sessionId, questionId, reason, at)
        val request = openRequest(
            id = "h${created.size}",
            profileId = profileId,
            sessionId = sessionId,
            questionId = questionId,
            reason = reason,
            createdAt = at,
        )
        requests[request.id] = request
        return request
    }

    /** Puts [request] in the store, as if it was created before the test. */
    fun add(request: HelpRequest) {
        requests[request.id] = request
    }

    override suspend fun get(id: String): HelpRequest? {
        getError?.let { throw it }
        return requests[id]
    }

    override suspend fun markNotified(id: String, result: NotifyResult, at: Instant) {
        markNotifiedError?.let { throw it }
        notified += Notified(id, result, at)
        requests[id]?.let { requests[id] = it.copy(notifyResult = result, notifiedAt = at) }
    }

    override suspend fun open(): List<HelpRequest> {
        openError?.let { throw it }
        return requests.values.filter { it.status == HelpStatus.OPEN }.sortedByDescending { it.createdAt }
    }

    override suspend fun detail(id: String): HelpRequestDetail? {
        val request = requests[id] ?: return null
        val profile = profileOf(request) ?: return null
        return HelpRequestDetail(
            request = request,
            profile = profile,
            question = questionOf(request),
            answerPhotos = emptyList(),
            fixPhoto = null,
            attempts = emptyList(),
            review = null,
        )
    }

    override suspend fun resolve(id: String, note: String, at: Instant) {
        resolved += Resolved(id, note, at)
        requests[id]?.let {
            requests[id] = it.copy(status = HelpStatus.RESOLVED, parentNote = note, resolvedAt = at)
        }
    }

    override suspend fun unseenResolved(profileId: String): List<HelpRequestDetail> = requests.values
        .filter { it.profileId == profileId && it.status == HelpStatus.RESOLVED && !it.seenByKid }
        .sortedBy { it.resolvedAt }
        .mapNotNull { detail(it.id) }

    override suspend fun markSeen(ids: List<String>) {
        ids.forEach { id -> requests[id]?.let { requests[id] = it.copy(seenByKid = true) } }
    }

    /** The saved version of one request. */
    fun request(id: String): HelpRequest = requests.getValue(id)

    companion object {
        /** An OPEN request that was never notified, with simple defaults. */
        fun openRequest(
            id: String,
            profileId: String = "kid-2",
            sessionId: String? = "s1",
            questionId: String? = "q0",
            reason: HelpReason = HelpReason.CANNOT_GRADE,
            createdAt: Instant = Instant.parse("2026-11-11T09:00:00Z"),
            notifyResult: NotifyResult? = null,
            reviewItemId: String? = null,
            reviewSessionId: String? = null,
        ) = HelpRequest(
            id = id,
            profileId = profileId,
            sessionId = sessionId,
            questionId = questionId,
            reason = reason,
            status = HelpStatus.OPEN,
            createdAt = createdAt,
            notifyResult = notifyResult,
            notifiedAt = null,
            resolvedAt = null,
            parentNote = "",
            seenByKid = false,
            reviewItemId = reviewItemId,
            reviewSessionId = reviewSessionId,
        )
    }
}
