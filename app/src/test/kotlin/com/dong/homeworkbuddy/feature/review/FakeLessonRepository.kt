package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.NotifyResult
import java.io.File
import java.time.Instant

/**
 * An in-memory [LessonRepository] for tests. It follows the contract rules for status changes and
 * records every call that changes data. No files are written: page files are only names.
 */
class FakeLessonRepository(
    var profiles: List<KidProfile> = listOf(KidProfile(id = "kid-2", nickname = "Na", grade = 2)),
) : LessonRepository {
    data class Approved(
        val lessonId: String,
        val title: String,
        val subject: Subject,
        val items: List<ReviewItemDraft>,
        val at: Instant,
    )

    data class Notified(val id: String, val result: NotifyResult, val at: Instant)

    private val lessons = linkedMapOf<String, Lesson>()
    private val drafts = mutableMapOf<String, List<ReviewItemDraft>>()

    val savedPages = mutableListOf<File>()
    val removedPages = mutableListOf<Pair<String, Int>>()
    val clearedPages = mutableListOf<String>()
    val extractions = mutableListOf<LessonExtract>()
    val unreadSubmits = mutableListOf<String>()
    val deletedDrafts = mutableListOf<String>()
    val deleteDraftsBeforeCalls = mutableListOf<Instant>()
    val approved = mutableListOf<Approved>()
    val rejected = mutableListOf<String>()
    val notified = mutableListOf<Notified>()

    /** When set, [savePage] returns this error. */
    var pageError: AppError? = null

    /** When set, [lesson] throws it. */
    var lessonError: Exception? = null

    /** When set, [markNotified] throws it. */
    var markNotifiedError: Exception? = null

    override suspend fun profile(id: String): KidProfile? = profiles.firstOrNull { it.id == id }

    override suspend fun createDraft(profileId: String, at: Instant): Lesson {
        val lesson = lesson(id = "l${lessons.size + 1}", profileId = profileId, createdAt = at)
        lessons[lesson.id] = lesson
        return lesson
    }

    override suspend fun savePage(lessonId: String, source: File): AppResult<File> {
        pageError?.let { return AppResult.Error(it) }
        val lesson = lessons[lessonId] ?: return AppResult.Error(AppError.Unexpected("no lesson"))
        val saved = File("lessons/$lessonId/page${savedPages.size + 1}.jpg")
        savedPages += saved
        lessons[lessonId] = lesson.copy(pages = lesson.pages + saved)
        return AppResult.Ok(saved)
    }

    override suspend fun removePage(lessonId: String, index: Int) {
        removedPages += lessonId to index
        val lesson = lessons[lessonId] ?: return
        if (index !in lesson.pages.indices) return
        lessons[lessonId] = lesson.copy(pages = lesson.pages.filterIndexed { i, _ -> i != index })
    }

    override suspend fun clearPages(lessonId: String) {
        clearedPages += lessonId
        lessons[lessonId]?.let { lessons[lessonId] = it.copy(pages = emptyList()) }
    }

    override suspend fun lesson(id: String): Lesson? {
        lessonError?.let { throw it }
        return lessons[id]
    }

    override suspend fun saveExtraction(lessonId: String, extract: LessonExtract, at: Instant): Lesson? {
        val lesson = lessons[lessonId] ?: return null
        val status = when (lesson.status) {
            LessonStatus.DRAFT, LessonStatus.PENDING_REVIEW -> LessonStatus.PENDING_REVIEW
            LessonStatus.READY, LessonStatus.REJECTED -> return null
        }
        extractions += extract
        val saved = lesson.copy(
            subject = extract.subject,
            title = extract.title,
            sourceText = extract.sourceText,
            status = status,
            extracted = true,
            submittedAt = lesson.submittedAt ?: at,
        )
        lessons[lessonId] = saved
        drafts[lessonId] = extract.items.map {
            ReviewItemDraft(it.question, it.answer, it.hint, it.criteria, it.sourceQuote, it.origin)
        }
        return saved
    }

    override suspend fun submitUnread(lessonId: String, at: Instant): Lesson? {
        val lesson = lessons[lessonId]?.takeIf { it.status == LessonStatus.DRAFT } ?: return null
        unreadSubmits += lessonId
        val saved = lesson.copy(status = LessonStatus.PENDING_REVIEW, extracted = false, submittedAt = at)
        lessons[lessonId] = saved
        drafts[lessonId] = emptyList()
        return saved
    }

    override suspend fun deleteDraft(lessonId: String) {
        if (lessons[lessonId]?.status != LessonStatus.DRAFT) return
        deletedDrafts += lessonId
        lessons.remove(lessonId)
    }

    override suspend fun deleteDraftsBefore(before: Instant): Int {
        deleteDraftsBeforeCalls += before
        val old = lessons.values.filter { it.status == LessonStatus.DRAFT && it.createdAt.isBefore(before) }
        old.forEach { lessons.remove(it.id) }
        return old.size
    }

    override suspend fun pendingReview(): List<LessonSummary> = lessons.values
        .filter { it.status == LessonStatus.PENDING_REVIEW }
        .sortedByDescending { it.submittedAt }
        .map { lesson ->
            LessonSummary(
                id = lesson.id,
                profileId = lesson.profileId,
                nickname = profile(lesson.profileId)?.nickname.orEmpty(),
                title = lesson.title,
                subject = lesson.subject,
                itemCount = drafts[lesson.id].orEmpty().size,
                extracted = lesson.extracted,
                submittedAt = lesson.submittedAt ?: lesson.createdAt,
            )
        }

    override suspend fun draftItems(lessonId: String): List<ReviewItemDraft> = drafts[lessonId].orEmpty()

    override suspend fun approve(
        lessonId: String,
        title: String,
        subject: Subject,
        items: List<ReviewItemDraft>,
        at: Instant,
    ): Boolean {
        val lesson = lessons[lessonId]?.takeIf { it.status == LessonStatus.PENDING_REVIEW } ?: return false
        if (items.isEmpty()) return false
        approved += Approved(lessonId, title, subject, items, at)
        lessons[lessonId] = lesson.copy(title = title, subject = subject, status = LessonStatus.READY, reviewedAt = at)
        drafts[lessonId] = items
        return true
    }

    override suspend fun reject(lessonId: String, at: Instant) {
        val lesson = lessons[lessonId]?.takeIf { it.status == LessonStatus.PENDING_REVIEW } ?: return
        rejected += lessonId
        lessons[lessonId] = lesson.copy(status = LessonStatus.REJECTED, reviewedAt = at)
    }

    override suspend fun markNotified(lessonId: String, result: NotifyResult, at: Instant) {
        markNotifiedError?.let { throw it }
        notified += Notified(lessonId, result, at)
        lessons[lessonId]?.let { lessons[lessonId] = it.copy(notifyResult = result, notifiedAt = at) }
    }

    /** Puts [lesson] (and its draft items) in the store, as if it was saved before the test. */
    fun add(lesson: Lesson, items: List<ReviewItemDraft> = emptyList()) {
        lessons[lesson.id] = lesson
        drafts[lesson.id] = items
    }

    /** The saved version of one lesson, or null when it was deleted. */
    fun stored(id: String): Lesson? = lessons[id]

    companion object {
        fun lesson(
            id: String,
            profileId: String = "kid-2",
            status: LessonStatus = LessonStatus.DRAFT,
            title: String = "",
            extracted: Boolean = false,
            createdAt: Instant = Instant.parse("2026-11-11T09:00:00Z"),
            submittedAt: Instant? = null,
            notifyResult: NotifyResult? = null,
            pages: List<File> = emptyList(),
        ) = Lesson(
            id = id,
            profileId = profileId,
            subject = Subject.KHAC,
            title = title,
            sourceText = "",
            status = status,
            extracted = extracted,
            createdAt = createdAt,
            submittedAt = submittedAt,
            reviewedAt = null,
            notifyResult = notifyResult,
            notifiedAt = null,
            pages = pages,
        )
    }
}
