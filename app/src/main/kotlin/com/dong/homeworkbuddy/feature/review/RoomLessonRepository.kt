package com.dong.homeworkbuddy.feature.review

import android.util.Log
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.HelpRequestEntity
import com.dong.homeworkbuddy.core.data.entities.LessonEntity
import com.dong.homeworkbuddy.core.data.entities.LessonPageEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewAttemptEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewItemEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewSessionEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.toKidProfile
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.help.NotifyResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * [LessonRepository] and [ReviewRepository] with Room for the rows and filesDir for the page files.
 * - One class for both: they share the tables and [profile].
 * - A missing id is not an error: reads return null (or an empty list), updates change nothing.
 * - State changes that read and then write are one write transaction.
 *   Why: two taps (or a tap and the Telegram worker) cannot mix their changes.
 * - v6: [requestExplain] writes a help_requests row (REVIEW_EXPLAIN), because it belongs to a review session.
 * - Files are deleted after the transaction, never inside it.
 *   Why: if the app stops between the two steps, we keep a file without a row (only wasted space),
 *   never a row that points to a missing file (a broken page on the screen).
 */
class RoomLessonRepository(
    private val db: AppDatabase,
    private val filesDir: File,
    // Not used yet: every method gets its time as a parameter. It is part of the shared constructor.
    @Suppress("unused") private val clock: AppClock,
) : LessonRepository,
    ReviewRepository {
    private val lessonDao = db.lessonDao()
    private val pageDao = db.lessonPageDao()
    private val itemDao = db.reviewItemDao()
    private val sessionDao = db.reviewSessionDao()
    private val attemptDao = db.reviewAttemptDao()
    private val variantDao = db.reviewVariantDao()

    override suspend fun profile(id: String): KidProfile? = db.profileDao().byId(id)?.toKidProfile()

    // ---------- LessonRepository ----------

    /** A missing [profileId] fails (foreign key), like CheckRepository.startSession: a lesson needs a child. */
    override suspend fun createDraft(profileId: String, at: Instant): Lesson {
        val entity = LessonEntity(
            id = newId(),
            profileId = profileId,
            subject = Subject.KHAC,
            title = "",
            sourceText = "",
            status = LessonStatus.DRAFT,
            extracted = false,
            createdAt = at.millis(),
            submittedAt = null,
            reviewedAt = null,
            notifyResult = null,
            notifiedAt = null,
        )
        lessonDao.insert(entity)
        return entity.toLesson(emptyList())
    }

    override suspend fun savePage(lessonId: String, source: File): AppResult<File> {
        // Why check first: the lesson id is also a folder name, so only a real lesson gets a folder.
        if (lessonDao.byId(lessonId) == null) return AppResult.Error(AppError.Unexpected(SAVE_PAGE_ERROR))
        val photoId = newId()
        val relativePath = "$LESSONS_DIR/$lessonId/$photoId.jpg"
        val target = File(filesDir, relativePath)
        val copied = withContext(Dispatchers.IO) {
            try {
                target.parentFile?.mkdirs()
                source.copyTo(target)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        if (!copied) {
            // copyTo can stop in the middle and leave a part of the file.
            deleteFiles(lessonId, listOf(relativePath))
            return AppResult.Error(AppError.Unexpected(SAVE_PAGE_ERROR))
        }
        return try {
            pageDao.insert(LessonPageEntity(id = photoId, lessonId = lessonId, path = relativePath))
            AppResult.Ok(target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // For example the lesson was deleted a moment ago (foreign key). Do not keep a file without a row.
            deleteFiles(lessonId, listOf(relativePath))
            AppResult.Error(AppError.Unexpected(SAVE_PAGE_ERROR))
        }
    }

    override suspend fun removePage(lessonId: String, index: Int) {
        val removed = db.withWriteTransaction<LessonPageEntity?> {
            val page = pageDao.forLesson(lessonId).getOrNull(index) ?: return@withWriteTransaction null
            pageDao.delete(page.id)
            page
        } ?: return
        deleteFiles(lessonId, listOf(removed.path))
    }

    override suspend fun clearPages(lessonId: String) {
        val removed = db.withWriteTransaction {
            val pages = pageDao.forLesson(lessonId)
            pageDao.deleteForLesson(lessonId)
            pages
        }
        if (removed.isNotEmpty()) deleteFiles(lessonId, removed.map { it.path })
    }

    override suspend fun lesson(id: String): Lesson? = db.withReadTransaction { readLesson(id) }

    override suspend fun saveExtraction(lessonId: String, extract: LessonExtract, at: Instant): Lesson? =
        db.withWriteTransaction {
            val lesson = lessonDao.byId(lessonId) ?: return@withWriteTransaction null
            val submittedAt = when (lesson.status) {
                LessonStatus.DRAFT -> at.millis()

                // The parent asked Claude to read it again: it keeps its place in the parent's list.
                LessonStatus.PENDING_REVIEW -> lesson.submittedAt ?: at.millis()

                LessonStatus.READY, LessonStatus.REJECTED -> return@withWriteTransaction null
            }
            lessonDao.update(
                lesson.copy(
                    subject = extract.subject,
                    title = extract.title,
                    sourceText = extract.sourceText,
                    status = LessonStatus.PENDING_REVIEW,
                    extracted = true,
                    submittedAt = submittedAt,
                ),
            )
            // Drafts are never used in reviews, so createdOrder 0 is fine. approve() makes new rows.
            // v2: each item keeps the id the server gave it (the server's lesson_drafts has the same id).
            // An item without an id (an old answer) gets a new one.
            itemDao.replaceForLesson(
                lessonId,
                extract.items.mapIndexed { index, item ->
                    val draft =
                        ReviewItemDraft(
                            item.question,
                            item.answer,
                            item.hint,
                            item.criteria,
                            item.sourceQuote,
                            item.origin,
                        )
                    newItemRow(lesson, index, draft, 0).copy(id = item.id.ifBlank { newId() })
                },
            )
            readLesson(lessonId)
        }

    override suspend fun submitUnread(lessonId: String, at: Instant): Lesson? = db.withWriteTransaction {
        val lesson = lessonDao.byId(lessonId)?.takeIf { it.status == LessonStatus.DRAFT }
            ?: return@withWriteTransaction null
        lessonDao.update(
            lesson.copy(status = LessonStatus.PENDING_REVIEW, extracted = false, submittedAt = at.millis()),
        )
        // A DRAFT has no items, but "no items" is the rule, so make sure.
        itemDao.deleteForLesson(lessonId)
        readLesson(lessonId)
    }

    override suspend fun deleteDraft(lessonId: String) {
        val deleted = db.withWriteTransaction {
            if (lessonDao.byId(lessonId)?.status != LessonStatus.DRAFT) return@withWriteTransaction false
            // Its pages and items go too (CASCADE).
            lessonDao.delete(lessonId)
            true
        }
        if (deleted) deleteLessonFolder(lessonId)
    }

    override suspend fun deleteDraftsBefore(before: Instant): Int {
        val ids = db.withWriteTransaction {
            val ids = lessonDao.draftIdsBefore(before)
            lessonDao.deleteDraftsBefore(before)
            ids
        }
        ids.forEach { deleteLessonFolder(it) }
        return ids.size
    }

    override suspend fun pendingReview(): List<LessonSummary> = lessonDao.pendingReview().map {
        LessonSummary(
            id = it.id,
            profileId = it.profileId,
            nickname = it.nickname,
            title = it.title,
            subject = it.subject,
            itemCount = it.itemCount,
            extracted = it.extracted,
            submittedAt = it.submittedAt,
        )
    }

    override suspend fun draftItems(lessonId: String): List<ReviewItemDraft> = db.withReadTransaction {
        if (lessonDao.byId(lessonId)?.status != LessonStatus.PENDING_REVIEW) return@withReadTransaction emptyList()
        itemDao.forLesson(lessonId).map {
            ReviewItemDraft(it.question, it.answer, it.hint, it.criteria, it.sourceQuote, it.origin)
        }
    }

    override suspend fun approve(
        lessonId: String,
        title: String,
        subject: Subject,
        items: List<ReviewItemDraft>,
        at: Instant,
    ): Boolean {
        if (items.isEmpty()) return false
        return db.withWriteTransaction {
            val lesson = lessonDao.byId(lessonId)?.takeIf { it.status == LessonStatus.PENDING_REVIEW }
                ?: return@withWriteTransaction false
            val reviewedAt = at.millis()
            lessonDao.update(
                lesson.copy(title = title, subject = subject, status = LessonStatus.READY, reviewedAt = reviewedAt),
            )
            // Growing createdOrder: a later approval gives larger numbers, and the list order stays inside
            // one lesson. Why "* 1000": room for 1000 items per lesson in the same millisecond.
            val firstOrder = reviewedAt.toEpochMilli() * CREATED_ORDER_STEP
            itemDao.replaceForLesson(
                lessonId,
                items.mapIndexed { index, draft -> newItemRow(lesson, index, draft, firstOrder + index) },
            )
            true
        }
    }

    override suspend fun reject(lessonId: String, at: Instant) {
        lessonDao.reject(lessonId, at.millis())
    }

    override suspend fun markNotified(lessonId: String, result: NotifyResult, at: Instant) {
        lessonDao.markNotified(lessonId, result, at.millis())
    }

    // ---------- ReviewRepository ----------

    override suspend fun entries(profileId: String): List<ReviewEntry> = itemDao.entries(profileId).map {
        ReviewEntry(
            item = it.item.toItem(),
            lessonTitle = it.lessonTitle,
            subject = it.lessonSubject,
            lessonText = it.lessonText,
        )
    }

    /**
     * One read transaction, so the items, variants and attempts come from the same moment.
     * "Today" is [today] from 00:00 to 24:00 in Vietnam time (AppClock.ZONE), never the device zone.
     */
    override suspend fun pool(profileId: String, today: LocalDate): ReviewPool = db.withReadTransaction {
        val from = today.atStartOfDay(AppClock.ZONE).toInstant()
        val to = today.plusDays(1).atStartOfDay(AppClock.ZONE).toInstant()
        ReviewPool(
            entries = entries(profileId),
            variants = variantDao.forProfile(profileId).map { it.toVariant() }.groupBy { it.itemId },
            shown = attemptDao.shownVariants(profileId)
                .groupBy({ it.itemId }, { ShownVariant(it.variantId, it.at) }),
            answeredToday = attemptDao.answeredItemIds(profileId, from, to).toSet(),
        )
    }

    /**
     * A REVIEW_EXPLAIN help request (see HelpRequestDao.insertReviewExplainIfNone for the dedup).
     * - [variantId] is saved as reviewVariantId, so the web and KidResults show the question the child saw.
     * - sessionId and questionId stay null: sessionId has a foreign key to check_sessions.
     * - Errors are values. The log has only the exception class name, never child text.
     */
    override suspend fun requestExplain(
        profileId: String,
        sessionId: String,
        itemId: String,
        at: Instant,
        variantId: String?,
    ): AppResult<Unit> = try {
        db.helpRequestDao().insertReviewExplainIfNone(
            HelpRequestEntity(
                id = newId(),
                profileId = profileId,
                sessionId = null,
                questionId = null,
                reason = HelpReason.REVIEW_EXPLAIN,
                status = HelpStatus.OPEN,
                createdAt = at.millis(),
                notifyResult = null,
                notifiedAt = null,
                resolvedAt = null,
                parentNote = "",
                seenByKid = false,
                reviewItemId = itemId,
                reviewSessionId = sessionId,
                reviewVariantId = variantId,
            ),
        )
        AppResult.Ok(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val name = e.javaClass.simpleName
        Log.w(TAG, "Explain request failed: $name")
        AppResult.Error(AppError.Unexpected(name))
    }

    /** A missing [profileId] fails (foreign key), like CheckRepository.startSession: a session needs a child. */
    override suspend fun startSession(profileId: String, at: Instant): String {
        val id = newId()
        sessionDao.insert(
            ReviewSessionEntity(id = id, profileId = profileId, startedAt = at.millis(), completedAt = null),
        )
        return id
    }

    /** [subject] null = every pending skip of the child (§17). Else only that subject's items (§19). */
    override suspend fun consumeSkips(profileId: String, subject: Subject?) {
        if (subject == null) itemDao.consumeSkips(profileId) else itemDao.consumeSkips(profileId, subject)
    }

    override suspend fun openSession(
        profileId: String,
        today: LocalDate,
        at: Instant,
        subject: Subject?,
    ): ReviewOpening? = db.withWriteTransaction { super<ReviewRepository>.openSession(profileId, today, at, subject) }

    /**
     * A missing session or item changes nothing (see ReviewAttemptDao.insertIfLinksExist).
     * The schedule (or the bonus mark) is saved in the same write transaction as the attempt.
     */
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
        val attempt = ReviewAttemptEntity(
            id = newId(),
            sessionId = sessionId,
            itemId = itemId,
            answer = answer,
            source = source,
            verdict = verdict,
            note = note,
            at = at.millis(),
            variantId = variantId,
        )
        if (schedule == null && bonus == null) {
            attemptDao.insertIfLinksExist(attempt)
            return
        }
        db.withWriteTransaction {
            if (!attemptDao.insertIfLinksExist(attempt)) return@withWriteTransaction
            if (schedule != null) {
                itemDao.updateSchedule(
                    itemId,
                    schedule.box,
                    schedule.dueDate,
                    schedule.lastResultCorrect,
                    schedule.retired,
                    schedule.everWrong,
                )
            }
            if (bonus != null) itemDao.markBonus(itemId, bonus.bonusDate, bonus.everWrong)
        }
    }

    /**
     * Saves a schedule without an attempt. A missing id changes nothing.
     * Not on [ReviewRepository]: a review session saves the schedule only with its attempt ([addAttempt]).
     * Tests use it to set up items.
     */
    suspend fun updateSchedule(
        itemId: String,
        box: Int,
        dueDate: LocalDate,
        lastResultCorrect: Boolean,
        retired: Boolean = false,
    ) {
        itemDao.updateSchedule(itemId, box, dueDate, lastResultCorrect, retired)
    }

    override suspend fun completeSession(sessionId: String, at: Instant) {
        sessionDao.complete(sessionId, at.millis())
    }

    // ---------- Helpers ----------

    /** Call it inside a transaction, so the lesson and its pages come from the same moment. */
    private suspend fun readLesson(id: String): Lesson? =
        lessonDao.byId(id)?.let { lesson -> lesson.toLesson(pageDao.forLesson(id).map { File(filesDir, it.path) }) }

    /** A new card with no Leitner history (box 1, no due date). [lesson] gives the ids. */
    private fun newItemRow(lesson: LessonEntity, position: Int, draft: ReviewItemDraft, createdOrder: Long) =
        ReviewItemEntity(
            id = newId(),
            lessonId = lesson.id,
            profileId = lesson.profileId,
            position = position,
            question = draft.question,
            answer = draft.answer,
            hint = draft.hint,
            criteria = draft.criteria,
            sourceQuote = draft.sourceQuote,
            origin = draft.origin,
            box = ReviewScheduler.FIRST_BOX,
            dueDate = null,
            lastResultCorrect = null,
            createdOrder = createdOrder,
            // Only the server makes similar items, and it sends them with LESSON_DECIDED (RoomSyncStore).
            similarOf = null,
        )

    /** Deletes the files, then the lesson folder if it is empty now. Errors are ignored: only space is lost. */
    private suspend fun deleteFiles(lessonId: String, paths: List<String>) {
        withContext(Dispatchers.IO) {
            try {
                paths.forEach { File(filesDir, it).delete() }
                // File.delete() deletes a folder only when it is empty, so other pages stay.
                lessonFolder(lessonId).delete()
            } catch (_: SecurityException) {
                // Nothing to do: the rows are already gone.
            }
        }
    }

    /**
     * Deletes the whole folder of a deleted lesson.
     * Why the whole folder: it holds only this lesson's pages, and so a file that a failed save left
     * behind goes too.
     */
    private suspend fun deleteLessonFolder(lessonId: String) {
        withContext(Dispatchers.IO) {
            try {
                lessonFolder(lessonId).deleteRecursively()
            } catch (_: SecurityException) {
                // Nothing to do: the rows are already gone.
            }
        }
    }

    private fun lessonFolder(lessonId: String) = File(filesDir, "$LESSONS_DIR/$lessonId")

    private fun LessonEntity.toLesson(pages: List<File>) = Lesson(
        id = id,
        profileId = profileId,
        subject = subject,
        title = title,
        sourceText = sourceText,
        status = status,
        extracted = extracted,
        createdAt = createdAt,
        submittedAt = submittedAt,
        reviewedAt = reviewedAt,
        notifyResult = notifyResult,
        notifiedAt = notifiedAt,
        pages = pages,
    )

    private fun ReviewItemEntity.toItem() = ReviewItem(
        id = id,
        lessonId = lessonId,
        profileId = profileId,
        question = question,
        answer = answer,
        hint = hint,
        criteria = criteria,
        sourceQuote = sourceQuote,
        origin = origin,
        box = box,
        dueDate = dueDate,
        lastResultCorrect = lastResultCorrect,
        createdOrder = createdOrder,
        similarOf = similarOf,
        retired = retired,
        skipNext = skipRevision > skippedRevision,
        everWrong = everWrong,
        bonusDate = bonusDate,
        retiredByParent = retiredByParent,
    )

    private fun ReviewVariantEntity.toVariant() = ReviewVariant(
        id = id,
        itemId = itemId,
        position = position,
        question = question,
        answer = answer,
        hint = hint,
        criteria = criteria,
    )

    /** Millis only, because the database keeps millis. So a returned value equals the saved one. */
    private fun Instant.millis(): Instant = truncatedTo(ChronoUnit.MILLIS)

    private fun newId(): String = UUID.randomUUID().toString()

    private companion object {
        const val TAG = "LessonRepository"
        const val LESSONS_DIR = "lessons"
        const val SAVE_PAGE_ERROR = "cannot save page"
        const val CREATED_ORDER_STEP = 1000L
    }
}
