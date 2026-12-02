package com.dong.homeworkbuddy.feature.help

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReadQuestion
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.sync.item
import com.dong.homeworkbuddy.core.sync.lesson
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.AttemptSource
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.PhotoKind
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.check.RoomCheckRepository
import com.dong.homeworkbuddy.feature.review.LessonStatus
import com.dong.homeworkbuddy.feature.review.RoomLessonRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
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

@RunWith(AndroidJUnit4::class)
class RoomHelpRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var filesDir: File
    private val json = Json { ignoreUnknownKeys = true }
    private val clock = FixedAppClock(Instant.parse("2026-11-11T08:00:00Z"))

    // RoomCheckRepository makes the profiles, sessions, photos, questions and attempts, like the real app.
    private lateinit var check: RoomCheckRepository
    private lateinit var repo: RoomHelpRepository

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        filesDir = tmp.newFolder("files")
        check = RoomCheckRepository(db, filesDir, json, clock = clock)
        repo = RoomHelpRepository(db, filesDir, json)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun create_savesAnOpenRequest_andGetReturnsIt() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)
        val question = check.saveReadResult(session.id, readResult)[0]

        val created = repo.create(kid.id, session.id, question.id, HelpReason.CANNOT_GRADE, at("08:05:00.123456Z"))

        assertEquals(
            HelpRequest(
                id = created.id,
                profileId = kid.id,
                sessionId = session.id,
                questionId = question.id,
                reason = HelpReason.CANNOT_GRADE,
                status = HelpStatus.OPEN,
                // The database keeps millis, so the returned value is cut to millis too.
                createdAt = at("08:05:00.123Z"),
                notifyResult = null,
                notifiedAt = null,
                resolvedAt = null,
                parentNote = "",
                seenByKid = false,
                reviewItemId = null,
                reviewSessionId = null,
            ),
            created,
        )
        assertEquals(created, repo.get(created.id))
        assertNull(repo.get("missing"))
    }

    @Test
    fun create_newIdEachTime() = runTest {
        val kid = kid()

        val first = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:00:00Z"))
        val second = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:00:00Z"))

        assertNotEquals(first.id, second.id)
    }

    @Test
    fun create_unknownSessionOrQuestion_savesNullInstead() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)

        val oldQuestion = repo.create(
            kid.id,
            session.id,
            "replaced-question",
            HelpReason.TOO_MANY_TRIES,
            at("08:00:00Z"),
        )
        val noSession = repo.create(kid.id, "gone-session", null, HelpReason.UNREADABLE, at("08:01:00Z"))

        assertEquals(session.id, oldQuestion.sessionId)
        assertNull(oldQuestion.questionId)
        assertEquals(oldQuestion, repo.get(oldQuestion.id))
        assertNull(noSession.sessionId)
        assertEquals(noSession, repo.get(noSession.id))
    }

    @Test
    fun markNotified_savesResultAndTime() = runTest {
        val kid = kid()
        val request = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:00:00Z"))

        repo.markNotified(request.id, NotifyResult.FAILED, at("08:00:10Z"))
        repo.markNotified(request.id, NotifyResult.SENT, at("08:01:00Z"))
        repo.markNotified("missing", NotifyResult.SENT, at("08:02:00Z"))

        val saved = repo.get(request.id)!!
        assertEquals(NotifyResult.SENT, saved.notifyResult)
        assertEquals(at("08:01:00Z"), saved.notifiedAt)
        assertEquals(HelpStatus.OPEN, saved.status)
    }

    @Test
    fun open_onlyOpenRequests_newestFirst() = runTest {
        val kid = kid()
        val oldest = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:00:00Z"))
        val sameTimeA = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:10:00Z"))
        val sameTimeB = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:10:00Z"))
        val resolved = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:20:00Z"))
        repo.resolve(resolved.id, "", at("08:30:00Z"))

        // Same time: the one saved later comes first.
        assertEquals(listOf(sameTimeB.id, sameTimeA.id, oldest.id), repo.open().map { it.id })
    }

    @Test
    fun resolve_setsStatusNoteAndTime_onlyOnce() = runTest {
        val kid = kid()
        val request = repo.create(kid.id, null, null, HelpReason.CANNOT_GRADE, at("08:00:00Z"))

        repo.resolve(request.id, "Em viết thiếu dấu chấm.", at("09:00:00Z"))
        // A second tap does not change the first answer.
        repo.resolve(request.id, "Khác", at("09:05:00Z"))
        repo.resolve("missing", "x", at("09:00:00Z"))

        val saved = repo.get(request.id)!!
        assertEquals(HelpStatus.RESOLVED, saved.status)
        assertEquals("Em viết thiếu dấu chấm.", saved.parentNote)
        assertEquals(at("09:00:00Z"), saved.resolvedAt)
        assertFalse(saved.seenByKid)
        assertTrue(repo.open().isEmpty())
    }

    @Test
    fun detail_withQuestion_hasEverything() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)
        val task = savePhoto(session.id, PhotoKind.TASK, "task")
        val page1 = savePhoto(session.id, PhotoKind.ANSWER, "page1")
        val page2 = savePhoto(session.id, PhotoKind.ANSWER, "page2")
        savePhoto(session.id, PhotoKind.FIX, "fix-old")
        val newestFix = savePhoto(session.id, PhotoKind.FIX, "fix-new")
        val (question, other) = check.saveReadResult(session.id, readResult)
        check.updateQuestion(question.copy(confirmedAnswer = "27 + 18 = 45", status = QuestionStatus.NEEDS_HELP))
        clock.instant = at("08:01:00Z")
        check.addAttempt(question.id, "45", AttemptSource.KEYPAD, correct = false)
        clock.instant = at("08:02:00Z")
        check.addAttempt(question.id, "44", AttemptSource.PHOTO, correct = null)
        check.addAttempt(other.id, "other", AttemptSource.KEYPAD, correct = true)
        val request = repo.create(kid.id, session.id, question.id, HelpReason.TOO_MANY_TRIES, at("08:03:00Z"))

        val detail = repo.detail(request.id)!!

        assertEquals(request, detail.request)
        assertEquals(kid, detail.profile)
        assertEquals(check.questions(session.id)[0], detail.question)
        // Only the answer pages, in save order, as absolute files under filesDir.
        assertEquals(listOf(page1, page2), detail.answerPhotos)
        assertTrue(detail.answerPhotos.all { it.isAbsolute && it.path.startsWith(filesDir.path) && it.exists() })
        assertFalse(task in detail.answerPhotos)
        assertEquals(newestFix, detail.fixPhoto)
        // Only this question's attempts, oldest first.
        assertEquals(
            listOf(
                AttemptRecord("45", AttemptSource.KEYPAD, false, at("08:01:00Z")),
                AttemptRecord("44", AttemptSource.PHOTO, null, at("08:02:00Z")),
            ),
            detail.attempts,
        )
    }

    @Test
    fun detail_pageLevelRequest_hasPagesButNoQuestionNoFixPhoto() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)
        val page = savePhoto(session.id, PhotoKind.ANSWER, "page")
        savePhoto(session.id, PhotoKind.FIX, "fix")
        val request = repo.create(kid.id, session.id, null, HelpReason.UNREADABLE, at("08:00:00Z"))

        val detail = repo.detail(request.id)!!

        assertNull(detail.question)
        assertEquals(listOf(page), detail.answerPhotos)
        assertNull(detail.fixPhoto)
        assertTrue(detail.attempts.isEmpty())
    }

    @Test
    fun detail_questionWithoutRetake_hasNoFixPhoto() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)
        val question = check.saveReadResult(session.id, readResult)[0]
        val request = repo.create(kid.id, session.id, question.id, HelpReason.KID_ASKED, at("08:00:00Z"))

        val detail = repo.detail(request.id)!!

        assertEquals(question, detail.question)
        assertTrue(detail.answerPhotos.isEmpty())
        assertNull(detail.fixPhoto)
        assertTrue(detail.attempts.isEmpty())
    }

    @Test
    fun detail_withoutSession_hasNoPhotos() = runTest {
        val kid = kid()
        val request = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:00:00Z"))

        val detail = repo.detail(request.id)!!

        assertEquals(kid, detail.profile)
        assertNull(detail.question)
        assertTrue(detail.answerPhotos.isEmpty())
        assertNull(detail.fixPhoto)
    }

    @Test
    fun detail_missingId_isNull() = runTest {
        assertNull(repo.detail("missing"))
    }

    @Test
    fun newRead_replacesQuestions_requestStaysWithoutQuestion() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)
        val question = check.saveReadResult(session.id, readResult)[0]
        val request = repo.create(kid.id, session.id, question.id, HelpReason.CANNOT_GRADE, at("08:00:00Z"))

        // A new read deletes the old questions. The foreign key sets questionId to null (SET NULL).
        check.saveReadResult(session.id, readResult)

        val saved = repo.get(request.id)!!
        assertNull(saved.questionId)
        assertEquals(session.id, saved.sessionId)
        assertEquals(HelpStatus.OPEN, saved.status)
        assertEquals(listOf(request.id), repo.open().map { it.id })
        assertNull(repo.detail(request.id)!!.question)
    }

    @Test
    fun deletingTheSessionOrTheProfile_deletesTheirRequests() = runTest {
        val kid = kid()
        val session = check.startSession(kid.id)
        val inSession = repo.create(kid.id, session.id, null, HelpReason.UNREADABLE, at("08:00:00Z"))
        val noSession = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:01:00Z"))

        db.useWriterConnection { it.executeSQL("DELETE FROM check_sessions WHERE id = '${session.id}'") }
        assertNull(repo.get(inSession.id))
        assertEquals(noSession, repo.get(noSession.id))

        db.useWriterConnection { it.executeSQL("DELETE FROM profiles WHERE id = '${kid.id}'") }
        assertNull(repo.get(noSession.id))
    }

    @Test
    fun unseenResolved_onlyResolvedAndUnseenOfThisChild_oldestFirst() = runTest {
        val (kid2, kid4) = kids()
        val session = check.startSession(kid2.id)
        val question = check.saveReadResult(session.id, readResult)[0]
        val first = repo.create(kid2.id, session.id, question.id, HelpReason.CANNOT_GRADE, at("08:00:00Z"))
        val second = repo.create(kid2.id, session.id, null, HelpReason.UNREADABLE, at("08:10:00Z"))
        val stillOpen = repo.create(kid2.id, null, null, HelpReason.KID_ASKED, at("08:20:00Z"))
        val otherKid = repo.create(kid4.id, null, null, HelpReason.KID_ASKED, at("08:05:00Z"))
        // Resolved in the other order: the list still follows the order the child asked.
        repo.resolve(second.id, "Chụp lại rõ hơn nhé.", at("09:00:00Z"))
        repo.resolve(first.id, "Đúng rồi!", at("09:10:00Z"))
        repo.resolve(otherKid.id, "", at("09:20:00Z"))

        val unseen = repo.unseenResolved(kid2.id)

        assertEquals(listOf(first.id, second.id), unseen.map { it.request.id })
        assertEquals(question, unseen[0].question)
        assertEquals("Đúng rồi!", unseen[0].request.parentNote)
        assertNull(unseen[1].question)
        assertFalse(stillOpen.id in unseen.map { it.request.id })
    }

    @Test
    fun unseenResolved_reviewExplain_showsOnlyWrittenExplanations_withTheReviewCard() = runTest {
        val kid = kid()
        val lessons = RoomLessonRepository(db, filesDir, clock)
        db.lessonDao().insert(lesson(status = LessonStatus.READY).copy(profileId = kid.id))
        db.reviewItemDao().insertAll(
            listOf("i1", "i2", "i3").mapIndexed { index, id ->
                item(id, position = index).copy(profileId = kid.id, question = "Hỏi $id", answer = "Đáp $id")
            },
        )
        val asked = mutableListOf<String>()
        for ((index, itemId) in listOf("i1", "i2", "i3", "gone").withIndex()) {
            assertEquals(AppResult.Ok(Unit), lessons.requestExplain(kid.id, "rs1", itemId, at("08:0$index:00Z")))
            asked += db.helpRequestDao().openReviewExplain(itemId)!!.id
        }
        val pageRequest = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:30:00Z"))
        // WRITTEN, IN_PERSON (""), only spaces, and WRITTEN for an item that is gone now.
        repo.resolve(asked[0], "Voi con thích đôi sừng của hươu.", at("09:00:00Z"))
        repo.resolve(asked[1], "", at("09:01:00Z"))
        repo.resolve(asked[2], "   ", at("09:02:00Z"))
        repo.resolve(asked[3], "Em đọc lại đoạn 2 nhé.", at("09:03:00Z"))
        // A request of another reason with an empty note still shows, as before.
        repo.resolve(pageRequest.id, "", at("09:04:00Z"))

        val unseen = repo.unseenResolved(kid.id)

        assertEquals(listOf(asked[0], asked[3], pageRequest.id), unseen.map { it.request.id })
        val written = unseen[0]
        assertEquals(HelpReason.REVIEW_EXPLAIN, written.request.reason)
        assertEquals("i1", written.request.reviewItemId)
        assertEquals("rs1", written.request.reviewSessionId)
        assertNull(written.request.sessionId)
        assertNull(written.question)
        assertEquals(ReviewHelpInfo("Hỏi i1", "Đáp i1"), written.review)
        assertEquals("Voi con thích đôi sừng của hươu.", written.request.parentNote)
        assertTrue(written.answerPhotos.isEmpty())
        assertNull(unseen[1].review)
        assertNull(unseen[2].review)

        // The child sees them once. The IN_PERSON ones never show and stay unseen.
        repo.markSeen(unseen.map { it.request.id })
        assertTrue(repo.unseenResolved(kid.id).isEmpty())
        assertFalse(repo.get(asked[1])!!.seenByKid)
    }

    @Test
    fun unseenResolved_explainOnAVariantShowsTheVariant_orNothingWhenItIsGone() = runTest {
        val kid = kid()
        val lessons = RoomLessonRepository(db, filesDir, clock)
        db.lessonDao().insert(lesson(status = LessonStatus.READY).copy(profileId = kid.id))
        db.reviewItemDao().insertAll(
            listOf("i1", "i2").mapIndexed { index, id ->
                item(id, position = index).copy(profileId = kid.id, question = "Hỏi $id", answer = "Đáp $id")
            },
        )
        db.reviewVariantDao().replaceForItem(
            "i1",
            listOf(ReviewVariantEntity("v1", "i1", 1, "Hỏi biến thể", "Đáp biến thể", "", "")),
        )
        lessons.requestExplain(kid.id, "rs1", "i1", at("08:00:00Z"), variantId = "v1")
        // A variant that is not on the tablet any more (for example rejected later on the web).
        lessons.requestExplain(kid.id, "rs1", "i2", at("08:01:00Z"), variantId = "gone")
        val first = db.helpRequestDao().openReviewExplain("i1")!!.id
        val second = db.helpRequestDao().openReviewExplain("i2")!!.id
        repo.resolve(first, "Em lấy 42 trừ 17.", at("09:00:00Z"))
        repo.resolve(second, "Em đọc lại nhé.", at("09:01:00Z"))

        val unseen = repo.unseenResolved(kid.id)

        assertEquals(listOf(first, second), unseen.map { it.request.id })
        assertEquals("v1", unseen[0].request.reviewVariantId)
        assertEquals(ReviewHelpInfo("Hỏi biến thể", "Đáp biến thể"), unseen[0].review)
        // Not the root question: the note explains the variant.
        assertNull(unseen[1].review)
    }

    @Test
    fun open_includesReviewExplainRequests_parentModeFiltersThem() = runTest {
        val kid = kid()
        RoomLessonRepository(db, filesDir, clock).requestExplain(kid.id, "rs1", "i1", at("08:00:00Z"))

        val open = repo.open().single()

        assertEquals(HelpReason.REVIEW_EXPLAIN, open.reason)
        assertEquals("i1", open.reviewItemId)
    }

    @Test
    fun markSeen_hidesResolvedRequests_butNotOpenOnes() = runTest {
        val kid = kid()
        val resolved = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:00:00Z"))
        val open = repo.create(kid.id, null, null, HelpReason.KID_ASKED, at("08:01:00Z"))
        repo.resolve(resolved.id, "", at("09:00:00Z"))

        repo.markSeen(emptyList())
        assertEquals(listOf(resolved.id), repo.unseenResolved(kid.id).map { it.request.id })

        repo.markSeen(listOf(resolved.id, open.id, "missing"))

        assertTrue(repo.get(resolved.id)!!.seenByKid)
        assertTrue(repo.unseenResolved(kid.id).isEmpty())
        // An OPEN request is not marked: its answer must still show after the parent resolves it.
        assertFalse(repo.get(open.id)!!.seenByKid)
        repo.resolve(open.id, "", at("09:30:00Z"))
        assertEquals(listOf(open.id), repo.unseenResolved(kid.id).map { it.request.id })
    }

    private fun at(time: String): Instant = Instant.parse("2026-11-11T$time")

    private suspend fun kids(): Pair<KidProfile, KidProfile> {
        check.ensureSampleProfiles()
        val (kid2, kid4) = check.profiles()
        return kid2 to kid4
    }

    private suspend fun kid(): KidProfile = kids().first

    private suspend fun savePhoto(sessionId: String, kind: PhotoKind, name: String): File {
        val source = File(tmp.root, "$name.jpg").apply { writeBytes(name.toByteArray()) }
        return (check.savePhoto(sessionId, kind, source) as AppResult.Ok).value
    }

    private val readResult = ReadResult(
        imageQuality = ImageQuality.CLEAR,
        passageText = "",
        questions = listOf(
            ReadQuestion(
                label = "Bài 1a",
                type = QuestionType.ARITHMETIC,
                taskText = "Tính:",
                answerLines = listOf("27 + 18 = 35"),
                math = MathItem("27", "+", "18", "35", MathBlank.RESULT),
                unsure = listOf("35"),
            ),
            ReadQuestion(
                label = "Bài 2",
                type = QuestionType.WORD_PROBLEM,
                taskText = "Lan có 5 quả cam. Mẹ cho thêm 3 quả. Lan có tất cả bao nhiêu quả?",
                answerLines = listOf("Lan có tất cả 8 quả cam."),
                math = MathItem("", "", "", "", MathBlank.NONE),
                unsure = emptyList(),
            ),
        ),
    )
}
