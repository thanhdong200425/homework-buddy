package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.common.RecordingErrorReporter
import com.dong.homeworkbuddy.core.remote.FakeBackend
import com.dong.homeworkbuddy.core.remote.FakePhotoUploads
import com.dong.homeworkbuddy.core.remote.OkHttpBackend
import com.dong.homeworkbuddy.core.time.AppClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class HomeworkAiTest {
    private val backend = FakeBackend()
    private val uploads = FakePhotoUploads()
    private val logger = InMemoryAiCallLogger()
    private val reporter = RecordingErrorReporter()
    private val start = Instant.parse("2026-11-12T03:00:00Z")

    /** Each now() is 2 s after the one before, so a failed call has a measured duration. */
    private val clock = object : AppClock {
        private var calls = 0L

        override fun now(): Instant = start.plusSeconds(2 * calls++)
    }
    private val taskIds = ArrayDeque(listOf(TASK_1, TASK_2))
    private val ai = HomeworkAi(backend, uploads, logger, reporter, clock, newTaskId = { taskIds.removeFirst() })

    private val readJson = """
        {"imageQuality":"CLEAR","passageText":"","questions":[
          {"label":"Bài 1a","type":"ARITHMETIC","taskText":"27 + 18 = ?","answerLines":["27 + 18 = 35"],
           "math":{"left":"27","op":"+","right":"18","result":"35","blank":"RESULT"},"unsure":[]}]}
    """.trimIndent()

    private val gradeJson =
        """{"verdict":"INCORRECT","messageForKid":"Em xem lại nhé.","hints":["a","b","c"],"cannotGradeReason":""}"""

    private val extractJson = """
        {"imageQuality":"CLEAR","subject":"TIENG_VIET","title":"Bài 1: Cây bàng",
         "sourceText":"Mùa thu, lá bàng chuyển sang màu đỏ.","items":[
          {"question":"Mùa thu lá bàng màu gì?","answer":"Màu đỏ.","hint":"Đoạn nói về mùa thu.",
           "criteria":"Nói được màu đỏ.","sourceQuote":"Mùa thu, lá bàng chuyển sang màu đỏ.","origin":"BOOK",
           "id":"3f1c2a9e-0b5d-4c1e-9a77-1d2e3f4a5b6c"}]}
    """.trimIndent()

    private fun reviewInput() = ReviewGradeInput(
        grade = 2,
        subject = Subject.TU_NHIEN_XA_HOI,
        lessonTitle = "Bài 3: Cây xanh",
        lessonText = "Cây xanh cho bóng mát. Cây cần nước, ánh sáng và không khí.",
        question = "Cây cần gì để sống?",
        expectedAnswer = "Nước, ánh sáng và không khí.",
        criteria = "Có nước và ánh sáng.",
        sourceQuote = "Cây cần nước, ánh sáng và không khí.",
        answer = "cay can nuoc va anh sang",
        similar = false,
    )

    // ---------- Photos first, then the task ----------

    @Test
    fun readUploadsOnlyMissingPhotosThenCallsTheTask() = runTest {
        uploads.uploaded += "a1"
        backend.enqueue(readJson)

        val result = ai.read(
            taskImages = listOf(testImage("t1")),
            answerImages = listOf(testImage("a1"), testImage("a2", byteArrayOf(9, 9))),
            grade = 2,
        )

        assertEquals("35", (result as AppResult.Ok).value.questions.single().math.result)
        assertEquals(listOf("put:t1", "put:a2", "ai:${AiPaths.READ}"), backend.events)
        assertTrue(backend.photos.getValue("a2").contentEquals(byteArrayOf(9, 9)))
        assertEquals(listOf("t1", "a2"), uploads.marked)
        val request = backend.requests.single()
        assertEquals(AiCallKind.READ, request.kind)
        assertEquals(setOf("taskId", "taskPhotoIds", "answerPhotoIds", "grade"), request.body.keys)
        assertEquals(TASK_1, request.taskId)
        assertEquals(JsonArray(listOf(JsonPrimitive("t1"))), request.body["taskPhotoIds"])
        assertEquals(JsonArray(listOf(JsonPrimitive("a1"), JsonPrimitive("a2"))), request.body["answerPhotoIds"])
        assertEquals(JsonPrimitive(2), request.body["grade"])
    }

    @Test
    fun allPhotosAlreadyUploadedMeansNoUpload() = runTest {
        uploads.uploaded += listOf("p1", "p2")
        backend.enqueue(extractJson)

        ai.extractLesson("l1", listOf(testImage("p1"), testImage("p2")), grade = 4)

        assertEquals(listOf("ai:${AiPaths.EXTRACT_LESSON}"), backend.events)
    }

    @Test
    fun samePhotoTwiceIsUploadedOnce() = runTest {
        backend.enqueue(readJson)

        ai.read(taskImages = listOf(testImage("p1")), answerImages = listOf(testImage("p1")), grade = 2)

        assertEquals(listOf("put:p1", "ai:${AiPaths.READ}"), backend.events)
        assertEquals(listOf("p1", "p1"), backend.requests.single().photoIds)
    }

    @Test
    fun uploadErrorStopsBeforeTheTask() = runTest {
        backend.putErrors += AppError.Network

        val result = ai.read(emptyList(), listOf(testImage("p1")), grade = 2)

        assertEquals(AppResult.Error(AppError.Network), result)
        assertTrue(backend.requests.isEmpty())
        assertTrue(uploads.marked.isEmpty())
        val record = logger.records.single()
        assertFalse(record.ok)
        assertEquals("Network", record.errorKind)
        assertEquals(0L, record.inputTokens)
        assertEquals(
            listOf(RecordingErrorReporter.Event(AppEventKind.NETWORK, "READ upload Network", null)),
            reporter.events,
        )
    }

    @Test
    fun brokenPhotoUploadsTableUploadsAgainAndGoesOn() = runTest {
        uploads.error = IllegalStateException("database is closed")
        backend.enqueue(readJson)

        val result = ai.read(emptyList(), listOf(testImage("p1")), grade = 2)

        assertTrue(result is AppResult.Ok)
        assertEquals(listOf("put:p1", "ai:${AiPaths.READ}"), backend.events)
    }

    @Test
    fun photoMissingUploadsAgainOnceWithTheSameTaskId() = runTest {
        // photo_uploads says "uploaded", but R2 deleted the photo (90-day lifecycle).
        uploads.uploaded += "p1"
        backend.enqueue(AppError.Rejected(HomeworkAi.PHOTO_MISSING, """{"code":"PHOTO_MISSING","message":"x"}"""))
        backend.enqueue(readJson)

        val result = ai.read(emptyList(), listOf(testImage("p1")), grade = 2)

        assertTrue(result is AppResult.Ok)
        assertEquals(listOf("ai:${AiPaths.READ}", "put:p1", "ai:${AiPaths.READ}"), backend.events)
        assertEquals(listOf(TASK_1, TASK_1), backend.requests.map { it.taskId })
        assertTrue(reporter.events.isEmpty())
    }

    @Test
    fun photoMissingTwiceGivesTheError() = runTest {
        val missing = AppError.Rejected(HomeworkAi.PHOTO_MISSING, "{}")
        backend.enqueue(missing)
        backend.enqueue(missing)

        val result = ai.read(emptyList(), listOf(testImage("p1")), grade = 2)

        assertEquals(AppResult.Error(missing), result)
        assertEquals(listOf("put:p1", "ai:${AiPaths.READ}", "put:p1", "ai:${AiPaths.READ}"), backend.events)
        assertEquals("READ Rejected PHOTO_MISSING", reporter.events.single().detail)
    }

    // ---------- taskId ----------

    @Test
    fun taskRunningWaitsAndReusesTheTaskId() = runTest {
        val running = AppError.Rejected(HomeworkAi.TASK_RUNNING, """{"code":"TASK_RUNNING","message":"x"}""")
        backend.enqueue(running)
        backend.enqueue(running)
        backend.enqueue(gradeJson)

        val result = ai.grade(4, QuestionType.WORD_PROBLEM, "Có 5 quả...", "", "5 + 3 = 9 quả")

        assertEquals(Verdict.INCORRECT, (result as AppResult.Ok).value.verdict)
        assertEquals(listOf(TASK_1, TASK_1, TASK_1), backend.requests.map { it.taskId })
        assertEquals(2 * HomeworkAi.TASK_RUNNING_WAIT_MS, currentTime)
        // One logical call: one log record, no error event.
        assertTrue(logger.records.single().ok)
        assertTrue(reporter.events.isEmpty())
    }

    @Test
    fun taskRunningGivesUpAfterTwelveRetries() = runTest {
        val running = AppError.Rejected(HomeworkAi.TASK_RUNNING, "{}")
        repeat(HomeworkAi.MAX_TASK_RUNNING_RETRIES + 1) { backend.enqueue(running) }

        val result = ai.grade(4, QuestionType.WORD_PROBLEM, "Có 5 quả...", "", "8 quả")

        assertEquals(AppResult.Error(running), result)
        assertEquals(13, backend.requests.size)
        assertEquals(setOf(TASK_1), backend.requests.map { it.taskId }.toSet())
        assertEquals(12 * HomeworkAi.TASK_RUNNING_WAIT_MS, currentTime)
        assertEquals("GRADE Rejected TASK_RUNNING", reporter.events.single().detail)
    }

    @Test
    fun eachCallHasItsOwnTaskId() = runTest {
        backend.enqueue(gradeJson)
        backend.enqueue(gradeJson)

        ai.grade(4, QuestionType.READING, "", "", "a")
        ai.grade(4, QuestionType.READING, "", "", "a")

        assertEquals(listOf(TASK_1, TASK_2), backend.requests.map { it.taskId })
    }

    @Test
    fun defaultTaskIdIsANewUuidEachTime() = runTest {
        val real = HomeworkAi(backend, uploads, logger, reporter, clock)
        backend.enqueue(gradeJson)
        backend.enqueue(gradeJson)

        real.grade(4, QuestionType.READING, "", "", "a")
        real.grade(4, QuestionType.READING, "", "", "a")

        val ids = backend.requests.map { it.taskId }
        ids.forEach { assertEquals(it, UUID.fromString(it).toString()) }
        assertNotEquals(ids[0], ids[1])
    }

    // ---------- Request bodies (same fields as server/src/shared/api.ts) ----------

    @Test
    fun readSingleSendsOnePhotoAndTheQuestion() = runTest {
        backend.enqueue(readJson)

        ai.readSingle(testImage("fix1"), "Bài 2", QuestionType.FILL_BLANK, "35 + __ = 50", grade = 2)

        val request = backend.requests.single()
        assertEquals(AiCallKind.READ_SINGLE, request.kind)
        assertEquals(setOf("taskId", "photoId", "label", "type", "taskText", "grade"), request.body.keys)
        assertEquals("fix1", request.string("photoId"))
        assertEquals("Bài 2", request.string("label"))
        assertEquals("FILL_BLANK", request.string("type"))
        assertEquals("35 + __ = 50", request.string("taskText"))
        assertEquals(listOf("put:fix1", "ai:${AiPaths.READ_SINGLE}"), backend.events)
    }

    @Test
    fun gradeSendsNoPhotoAndEveryField() = runTest {
        backend.enqueue(gradeJson)

        ai.grade(4, QuestionType.READING, "Vì sao Lan vui?", "Lan được điểm 10.", "Vì Lan được điểm 10")

        val request = backend.requests.single()
        assertEquals(AiCallKind.GRADE, request.kind)
        assertEquals(setOf("taskId", "grade", "type", "taskText", "passageText", "answer"), request.body.keys)
        assertEquals("Vì sao Lan vui?", request.string("taskText"))
        assertEquals("Lan được điểm 10.", request.string("passageText"))
        assertEquals("Vì Lan được điểm 10", request.string("answer"))
        assertEquals(0, request.imageCount)
        assertEquals(listOf("ai:${AiPaths.GRADE}"), backend.events)
    }

    @Test
    fun extractLessonSendsLessonIdAndPagesInOrderAndKeepsServerIds() = runTest {
        backend.enqueue(extractJson)

        val result = ai.extractLesson("lesson-7", listOf(testImage("p1"), testImage("p2"), testImage("p3")), grade = 4)

        val lesson = (result as AppResult.Ok).value
        assertEquals("Bài 1: Cây bàng", lesson.title)
        assertEquals("3f1c2a9e-0b5d-4c1e-9a77-1d2e3f4a5b6c", lesson.items.single().id)
        val request = backend.requests.single()
        assertEquals(AiCallKind.EXTRACT_LESSON, request.kind)
        assertEquals(setOf("taskId", "lessonId", "photoIds", "grade"), request.body.keys)
        assertEquals("lesson-7", request.string("lessonId"))
        assertEquals(listOf("p1", "p2", "p3"), request.photoIds)
        assertEquals(JsonPrimitive(4), request.body["grade"])
    }

    @Test
    fun gradeReviewSendsEveryField() = runTest {
        backend.enqueue(
            """{"verdict":"CANNOT_GRADE","messageForKid":"Mình chưa chấm.","cannotGradeReason":"AN TOÀN: x"}""",
        )

        val result = ai.gradeReview(reviewInput())

        assertEquals("AN TOÀN: x", (result as AppResult.Ok).value.cannotGradeReason)
        val request = backend.requests.single()
        assertEquals(AiCallKind.GRADE_REVIEW, request.kind)
        val expected = mapOf(
            "grade" to "2",
            "subject" to "TU_NHIEN_XA_HOI",
            "lessonTitle" to "Bài 3: Cây xanh",
            "lessonText" to "Cây xanh cho bóng mát. Cây cần nước, ánh sáng và không khí.",
            "question" to "Cây cần gì để sống?",
            "expectedAnswer" to "Nước, ánh sáng và không khí.",
            "criteria" to "Có nước và ánh sáng.",
            "sourceQuote" to "Cây cần nước, ánh sáng và không khí.",
            "answer" to "cay can nuoc va anh sang",
            // Always sent, also false (AiRequests.kt: every field is in the JSON).
            "similar" to "false",
        )
        assertEquals(expected.keys + "taskId", request.body.keys)
        expected.forEach { (key, value) -> assertEquals(key, value, request.string(key)) }
        assertEquals(JsonPrimitive(false), request.body["similar"])
    }

    @Test
    fun gradeReviewOfASimilarItemSendsSimilarTrue() = runTest {
        backend.enqueue("""{"verdict":"CORRECT","messageForKid":"Đúng rồi!","cannotGradeReason":""}""")

        ai.gradeReview(reviewInput().copy(similar = true))

        assertEquals(JsonPrimitive(true), backend.requests.single().body["similar"])
    }

    @Test
    fun gradeReviewOfAnEnglishAnswerSendsTheAnswerSource() = runTest {
        backend.enqueue("""{"verdict":"INCORRECT","messageForKid":"Gần đúng rồi.","cannotGradeReason":""}""")

        ai.gradeReview(reviewInput().copy(subject = Subject.TIENG_ANH, answerSource = GradeAnswerSource.TYPED))

        val body = backend.requests.single().body
        assertEquals(JsonPrimitive("TYPED"), body["answerSource"])
        assertEquals(JsonPrimitive("TIENG_ANH"), body["subject"])
    }

    // ---------- AI log ----------

    @Test
    fun successIsLoggedWithTheServerUsage() = runTest {
        backend.usage =
            backend.usage.copy(inputTokens = 4_321, outputTokens = 210, costMicroUsd = 537, durationMs = 9_000)
        backend.enqueue(gradeJson)

        ai.grade(4, QuestionType.READING, "", "", "a")

        val record = logger.records.single()
        assertEquals(AiCallKind.GRADE, record.kind)
        assertEquals(FakeBackend.MODEL, record.model)
        assertEquals(4_321L, record.inputTokens)
        assertEquals(210L, record.outputTokens)
        assertEquals(537L, record.costMicroUsd)
        assertEquals(9_000L, record.durationMs)
        assertEquals(start, record.at)
        assertTrue(record.ok)
        assertNull(record.errorKind)
        assertTrue(record.responseText!!.contains("\"verdict\":\"INCORRECT\""))
    }

    @Test
    fun errorIsLoggedWithZeroTokens() = runTest {
        backend.enqueue(AppError.ServerBusy)

        val result = ai.gradeReview(reviewInput())

        assertEquals(AppResult.Error(AppError.ServerBusy), result)
        val record = logger.records.single()
        assertEquals(AiCallKind.GRADE_REVIEW, record.kind)
        assertFalse(record.ok)
        assertEquals("ServerBusy", record.errorKind)
        assertEquals("", record.model)
        assertEquals(0L, record.inputTokens)
        assertEquals(0L, record.outputTokens)
        assertEquals(0L, record.costMicroUsd)
        assertEquals(Duration.ofSeconds(2).toMillis(), record.durationMs)
        assertNull(record.responseText)
        // A "try later" from the server is in its own ai_calls table: no app event.
        assertTrue(reporter.events.isEmpty())
    }

    @Test
    fun rejectedIsLoggedWithTheCodeOnly() = runTest {
        backend.enqueue(
            AppError.Rejected("INVALID_BODY", """{"code":"INVALID_BODY","message":"taskId: Invalid UUID"}"""),
        )

        ai.grade(4, QuestionType.READING, "", "", "a")

        val record = logger.records.single()
        assertEquals("Rejected", record.errorKind)
        assertEquals("INVALID_BODY", record.errorDetail)
    }

    // ---------- ErrorReporter ----------

    @Test
    fun clientErrorsAreRecordedWithClassNamesOnly() = runTest {
        backend.enqueue(AppError.BadResponse("decode SerializationException"))
        backend.enqueue(AppError.Network)

        ai.extractLesson("l1", listOf(testImage("p1")), grade = 2)
        ai.gradeReview(reviewInput())

        assertEquals(
            listOf(
                RecordingErrorReporter.Event(AppEventKind.AI_CLIENT, "EXTRACT_LESSON BadResponse", null),
                RecordingErrorReporter.Event(AppEventKind.NETWORK, "GRADE_REVIEW Network", null),
            ),
            reporter.events,
        )
    }

    @Test
    fun eventKindTable() {
        assertEquals(AppEventKind.NETWORK, HomeworkAi.eventKindFor(AppError.Network))
        for (error in listOf(
            AppError.MissingConfig,
            AppError.BadResponse("x"),
            AppError.Unexpected("HTTP 418"),
            AppError.Rejected("INVALID_BODY", "{}"),
        )) {
            assertEquals(error.toString(), AppEventKind.AI_CLIENT, HomeworkAi.eventKindFor(error))
        }
        for (error in listOf(AppError.Refused, AppError.Truncated, AppError.RateLimited, AppError.ServerBusy)) {
            assertNull(error.toString(), HomeworkAi.eventKindFor(error))
        }
    }

    @Test
    fun brokenLoggerAndReporterDoNotHideTheResult() = runTest {
        val broken = HomeworkAi(
            backend = backend,
            uploads = uploads,
            logger = AiCallLogger { throw IllegalStateException("disk full") },
            reporter = RecordingErrorReporter().apply { error = IllegalStateException("disk full") },
            clock = clock,
        )
        backend.enqueue(gradeJson)
        backend.enqueue(AppError.Network)

        assertTrue(broken.grade(4, QuestionType.READING, "", "", "a") is AppResult.Ok)
        assertEquals(AppResult.Error(AppError.Network), broken.grade(4, QuestionType.READING, "", "", "a"))
    }

    @Test
    fun noDeviceTokenGivesMissingConfigWithoutNetwork() = runTest {
        // A real OkHttpBackend with an empty token: it answers MissingConfig before any request.
        val offline = HomeworkAi(
            backend = OkHttpBackend(OkHttpClient(), baseUrl = "https://example.invalid", deviceToken = ""),
            uploads = uploads,
            logger = logger,
            reporter = reporter,
            clock = clock,
        )

        assertEquals(AppResult.Error(AppError.MissingConfig), offline.read(emptyList(), listOf(testImage()), grade = 2))
        assertEquals(AppResult.Error(AppError.MissingConfig), offline.gradeReview(reviewInput()))
        assertEquals(
            listOf("READ upload MissingConfig", "GRADE_REVIEW MissingConfig"),
            reporter.events.map { it.detail },
        )
    }

    private companion object {
        const val TASK_1 = "11111111-1111-4111-8111-111111111111"
        const val TASK_2 = "22222222-2222-4222-8222-222222222222"
    }
}
