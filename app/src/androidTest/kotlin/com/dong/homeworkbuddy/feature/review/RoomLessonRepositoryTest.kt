package com.dong.homeworkbuddy.feature.review

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.ExtractedItem
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.sync.exec
import com.dong.homeworkbuddy.core.sync.outboxKeys
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.help.NotifyResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class RoomLessonRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var filesDir: File
    private lateinit var repo: RoomLessonRepository
    private val clock = FixedAppClock(Instant.parse("2026-11-11T08:00:00Z"))

    @Before
    fun setUp() = runBlocking {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        filesDir = tmp.newFolder("files")
        repo = RoomLessonRepository(db, filesDir, clock)
        db.profileDao().insertAll(
            listOf(ProfileEntity(KID2, "Mèo", 2), ProfileEntity(KID4, "Cún", 4)),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---------- Profile, draft, pages ----------

    @Test
    fun profile_returnsTheChild_orNull() = runTest {
        assertEquals(KidProfile(KID2, "Mèo", 2), repo.profile(KID2))
        assertNull(repo.profile("missing"))
    }

    @Test
    fun createDraft_savesAnEmptyDraft_andLessonReturnsIt() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00.123456Z"))

        assertEquals(
            Lesson(
                id = draft.id,
                profileId = KID2,
                subject = Subject.KHAC,
                title = "",
                sourceText = "",
                status = LessonStatus.DRAFT,
                extracted = false,
                // The database keeps millis, so the returned value is cut to millis too.
                createdAt = at("08:00:00.123Z"),
                submittedAt = null,
                reviewedAt = null,
                notifyResult = null,
                notifiedAt = null,
                pages = emptyList(),
            ),
            draft,
        )
        assertEquals(draft, repo.lesson(draft.id))
        assertNull(repo.lesson("missing"))
        assertNotEquals(draft.id, repo.createDraft(KID2, at("08:00:00Z")).id)
    }

    @Test
    fun savePage_copiesTheFileIntoTheLessonFolder_inSaveOrder() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))

        val first = savePage(draft.id, "page1")
        val second = savePage(draft.id, "page2")

        val folder = File(filesDir, "lessons/${draft.id}")
        assertEquals(folder, first.parentFile)
        assertTrue(first.name.endsWith(".jpg"))
        assertEquals("page1", first.readText())
        assertEquals("page2", second.readText())
        assertEquals(listOf(first, second), repo.lesson(draft.id)!!.pages)
    }

    @Test
    fun savePage_missingSourceFile_isAnError_andSavesNothing() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))

        val result = repo.savePage(draft.id, File(tmp.root, "not-there.jpg"))

        assertTrue(result is AppResult.Error)
        assertTrue(repo.lesson(draft.id)!!.pages.isEmpty())
        assertFalse(File(filesDir, "lessons/${draft.id}").exists())
    }

    @Test
    fun savePage_missingLesson_isAnError_andMakesNoFile() = runTest {
        val result = repo.savePage("missing", source("page"))

        assertTrue(result is AppResult.Error)
        assertFalse(File(filesDir, "lessons/missing").exists())
    }

    @Test
    fun removePage_deletesRowAndFile_aWrongIndexChangesNothing() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))
        val page0 = savePage(draft.id, "p0")
        val page1 = savePage(draft.id, "p1")
        val page2 = savePage(draft.id, "p2")

        repo.removePage(draft.id, 1)
        repo.removePage(draft.id, -1)
        repo.removePage(draft.id, 2)
        repo.removePage("missing", 0)

        assertEquals(listOf(page0, page2), repo.lesson(draft.id)!!.pages)
        assertFalse(page1.exists())
        assertTrue(page0.exists() && page2.exists())

        // A new page goes to the end.
        val page3 = savePage(draft.id, "p3")
        assertEquals(listOf(page0, page2, page3), repo.lesson(draft.id)!!.pages)

        // The empty folder goes with the last page.
        repeat(3) { repo.removePage(draft.id, 0) }
        assertTrue(repo.lesson(draft.id)!!.pages.isEmpty())
        assertFalse(File(filesDir, "lessons/${draft.id}").exists())
    }

    @Test
    fun clearPages_deletesAllRowsFilesAndTheFolder_onlyOfThisLesson() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))
        val other = repo.createDraft(KID2, at("08:00:00Z"))
        val pages = listOf(savePage(draft.id, "p0"), savePage(draft.id, "p1"))
        val otherPage = savePage(other.id, "other")

        repo.clearPages(draft.id)
        repo.clearPages("missing")

        assertTrue(repo.lesson(draft.id)!!.pages.isEmpty())
        assertTrue(pages.none { it.exists() })
        assertFalse(File(filesDir, "lessons/${draft.id}").exists())
        assertEquals(listOf(otherPage), repo.lesson(other.id)!!.pages)
        assertTrue(otherPage.exists())
        // The lesson itself stays: the child takes the pages again.
        assertEquals(LessonStatus.DRAFT, repo.lesson(draft.id)!!.status)
    }

    // ---------- saveExtraction, submitUnread ----------

    @Test
    fun saveExtraction_draft_becomesPendingReview_withDraftItemsInOrder() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))
        val page = savePage(draft.id, "page")

        val saved = repo.saveExtraction(draft.id, extract("Câu 1", "Câu 2", "Câu 3"), at("08:05:00.999999Z"))!!

        assertEquals(
            draft.copy(
                subject = Subject.TIENG_VIET,
                title = "Bài 5: Em có xinh tươi không?",
                sourceText = "Voi con muốn mình thật đẹp.",
                status = LessonStatus.PENDING_REVIEW,
                extracted = true,
                submittedAt = at("08:05:00.999Z"),
                pages = listOf(page),
            ),
            saved,
        )
        assertEquals(saved, repo.lesson(draft.id))
        assertEquals(listOf("Câu 1", "Câu 2", "Câu 3"), repo.draftItems(draft.id).map { it.question })
        assertEquals(itemDraft("Câu 1"), repo.draftItems(draft.id)[0])
    }

    @Test
    fun saveExtraction_pendingReview_staysPending_keepsSubmittedAt_andReplacesItems() = runTest {
        val lesson = pendingLesson(KID2, at("08:05:00Z"), "Câu cũ 1", "Câu cũ 2")

        val saved = repo.saveExtraction(lesson.id, extract("Câu mới"), at("09:00:00Z"))!!

        assertEquals(LessonStatus.PENDING_REVIEW, saved.status)
        assertEquals(at("08:05:00Z"), saved.submittedAt)
        assertEquals(listOf("Câu mới"), repo.draftItems(lesson.id).map { it.question })
        assertEquals(1, repo.pendingReview().single().itemCount)
    }

    @Test
    fun saveExtraction_readyRejectedOrMissing_returnsNull_andChangesNothing() = runTest {
        val ready = readyLesson(KID2, at("08:05:00Z"), "Câu 1")
        val rejected = pendingLesson(KID2, at("08:06:00Z"), "Câu 1")
        repo.reject(rejected.id, at("09:00:00Z"))
        val readyBefore = repo.lesson(ready.id)
        val entriesBefore = repo.entries(KID2)
        val rejectedBefore = repo.lesson(rejected.id)

        assertNull(repo.saveExtraction(ready.id, extract("Khác"), at("10:00:00Z")))
        assertNull(repo.saveExtraction(rejected.id, extract("Khác"), at("10:00:00Z")))
        assertNull(repo.saveExtraction("missing", extract("Khác"), at("10:00:00Z")))

        assertEquals(readyBefore, repo.lesson(ready.id))
        assertEquals(entriesBefore, repo.entries(KID2))
        assertEquals(rejectedBefore, repo.lesson(rejected.id))
    }

    @Test
    fun submitUnread_draft_becomesPendingReview_withoutItemsOrAiContent() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))
        val page = savePage(draft.id, "page")

        val sent = repo.submitUnread(draft.id, at("08:10:00Z"))!!

        assertEquals(
            draft.copy(status = LessonStatus.PENDING_REVIEW, submittedAt = at("08:10:00Z"), pages = listOf(page)),
            sent,
        )
        assertFalse(sent.extracted)
        assertTrue(repo.draftItems(draft.id).isEmpty())
        val summary = repo.pendingReview().single()
        assertEquals(0, summary.itemCount)
        assertFalse(summary.extracted)
    }

    @Test
    fun submitUnread_otherStatesOrMissing_returnsNull_andChangesNothing() = runTest {
        val pending = pendingLesson(KID2, at("08:05:00Z"), "Câu 1")
        val ready = readyLesson(KID2, at("08:06:00Z"), "Câu 1")
        val pendingBefore = repo.lesson(pending.id)
        val readyBefore = repo.lesson(ready.id)

        assertNull(repo.submitUnread(pending.id, at("09:00:00Z")))
        assertNull(repo.submitUnread(ready.id, at("09:00:00Z")))
        assertNull(repo.submitUnread("missing", at("09:00:00Z")))

        assertEquals(pendingBefore, repo.lesson(pending.id))
        assertEquals(listOf("Câu 1"), repo.draftItems(pending.id).map { it.question })
        assertEquals(readyBefore, repo.lesson(ready.id))
    }

    // ---------- deleteDraft, deleteDraftsBefore ----------

    @Test
    fun deleteDraft_deletesTheDraftWithPageRowsAndFiles() = runTest {
        val draft = repo.createDraft(KID2, at("08:00:00Z"))
        val pages = listOf(savePage(draft.id, "p0"), savePage(draft.id, "p1"))

        repo.deleteDraft(draft.id)
        repo.deleteDraft("missing")

        assertNull(repo.lesson(draft.id))
        assertTrue(pages.none { it.exists() })
        assertFalse(File(filesDir, "lessons/${draft.id}").exists())
        assertEquals(listOf(0L), rows("SELECT COUNT(*) FROM lesson_pages"))
    }

    @Test
    fun deleteDraft_otherStates_changeNothing() = runTest {
        val pending = pendingLesson(KID2, at("08:05:00Z"), "Câu 1")
        val pendingPage = savePage(pending.id, "pending")
        val ready = readyLesson(KID2, at("08:06:00Z"), "Câu 1")
        val rejected = pendingLesson(KID2, at("08:07:00Z"), "Câu 1")
        repo.reject(rejected.id, at("09:00:00Z"))

        listOf(pending, ready, rejected).forEach { repo.deleteDraft(it.id) }

        assertEquals(LessonStatus.PENDING_REVIEW, repo.lesson(pending.id)!!.status)
        assertEquals(listOf(pendingPage), repo.lesson(pending.id)!!.pages)
        assertTrue(pendingPage.exists())
        assertEquals(LessonStatus.READY, repo.lesson(ready.id)!!.status)
        assertEquals(LessonStatus.REJECTED, repo.lesson(rejected.id)!!.status)
    }

    @Test
    fun deleteDraftsBefore_deletesOnlyOlderDrafts_andReturnsHowMany() = runTest {
        val old1 = repo.createDraft(KID2, at("07:00:00Z"))
        val old2 = repo.createDraft(KID4, at("07:59:59.999Z"))
        val atLimit = repo.createDraft(KID2, at("08:00:00Z"))
        val newer = repo.createDraft(KID2, at("09:00:00Z"))
        // Created at 07:29, before the limit, but not a DRAFT any more.
        val oldPending = pendingLesson(KID2, at("07:30:00Z"), "Câu 1")
        val oldPage = savePage(old1.id, "old")
        val newerPage = savePage(newer.id, "newer")

        val count = repo.deleteDraftsBefore(at("08:00:00Z"))

        assertEquals(2, count)
        assertNull(repo.lesson(old1.id))
        assertNull(repo.lesson(old2.id))
        assertFalse(oldPage.exists())
        assertFalse(File(filesDir, "lessons/${old1.id}").exists())
        // createdAt == before is not "before".
        assertEquals(LessonStatus.DRAFT, repo.lesson(atLimit.id)!!.status)
        assertEquals(listOf(newerPage), repo.lesson(newer.id)!!.pages)
        assertEquals(LessonStatus.PENDING_REVIEW, repo.lesson(oldPending.id)!!.status)
        assertEquals(0, repo.deleteDraftsBefore(at("08:00:00Z")))
    }

    // ---------- Parent: pendingReview, draftItems, approve, reject, markNotified ----------

    @Test
    fun pendingReview_allChildren_newestSubmittedFirst_withNicknameAndItemCount() = runTest {
        repo.createDraft(KID2, at("08:00:00Z"))
        val older = pendingLesson(KID2, at("08:10:00Z"), "Câu 1", "Câu 2")
        val sameTimeA = pendingLesson(KID4, at("08:20:00Z"), "Câu 1")
        val sameTimeB = pendingLesson(KID2, at("08:20:00Z"), "Câu 1", "Câu 2", "Câu 3")
        readyLesson(KID2, at("08:30:00Z"), "Câu 1")
        val rejected = pendingLesson(KID4, at("08:40:00Z"), "Câu 1")
        repo.reject(rejected.id, at("09:00:00Z"))

        val list = repo.pendingReview()

        // Same time: the one saved later comes first.
        assertEquals(listOf(sameTimeB.id, sameTimeA.id, older.id), list.map { it.id })
        assertEquals(
            LessonSummary(
                id = sameTimeA.id,
                profileId = KID4,
                nickname = "Cún",
                title = "Bài 5: Em có xinh tươi không?",
                subject = Subject.TIENG_VIET,
                itemCount = 1,
                extracted = true,
                submittedAt = at("08:20:00Z"),
            ),
            list[1],
        )
        assertEquals(listOf(3, 1, 2), list.map { it.itemCount })
        assertEquals(listOf("Mèo", "Cún", "Mèo"), list.map { it.nickname })
    }

    @Test
    fun draftItems_onlyForPendingReview() = runTest {
        val pending = pendingLesson(KID2, at("08:05:00Z"), "Câu 1")
        val ready = readyLesson(KID2, at("08:06:00Z"), "Câu 1")
        val rejected = pendingLesson(KID2, at("08:07:00Z"), "Câu 1")
        repo.reject(rejected.id, at("09:00:00Z"))

        assertEquals(listOf(itemDraft("Câu 1")), repo.draftItems(pending.id))
        assertTrue(repo.draftItems(ready.id).isEmpty())
        assertTrue(repo.draftItems(rejected.id).isEmpty())
        assertTrue(repo.draftItems("missing").isEmpty())
    }

    @Test
    fun approve_pendingReview_becomesReady_withTheParentItemsAsNewCards() = runTest {
        val lesson = pendingLesson(KID2, at("08:05:00Z"), "Câu AI 1", "Câu AI 2")
        val parentItems = listOf(
            itemDraft("Câu sửa 1"),
            itemDraft("Câu anh chị thêm").copy(origin = ReviewOrigin.PARENT),
            itemDraft("Câu sửa 2").copy(origin = ReviewOrigin.BOOK),
        )

        val ok = repo.approve(lesson.id, "Bài 5 (sửa)", Subject.TOAN, parentItems, at("09:00:00.123456Z"))

        assertTrue(ok)
        val saved = repo.lesson(lesson.id)!!
        assertEquals(LessonStatus.READY, saved.status)
        assertEquals("Bài 5 (sửa)", saved.title)
        assertEquals(Subject.TOAN, saved.subject)
        assertEquals(at("09:00:00.123Z"), saved.reviewedAt)
        assertEquals(at("08:05:00Z"), saved.submittedAt)
        assertTrue(repo.pendingReview().isEmpty())

        val entries = repo.entries(KID2)
        assertEquals(listOf("Câu sửa 1", "Câu anh chị thêm", "Câu sửa 2"), entries.map { it.item.question })
        assertEquals(
            listOf(ReviewOrigin.GENERATED, ReviewOrigin.PARENT, ReviewOrigin.BOOK),
            entries.map {
                it.item.origin
            },
        )
        val first = entries[0].item
        assertEquals(lesson.id, first.lessonId)
        assertEquals(KID2, first.profileId)
        assertEquals("Đáp án Câu sửa 1", first.answer)
        assertEquals("Gợi ý Câu sửa 1", first.hint)
        assertEquals("Tiêu chí Câu sửa 1", first.criteria)
        assertEquals("Trích Câu sửa 1", first.sourceQuote)
        assertTrue(entries.all { it.item.box == 1 && it.item.dueDate == null && it.item.lastResultCorrect == null })
        val orders = entries.map { it.item.createdOrder }
        assertEquals(orders.sorted(), orders)
        assertEquals(orders.size, orders.toSet().size)
        assertEquals(entries.size, entries.map { it.item.id }.toSet().size)
        // Only the new rows exist: the AI drafts were replaced.
        assertEquals(listOf(3L), rows("SELECT COUNT(*) FROM review_items"))
    }

    @Test
    fun approve_later_givesLargerCreatedOrder() = runTest {
        val first = readyLesson(KID2, at("08:05:00Z"), "A1", "A2")
        val second = pendingLesson(KID2, at("08:06:00Z"), "B1")
        repo.approve(second.id, "B", Subject.TOAN, listOf(itemDraft("B1")), at("10:00:00Z"))

        val entries = repo.entries(KID2)

        assertEquals(listOf("A1", "A2", "B1"), entries.map { it.item.question })
        assertEquals(listOf(first.id, first.id, second.id), entries.map { it.item.lessonId })
        assertTrue(entries[1].item.createdOrder < entries[2].item.createdOrder)
    }

    @Test
    fun approve_emptyItemsOrWrongState_returnsFalse_andChangesNothing() = runTest {
        val pending = pendingLesson(KID2, at("08:05:00Z"), "Câu 1")
        val draft = repo.createDraft(KID2, at("08:06:00Z"))
        val ready = readyLesson(KID2, at("08:07:00Z"), "Câu 1")
        val rejected = pendingLesson(KID2, at("08:08:00Z"), "Câu 1")
        repo.reject(rejected.id, at("09:00:00Z"))
        val before = listOf(pending, draft, ready, rejected).map { repo.lesson(it.id) }
        val entriesBefore = repo.entries(KID2)

        assertFalse(repo.approve(pending.id, "T", Subject.TOAN, emptyList(), at("10:00:00Z")))
        assertFalse(repo.approve(draft.id, "T", Subject.TOAN, listOf(itemDraft("X")), at("10:00:00Z")))
        assertFalse(repo.approve(ready.id, "T", Subject.TOAN, listOf(itemDraft("X")), at("10:00:00Z")))
        assertFalse(repo.approve(rejected.id, "T", Subject.TOAN, listOf(itemDraft("X")), at("10:00:00Z")))
        assertFalse(repo.approve("missing", "T", Subject.TOAN, listOf(itemDraft("X")), at("10:00:00Z")))

        assertEquals(before, listOf(pending, draft, ready, rejected).map { repo.lesson(it.id) })
        assertEquals(entriesBefore, repo.entries(KID2))
        assertEquals(listOf("Câu 1"), repo.draftItems(pending.id).map { it.question })
    }

    @Test
    fun reject_pendingReview_becomesRejected_pagesStay_otherStatesDoNotChange() = runTest {
        val pending = pendingLesson(KID2, at("08:05:00Z"), "Câu 1")
        val page = savePage(pending.id, "page")
        val ready = readyLesson(KID2, at("08:06:00Z"), "Câu 1")
        val draft = repo.createDraft(KID2, at("08:07:00Z"))

        repo.reject(pending.id, at("09:00:00Z"))
        repo.reject(pending.id, at("09:30:00Z"))
        repo.reject(ready.id, at("09:00:00Z"))
        repo.reject(draft.id, at("09:00:00Z"))
        repo.reject("missing", at("09:00:00Z"))

        val rejected = repo.lesson(pending.id)!!
        assertEquals(LessonStatus.REJECTED, rejected.status)
        // A second tap does not move the time.
        assertEquals(at("09:00:00Z"), rejected.reviewedAt)
        assertEquals(listOf(page), rejected.pages)
        assertTrue(page.exists())
        assertTrue(repo.pendingReview().isEmpty())
        assertEquals(LessonStatus.READY, repo.lesson(ready.id)!!.status)
        assertEquals(1, repo.entries(KID2).size)
        assertEquals(LessonStatus.DRAFT, repo.lesson(draft.id)!!.status)
    }

    @Test
    fun markNotified_savesResultAndTime() = runTest {
        val lesson = pendingLesson(KID2, at("08:05:00Z"), "Câu 1")

        repo.markNotified(lesson.id, NotifyResult.FAILED, at("08:05:10Z"))
        repo.markNotified(lesson.id, NotifyResult.SENT, at("08:06:00Z"))
        repo.markNotified("missing", NotifyResult.SENT, at("08:07:00Z"))

        val saved = repo.lesson(lesson.id)!!
        assertEquals(NotifyResult.SENT, saved.notifyResult)
        assertEquals(at("08:06:00Z"), saved.notifiedAt)
        assertEquals(LessonStatus.PENDING_REVIEW, saved.status)
    }

    // ---------- Reviews: entries, availability, updateSchedule, sessions ----------

    @Test
    fun entries_onlyReadyLessonsOfThisChild_withLessonData() = runTest {
        val ready = readyLesson(KID2, at("08:05:00Z"), "Sẵn sàng")
        pendingLesson(KID2, at("08:06:00Z"), "Chờ duyệt")
        val rejected = pendingLesson(KID2, at("08:07:00Z"), "Bị từ chối")
        repo.reject(rejected.id, at("09:00:00Z"))
        readyLesson(KID4, at("08:08:00Z"), "Của em khác")

        val entries = repo.entries(KID2)

        val entry = entries.single()
        assertEquals("Sẵn sàng", entry.item.question)
        assertEquals(ready.id, entry.item.lessonId)
        assertEquals("Bài đã duyệt", entry.lessonTitle)
        assertEquals(Subject.TIENG_VIET, entry.subject)
        assertEquals("Voi con muốn mình thật đẹp.", entry.lessonText)
        assertEquals(listOf("Của em khác"), repo.entries(KID4).map { it.item.question })
        assertTrue(repo.entries("missing").isEmpty())
    }

    @Test
    fun availability_countsNewAndDueItems_ofReadyLessonsOfThisChild() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "new", "yesterday", "today", "tomorrow")
        pendingLesson(KID2, at("08:06:00Z"), "draft")
        readyLesson(KID4, at("08:07:00Z"), "other child")
        val today = LocalDate.of(2026, 11, 11)
        val items = repo.entries(KID2).associate { it.item.question to it.item.id }
        repo.updateSchedule(items.getValue("yesterday"), 1, today.minusDays(1), false)
        repo.updateSchedule(items.getValue("today"), 2, today, true)
        repo.updateSchedule(items.getValue("tomorrow"), 3, today.plusDays(1), true)

        assertEquals(3, repo.availability(KID2, today).count)
        assertEquals(4, repo.availability(KID2, today.plusDays(1)).count)
        assertEquals(2, repo.availability(KID2, today.minusDays(1)).count)
        assertEquals(1, repo.availability(KID4, today).count)
        assertEquals(0, repo.availability("missing", today).count)
    }

    @Test
    fun updateSchedule_savesBoxDateAndResult_aMissingIdChangesNothing() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "Câu 1", "Câu 2")
        val (first, second) = repo.entries(KID2).map { it.item }

        repo.updateSchedule(first.id, 2, LocalDate.of(2026, 11, 14), true)
        repo.updateSchedule("missing", 3, LocalDate.of(2026, 12, 1), false)

        val (savedFirst, savedSecond) = repo.entries(KID2).map { it.item }
        assertEquals(first.copy(box = 2, dueDate = LocalDate.of(2026, 11, 14), lastResultCorrect = true), savedFirst)
        assertEquals(second, savedSecond)
        assertEquals(
            ReviewCard(first.id, 2, LocalDate.of(2026, 11, 14), true, first.createdOrder),
            savedFirst.toCard(),
        )
    }

    @Test
    fun session_startAddAttemptsAndComplete() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "Câu 1", "Câu 2")
        val (first, second) = repo.entries(KID2).map { it.item }

        val sessionId = repo.startSession(KID2, at("16:00:00.123456Z"))
        repo.addAttempt(sessionId, first.id, "con voi", AnswerSource.VOICE, Verdict.INCORRECT, "", at("16:01:00Z"))
        repo.addAttempt(sessionId, first.id, "", AnswerSource.DONT_KNOW, null, "", at("16:02:00Z"))
        repo.addAttempt(sessionId, second.id, "?", AnswerSource.TYPED, Verdict.CANNOT_GRADE, "lý do", at("16:02:00Z"))
        // A missing session or item changes nothing (no error).
        repo.addAttempt("missing", first.id, "x", AnswerSource.TYPED, Verdict.CORRECT, "", at("16:03:00Z"))
        repo.addAttempt(sessionId, "missing", "x", AnswerSource.TYPED, Verdict.CORRECT, "", at("16:03:00Z"))

        val session = db.reviewSessionDao().byId(sessionId)!!
        assertEquals(KID2, session.profileId)
        assertEquals(at("16:00:00.123Z"), session.startedAt)
        assertNull(session.completedAt)
        val attempts = db.reviewAttemptDao().forSession(sessionId)
        assertEquals(listOf(first.id, first.id, second.id), attempts.map { it.itemId })
        assertEquals(listOf("con voi", "", "?"), attempts.map { it.answer })
        assertEquals(listOf(AnswerSource.VOICE, AnswerSource.DONT_KNOW, AnswerSource.TYPED), attempts.map { it.source })
        assertEquals(listOf(Verdict.INCORRECT, null, Verdict.CANNOT_GRADE), attempts.map { it.verdict })
        assertEquals(listOf("", "", "lý do"), attempts.map { it.note })
        assertEquals(listOf(3L), rows("SELECT COUNT(*) FROM review_attempts"))

        repo.completeSession(sessionId, at("16:05:00Z"))
        repo.completeSession("missing", at("16:05:00Z"))

        assertEquals(at("16:05:00Z"), db.reviewSessionDao().byId(sessionId)!!.completedAt)
        assertNotEquals(sessionId, repo.startSession(KID2, at("16:10:00Z")))
    }

    // ---------- Similar questions and review queue ----------

    @Test
    fun entries_carrySimilarOf() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "root", "sim")
        val ids = repo.entries(KID2).associate { it.item.question to it.item.id }
        makeSimilar(ids.getValue("sim"), ids.getValue("root"))

        val byQuestion = repo.entries(KID2).associateBy { it.item.question }

        assertNull(byQuestion.getValue("root").item.similarOf)
        assertEquals(ids.getValue("root"), byQuestion.getValue("sim").item.similarOf)
        assertEquals(ReviewOrigin.SIMILAR, byQuestion.getValue("sim").item.origin)
    }

    @Test
    fun availabilityAndSessionIncludeBothOriginalsAndBothVariants() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "root", "sim-1", "sim-2", "single")
        val ids = repo.entries(KID2).associate { it.item.question to it.item.id }
        makeSimilar(ids.getValue("sim-1"), ids.getValue("root"))
        makeSimilar(ids.getValue("sim-2"), ids.getValue("root"))
        val today = LocalDate.of(2026, 11, 11)

        assertEquals(4, repo.availability(KID2, today).count)
        val first = requireNotNull(repo.openSession(KID2, today, at("09:25:00Z")))
        assertEquals(listOf("root", "sim-1", "sim-2", "single"), first.entries.map { it.item.question })

        // A correct answer reschedules only the card that the child answered.
        answer(requireNotNull(first.sessionId), ids.getValue("root"), "2026-11-11T09:30:00Z")
        repo.updateSchedule(ids.getValue("root"), 2, today.plusDays(3), true)

        assertEquals(3, repo.availability(KID2, today).count)
        val second = requireNotNull(repo.openSession(KID2, today, at("09:40:00Z")))
        assertEquals(listOf("sim-1", "sim-2", "single"), second.entries.map { it.item.question })
    }

    @Test
    fun openingConsumesSkipsOnceAndRetirementPreservesTheAttempt() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "skip", "finish")
        val today = LocalDate.of(2026, 11, 11)
        val ids = repo.entries(KID2).associate { it.item.question to it.item.id }
        val skippedId = ids.getValue("skip")
        val finalId = ids.getValue("finish")
        // §18: the extra day (box 4) retires the card on any result.
        repo.updateSchedule(finalId, ReviewScheduler.EXTRA_BOX, today, false)
        db.reviewItemDao().applyQueue(skippedId, false, 1, 0)

        assertEquals(ReviewAvailability(1), repo.availability(KID2, today))
        val opened = requireNotNull(repo.openSession(KID2, today, at("08:10:00Z")))
        val sessionId = requireNotNull(opened.sessionId)
        val card = opened.entries.single().item.toCard()
        assertEquals(finalId, card.id)
        repo.addAttempt(
            sessionId,
            finalId,
            "sai",
            AnswerSource.TYPED,
            Verdict.INCORRECT,
            "",
            at("08:12:00Z"),
            schedule = ReviewScheduler.next(card, correct = false, today = today).let {
                ReviewSchedule(
                    it.box,
                    requireNotNull(it.dueDate),
                    lastResultCorrect = false,
                    retired = it.retired,
                    everWrong = it.everWrong,
                )
            },
        )

        // Replaying a pending web update after consumption cannot skip the item again.
        db.reviewItemDao().applyQueue(skippedId, false, 1, 0)
        val next = requireNotNull(repo.openSession(KID2, today, at("08:13:00Z")))
        assertEquals(skippedId, next.entries.single().item.id)
        assertEquals("sai", db.reviewAttemptDao().forSession(sessionId).single().answer)
        assertTrue(requireNotNull(db.reviewItemDao().byId(finalId)).retired)
    }

    @Test
    fun queueEditsKeepTheOpenSessionAndFillTheNextSessionFromWaitingCards() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "a", "b", "c", "d", "e", "f", "g")
        val today = LocalDate.of(2026, 11, 11)
        val opened = requireNotNull(repo.openSession(KID2, today, at("08:10:00Z")))
        val (skipped, retired) = opened.entries.map { it.item.id }

        db.reviewItemDao().applyQueue(skipped, false, 1, 0)
        db.reviewItemDao().applyQueue(retired, true, 0, 0)

        assertEquals(listOf("a", "b", "c", "d", "e"), opened.entries.map { it.item.question })
        val next = requireNotNull(repo.openSession(KID2, today, at("08:20:00Z")))
        assertEquals(listOf("c", "d", "e", "f", "g"), next.entries.map { it.item.question })
        val later = requireNotNull(repo.openSession(KID2, today, at("08:30:00Z")))
        assertEquals(listOf("a", "c", "d", "e", "f"), later.entries.map { it.item.question })
    }

    @Test
    fun allSkippedOpeningConsumesTheRequestWithoutCreatingASession() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "only")
        val today = LocalDate.of(2026, 11, 11)
        val id = repo.entries(KID2).single().item.id
        db.reviewItemDao().applyQueue(id, false, 1, 0)

        assertEquals(ReviewAvailability(0, allSkipped = true), repo.availability(KID2, today))
        val opening = requireNotNull(repo.openSession(KID2, today, at("08:10:00Z")))
        assertNull(opening.sessionId)
        assertTrue(opening.entries.isEmpty())
        assertEquals(ReviewAvailability(1), repo.availability(KID2, today))
    }

    // ---------- English-only session (server/CONTRACT.md §19) ----------

    @Test
    fun consumeSkipsOfEnglish_leavesMathRowsUnchanged() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "math", subject = Subject.TOAN)
        readyLesson(KID2, at("08:06:00Z"), "english", subject = Subject.TIENG_ANH)
        readyLesson(KID4, at("08:07:00Z"), "other child", subject = Subject.TIENG_ANH)
        val ids = (repo.entries(KID2) + repo.entries(KID4)).associate { it.item.question to it.item.id }
        ids.values.forEach { db.reviewItemDao().applyQueue(it, false, 1, 0) }

        repo.consumeSkips(KID2, Subject.TIENG_ANH)

        val dao = db.reviewItemDao()
        assertEquals(1, requireNotNull(dao.byId(ids.getValue("english"))).skippedRevision)
        assertEquals(0, requireNotNull(dao.byId(ids.getValue("math"))).skippedRevision)
        assertEquals(0, requireNotNull(dao.byId(ids.getValue("other child"))).skippedRevision)

        // Null = every pending skip of the child, as before.
        repo.consumeSkips(KID2, null)
        assertEquals(1, requireNotNull(dao.byId(ids.getValue("math"))).skippedRevision)
        assertEquals(0, requireNotNull(dao.byId(ids.getValue("other child"))).skippedRevision)
    }

    @Test
    fun openSessionWithEnglish_picksOnlyEnglishCards_andKeepsTheMathSkip() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "math", "math skipped", subject = Subject.TOAN)
        readyLesson(KID2, at("08:06:00Z"), "english", "english skipped", subject = Subject.TIENG_ANH)
        val today = LocalDate.of(2026, 11, 11)
        val ids = repo.entries(KID2).associate { it.item.question to it.item.id }
        db.reviewItemDao().applyQueue(ids.getValue("math skipped"), false, 1, 0)
        db.reviewItemDao().applyQueue(ids.getValue("english skipped"), false, 1, 0)

        assertEquals(ReviewAvailability(1), repo.availability(KID2, today, Subject.TIENG_ANH))
        val opened = requireNotNull(repo.openSession(KID2, today, at("08:10:00Z"), Subject.TIENG_ANH))

        assertEquals(listOf("english"), opened.entries.map { it.item.question })
        val dao = db.reviewItemDao()
        assertEquals(1, requireNotNull(dao.byId(ids.getValue("english skipped"))).skippedRevision)
        assertEquals(0, requireNotNull(dao.byId(ids.getValue("math skipped"))).skippedRevision)
        // The next normal session still skips the Math card once.
        val normal = requireNotNull(repo.openSession(KID2, today, at("08:20:00Z")))
        assertEquals(listOf("math", "english", "english skipped"), normal.entries.map { it.item.question })
        assertEquals(1, requireNotNull(dao.byId(ids.getValue("math skipped"))).skippedRevision)
    }

    // ---------- Variants and bonus cards (server/CONTRACT.md §18) ----------

    @Test
    fun pool_hasTheVariantsTheShownHistoryAndTheItemsAnsweredToday() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "a", "b")
        readyLesson(KID4, at("08:06:00Z"), "other")
        val (a, b) = repo.entries(KID2).map { it.item }
        val other = repo.entries(KID4).single().item
        db.reviewVariantDao().replaceForItem(a.id, listOf(variantRow("v2", a.id, 2), variantRow("v1", a.id, 1)))
        val session = repo.startSession(KID2, Instant.parse("2026-11-10T16:00:00Z"))
        val otherSession = repo.startSession(KID4, at("08:00:00Z"))
        // 23:30 on Nov 10 in Vietnam: yesterday. 00:30 on Nov 11: today (the clock says Nov 11, 15:00).
        addAnswer(session, b.id, Instant.parse("2026-11-10T16:30:00Z"))
        addAnswer(session, a.id, Instant.parse("2026-11-10T17:30:00Z"), variantId = "v1")
        addAnswer(session, a.id, at("07:00:00Z"), variantId = "v1")
        addAnswer(otherSession, other.id, at("07:00:00Z"))

        val pool = repo.pool(KID2, LocalDate.of(2026, 11, 11))

        assertEquals(listOf("a", "b"), pool.entries.map { it.item.question })
        assertEquals(listOf("v1", "v2"), pool.variants.getValue(a.id).map { it.id })
        assertEquals("Hỏi v1", pool.variants.getValue(a.id).first().question)
        assertFalse(b.id in pool.variants)
        assertEquals(
            listOf(
                ShownVariant("v1", Instant.parse("2026-11-10T17:30:00Z")),
                ShownVariant("v1", at("07:00:00Z")),
            ),
            pool.shown.getValue(a.id),
        )
        // Only a: b was answered yesterday, and the other child does not count.
        assertEquals(setOf(a.id), pool.answeredToday)
    }

    @Test
    fun openSession_reviewedCardShowsAVariant_andABonusCardFillsTheDay() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "due", "old")
        val today = LocalDate.of(2026, 11, 11)
        val ids = repo.entries(KID2).associate { it.item.question to it.item.id }
        val dueId = ids.getValue("due")
        val oldId = ids.getValue("old")
        repo.updateSchedule(dueId, 2, today, true)
        db.reviewItemDao().updateSchedule(oldId, 4, today.minusDays(2), false, retired = true, everWrong = true)
        db.reviewVariantDao().replaceForItem(dueId, listOf(variantRow("d1", dueId, 1)))
        db.reviewVariantDao().replaceForItem(oldId, listOf(variantRow("o1", oldId, 1)))

        assertEquals(ReviewAvailability(2), repo.availability(KID2, today))
        val opened = requireNotNull(repo.openSession(KID2, today, at("08:10:00Z")))
        assertEquals(listOf(dueId, oldId), opened.entries.map { it.item.id })
        assertEquals(listOf("d1", "o1"), opened.entries.map { it.variant?.id })
        assertEquals(listOf(false, true), opened.entries.map { it.bonus })

        // The bonus answer: only bonusDate (and everWrong) change, in the same transaction as the attempt.
        db.exec("DELETE FROM sync_outbox")
        repo.addAttempt(
            requireNotNull(opened.sessionId),
            oldId,
            "đúng",
            AnswerSource.TYPED,
            Verdict.CORRECT,
            "",
            at("08:12:00Z"),
            variantId = "o1",
            bonus = BonusMark(today, everWrong = false),
        )

        val old = requireNotNull(db.reviewItemDao().byId(oldId))
        assertEquals(today, old.bonusDate)
        assertEquals(4, old.box)
        assertEquals(today.minusDays(2), old.dueDate)
        assertEquals(false, old.lastResultCorrect)
        assertTrue(old.retired && old.everWrong)
        assertEquals("o1", db.reviewAttemptDao().forSession(opened.sessionId!!).single().variantId)
        // The bonusDate change is pushed (review_items trigger, §18.2).
        assertTrue(db.outboxKeys().contains(Triple("review_items", oldId, "U")))
        // The bonus card is used up: only the due card is left.
        assertEquals(ReviewAvailability(1), repo.availability(KID2, today))
    }

    @Test
    fun addAttempt_everWrongNeverGoesBackToFalse() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "a")
        val id = repo.entries(KID2).single().item.id
        val today = LocalDate.of(2026, 11, 11)
        val session = repo.startSession(KID2, at("08:10:00Z"))

        repo.addAttempt(
            session,
            id,
            "sai",
            AnswerSource.TYPED,
            Verdict.INCORRECT,
            "",
            at("08:11:00Z"),
            schedule = ReviewSchedule(
                2,
                today.plusDays(1),
                lastResultCorrect = false,
                retired = false,
                everWrong = true,
            ),
        )
        repo.addAttempt(
            session,
            id,
            "đúng",
            AnswerSource.TYPED,
            Verdict.CORRECT,
            "",
            at("08:12:00Z"),
            schedule = ReviewSchedule(3, today.plusDays(2), lastResultCorrect = true, retired = false),
        )

        val item = requireNotNull(db.reviewItemDao().byId(id))
        assertEquals(3, item.box)
        assertTrue(item.everWrong)
        assertNull(item.bonusDate)
    }

    @Test
    fun requestExplain_savesTheVariantId() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "a")
        val id = repo.entries(KID2).single().item.id
        val session = repo.startSession(KID2, at("16:00:00Z"))

        assertEquals(AppResult.Ok(Unit), repo.requestExplain(KID2, session, id, at("16:01:00Z"), variantId = "v1"))

        assertEquals("v1", db.helpRequestDao().openReviewExplain(id)!!.reviewVariantId)
    }

    @Test
    fun requestExplain_savesOneOpenRequest_anOpenOneIsNotRepeated() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "Câu 1", "Câu 2")
        val (first, second) = repo.entries(KID2).map { it.item }
        val session = repo.startSession(KID2, at("16:00:00Z"))
        val entriesBefore = repo.entries(KID2)
        db.exec("DELETE FROM sync_outbox")

        assertEquals(AppResult.Ok(Unit), repo.requestExplain(KID2, session, first.id, at("16:01:00.123456Z")))
        assertEquals(AppResult.Ok(Unit), repo.requestExplain(KID2, session, first.id, at("16:02:00Z")))

        val saved = db.helpRequestDao().openReviewExplain(first.id)!!
        assertEquals(KID2, saved.profileId)
        assertEquals(HelpReason.REVIEW_EXPLAIN, saved.reason)
        assertEquals(HelpStatus.OPEN, saved.status)
        assertEquals(first.id, saved.reviewItemId)
        assertEquals(session, saved.reviewSessionId)
        assertNull(saved.sessionId)
        assertNull(saved.questionId)
        assertEquals(at("16:01:00.123Z"), saved.createdAt)
        assertEquals("", saved.parentNote)
        assertNull(saved.notifyResult)
        assertEquals(listOf(1L), rows("SELECT COUNT(*) FROM help_requests"))
        // The sync pushes it (the server sends the Telegram message), once.
        assertEquals(listOf(Triple("help_requests", saved.id, "U")), db.outboxKeys())
        // The Leitner schedule does not change.
        assertEquals(entriesBefore, repo.entries(KID2))

        // Another item gets its own request.
        repo.requestExplain(KID2, session, second.id, at("16:03:00Z"))
        assertEquals(listOf(2L), rows("SELECT COUNT(*) FROM help_requests"))

        // After the parent answered, the child can ask again about the same item.
        db.helpRequestDao().resolve(saved.id, "Giải thích", at("17:00:00Z"))
        repo.requestExplain(KID2, session, first.id, at("17:05:00Z"))
        assertEquals(listOf(3L), rows("SELECT COUNT(*) FROM help_requests"))
    }

    @Test
    fun requestExplain_twoAtTheSameTime_makeOneRow() = runTest {
        readyLesson(KID2, at("08:05:00Z"), "Câu 1")
        val item = repo.entries(KID2).single().item
        val session = repo.startSession(KID2, at("16:00:00Z"))

        val results = coroutineScope {
            List(4) { async(Dispatchers.IO) { repo.requestExplain(KID2, session, item.id, at("16:01:00Z")) } }
                .awaitAll()
        }

        assertTrue(results.all { it == AppResult.Ok(Unit) })
        assertEquals(listOf(1L), rows("SELECT COUNT(*) FROM help_requests"))
    }

    @Test
    fun requestExplain_databaseError_isAnErrorValue() = runTest {
        // A missing profile fails the foreign key. It must come back as a value, not as an exception.
        val result = repo.requestExplain("missing", "rs1", "i1", at("16:01:00Z"))

        assertTrue(result is AppResult.Error)
        assertEquals(listOf(0L), rows("SELECT COUNT(*) FROM help_requests"))
    }

    // ---------- Foreign keys ----------

    @Test
    fun deletingAProfile_deletesItsLessonsPagesItemsSessionsAndAttempts() = runTest {
        val kid2Lesson = readyLesson(KID2, at("08:05:00Z"), "Câu 1")
        savePage(kid2Lesson.id, "page")
        val item = repo.entries(KID2).single().item
        val sessionId = repo.startSession(KID2, at("16:00:00Z"))
        repo.addAttempt(sessionId, item.id, "a", AnswerSource.TYPED, Verdict.CORRECT, "", at("16:01:00Z"))
        val kid4Lesson = readyLesson(KID4, at("08:06:00Z"), "Câu 4")
        val kid4Session = repo.startSession(KID4, at("16:00:00Z"))

        db.useWriterConnection { it.executeSQL("DELETE FROM profiles WHERE id = '$KID2'") }

        assertNull(repo.lesson(kid2Lesson.id))
        assertTrue(repo.entries(KID2).isEmpty())
        assertNull(db.reviewSessionDao().byId(sessionId))
        assertEquals(listOf(0L), rows("SELECT COUNT(*) FROM lesson_pages"))
        assertEquals(listOf(0L), rows("SELECT COUNT(*) FROM review_attempts"))
        // The other child keeps everything.
        assertEquals(LessonStatus.READY, repo.lesson(kid4Lesson.id)!!.status)
        assertEquals(1, repo.entries(KID4).size)
        assertEquals(KID4, db.reviewSessionDao().byId(kid4Session)!!.profileId)
    }

    @Test
    fun deletingALesson_deletesItsItemsAndTheirAttempts_butTheSessionStays() = runTest {
        val lesson = readyLesson(KID2, at("08:05:00Z"), "Câu 1")
        val item = repo.entries(KID2).single().item
        val sessionId = repo.startSession(KID2, at("16:00:00Z"))
        repo.addAttempt(sessionId, item.id, "a", AnswerSource.TYPED, Verdict.CORRECT, "", at("16:01:00Z"))
        repo.completeSession(sessionId, at("16:05:00Z"))

        db.useWriterConnection { it.executeSQL("DELETE FROM lessons WHERE id = '${lesson.id}'") }

        assertTrue(repo.entries(KID2).isEmpty())
        assertTrue(db.reviewAttemptDao().forSession(sessionId).isEmpty())
        // The streak (M4) still counts the completed session.
        assertEquals(at("16:05:00Z"), db.reviewSessionDao().byId(sessionId)!!.completedAt)
    }

    // ---------- Helpers ----------

    private fun at(time: String): Instant = Instant.parse("2026-11-11T$time")

    private fun source(name: String): File = File(tmp.root, "$name-${System.nanoTime()}.jpg").apply {
        writeText(name)
    }

    private suspend fun savePage(lessonId: String, name: String): File =
        (repo.savePage(lessonId, source(name)) as AppResult.Ok).value

    private fun itemDraft(question: String) = ReviewItemDraft(
        question = question,
        answer = "Đáp án $question",
        hint = "Gợi ý $question",
        criteria = "Tiêu chí $question",
        sourceQuote = "Trích $question",
        origin = ReviewOrigin.GENERATED,
    )

    private fun extract(vararg questions: String) = LessonExtract(
        imageQuality = ImageQuality.CLEAR,
        subject = Subject.TIENG_VIET,
        title = "Bài 5: Em có xinh tươi không?",
        sourceText = "Voi con muốn mình thật đẹp.",
        items = questions.map {
            val draft = itemDraft(it)
            ExtractedItem(draft.question, draft.answer, draft.hint, draft.criteria, draft.sourceQuote, draft.origin)
        },
    )

    /** A lesson that the child sent with AI items at [submittedAt]. */
    private suspend fun pendingLesson(profileId: String, submittedAt: Instant, vararg questions: String): Lesson {
        val draft = repo.createDraft(profileId, submittedAt.minusSeconds(60))
        return repo.saveExtraction(draft.id, extract(*questions), submittedAt)!!
    }

    /** A lesson that the parent approved right after it was sent. */
    private suspend fun readyLesson(
        profileId: String,
        submittedAt: Instant,
        vararg questions: String,
        subject: Subject = Subject.TIENG_VIET,
    ): Lesson {
        val lesson = pendingLesson(profileId, submittedAt, *questions)
        assertTrue(
            repo.approve(
                lesson.id,
                "Bài đã duyệt",
                subject,
                questions.map { itemDraft(it) },
                submittedAt.plusSeconds(60),
            ),
        )
        return repo.lesson(lesson.id)!!
    }

    /** One answer at [isoTime] (an ISO instant). */
    private suspend fun answer(sessionId: String, itemId: String, isoTime: String) {
        repo.addAttempt(sessionId, itemId, "x", AnswerSource.TYPED, Verdict.CORRECT, "", Instant.parse(isoTime))
    }

    private suspend fun addAnswer(sessionId: String, itemId: String, time: Instant, variantId: String? = null) {
        repo.addAttempt(sessionId, itemId, "x", AnswerSource.TYPED, Verdict.CORRECT, "", time, variantId = variantId)
    }

    private fun variantRow(id: String, itemId: String, position: Int) =
        ReviewVariantEntity(id, itemId, position, "Hỏi $id", "Đáp $id", "Gợi ý $id", "Tiêu chí $id")

    /** Only the server makes similar items (LESSON_DECIDED), so the test writes the columns with SQL. */
    private suspend fun makeSimilar(itemId: String, rootId: String) {
        db.exec("UPDATE review_items SET origin = 'SIMILAR', similarOf = '$rootId' WHERE id = '$itemId'")
    }

    /** The first column of each row, for COUNT(*) checks. */
    private suspend fun rows(sql: String): List<Long> = db.useWriterConnection { transactor ->
        transactor.usePrepared(sql) { statement ->
            buildList { while (statement.step()) add(statement.getLong(0)) }
        }
    }

    private companion object {
        const val KID2 = "kid2"
        const val KID4 = "kid4"
    }
}
