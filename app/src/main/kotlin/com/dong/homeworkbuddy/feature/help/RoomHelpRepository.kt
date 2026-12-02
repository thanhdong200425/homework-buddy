package com.dong.homeworkbuddy.feature.help

import androidx.room3.withReadTransaction
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.AttemptEntity
import com.dong.homeworkbuddy.core.data.entities.HelpRequestEntity
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.PhotoKind
import com.dong.homeworkbuddy.feature.check.toCheckQuestion
import com.dong.homeworkbuddy.feature.check.toKidProfile
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * [HelpRepository] with Room.
 * - A missing id is not an error: reads return null, updates change nothing.
 * - Photo rows keep a path relative to [filesDir]. [detail] returns absolute files.
 * - [json] reads the JSON columns of questions (the same mapping as RoomCheckRepository).
 */
class RoomHelpRepository(private val db: AppDatabase, private val filesDir: File, private val json: Json) :
    HelpRepository {
    private val dao = db.helpRequestDao()

    /**
     * Saves a new OPEN request.
     * - A [sessionId] or [questionId] that does not exist any more is saved as null (see HelpRequestDao).
     *   The returned request shows what was saved.
     */
    override suspend fun create(
        profileId: String,
        sessionId: String?,
        questionId: String?,
        reason: HelpReason,
        at: Instant,
    ): HelpRequest {
        val entity = HelpRequestEntity(
            id = UUID.randomUUID().toString(),
            profileId = profileId,
            sessionId = sessionId,
            questionId = questionId,
            reason = reason,
            status = HelpStatus.OPEN,
            // Millis only, because the database keeps millis. So the returned value equals the saved one.
            createdAt = at.truncatedTo(ChronoUnit.MILLIS),
            notifyResult = null,
            notifiedAt = null,
            resolvedAt = null,
            parentNote = "",
            seenByKid = false,
            // Only REVIEW_EXPLAIN uses them, and RoomLessonRepository.requestExplain writes those rows.
            reviewItemId = null,
            reviewSessionId = null,
        )
        return dao.insertWithExistingLinks(entity).toRequest()
    }

    override suspend fun get(id: String): HelpRequest? = dao.byId(id)?.toRequest()

    override suspend fun markNotified(id: String, result: NotifyResult, at: Instant) {
        dao.markNotified(id, result, at)
    }

    override suspend fun open(): List<HelpRequest> = dao.withStatusNewestFirst(HelpStatus.OPEN).map { it.toRequest() }

    // One read transaction: the request, question, photos and attempts come from the same moment.
    // Why: a new read can replace the questions between two separate queries.
    override suspend fun detail(id: String): HelpRequestDetail? = db.withReadTransaction {
        dao.byId(id)?.let { detailOf(it) }
    }

    override suspend fun resolve(id: String, note: String, at: Instant) {
        dao.resolve(id, note, at)
    }

    override suspend fun unseenResolved(profileId: String): List<HelpRequestDetail> = db.withReadTransaction {
        dao.unseenResolved(profileId).mapNotNull { detailOf(it) }
    }

    override suspend fun markSeen(ids: List<String>) {
        if (ids.isEmpty()) return
        dao.markSeen(ids)
    }

    /**
     * Null only when the profile is missing. The foreign key (CASCADE) makes that impossible,
     * but a null is safer than a crash.
     *
     * Limit of [HelpRequestDetail.fixPhoto]: a photo row does not know its question.
     * So this is the newest FIX photo of the whole session, and it can belong to another question
     * of the same session (for example: the child retook question A, then asked for help on B).
     * The fix needs a questionId column on photos and a change to CheckRepository.savePhoto.
     */
    private suspend fun detailOf(request: HelpRequestEntity): HelpRequestDetail? {
        val profile = db.profileDao().byId(request.profileId)?.toKidProfile() ?: return null
        val question = request.questionId?.let { db.questionDao().byId(it) }?.toCheckQuestion(json)
        val sessionId = request.sessionId
        val answerPhotos = if (sessionId == null) {
            emptyList()
        } else {
            db.photoDao().forSession(sessionId, PhotoKind.ANSWER).map { File(filesDir, it.path) }
        }
        // A page-level request has no question, so it has no retake photo either.
        val fixPhoto = if (sessionId == null || question == null) {
            null
        } else {
            db.photoDao().forSession(sessionId, PhotoKind.FIX).lastOrNull()?.let { File(filesDir, it.path) }
        }
        val attempts = question?.let { db.attemptDao().forQuestion(it.id) }.orEmpty().map { it.toRecord() }
        val review = if (request.reason == HelpReason.REVIEW_EXPLAIN) reviewInfo(request) else null
        return HelpRequestDetail(
            request = request.toRequest(),
            profile = profile,
            question = question,
            answerPhotos = answerPhotos,
            fixPhoto = fixPhoto,
            attempts = attempts,
            review = review,
        )
    }

    /**
     * The question the child asked about (server/CONTRACT.md §18).
     * - With reviewVariantId: the variant. Null when it is gone. Why not the root then: the parent's note
     *   explains the variant, so the root question would show the wrong numbers next to it.
     * - Without: the review item. Null when the item is gone (for example its lesson was deleted).
     */
    private suspend fun reviewInfo(request: HelpRequestEntity): ReviewHelpInfo? {
        val variantId = request.reviewVariantId
        if (variantId != null) {
            return db.reviewVariantDao().byId(variantId)?.let { ReviewHelpInfo(it.question, it.answer) }
        }
        return request.reviewItemId?.let { db.reviewItemDao().byId(it) }?.let { ReviewHelpInfo(it.question, it.answer) }
    }

    private fun HelpRequestEntity.toRequest() = HelpRequest(
        id = id,
        profileId = profileId,
        sessionId = sessionId,
        questionId = questionId,
        reason = reason,
        status = status,
        createdAt = createdAt,
        notifyResult = notifyResult,
        notifiedAt = notifiedAt,
        resolvedAt = resolvedAt,
        parentNote = parentNote,
        seenByKid = seenByKid,
        reviewItemId = reviewItemId,
        reviewSessionId = reviewSessionId,
        reviewVariantId = reviewVariantId,
    )

    private fun AttemptEntity.toRecord() = AttemptRecord(answer = answer, source = source, correct = correct, at = at)
}
