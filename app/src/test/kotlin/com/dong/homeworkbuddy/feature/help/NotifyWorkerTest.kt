package com.dong.homeworkbuddy.feature.help

import android.content.Context
import android.content.ContextWrapper
import androidx.work.ListenableWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.core.work.AppWorkerFactory
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.review.FakeLessonRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// The worker gets a context but never uses it. So a plain ContextWrapper is enough, and no Robolectric is needed.
class NotifyWorkerTest {
    private val now = Instant.parse("2026-11-11T09:30:00Z")
    private val context: Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }
    private var question: CheckQuestion? = question(type = QuestionType.ARITHMETIC, label = "Bài 2a")
    private val repo = FakeHelpRepository(questionOf = { question })
    private val sent = mutableListOf<String>()
    private var reply: AppResult<Unit> = AppResult.Ok(Unit)
    private val sender = TelegramSender { text ->
        sent += text
        reply
    }

    // The real app factory, so this test also checks how WorkManager creates the worker.
    private val factory = AppWorkerFactory(
        helpRepository = { repo },
        lessonRepository = { FakeLessonRepository() },
        telegram = { sender },
        clock = { FixedAppClock(now) },
    )

    private fun worker(helpId: String = "h1", runAttemptCount: Int = 0): NotifyWorker =
        TestListenableWorkerBuilder.from(context, NotifyWorker::class.java)
            .setWorkerFactory(factory)
            .setInputData(workDataOf(NotifyWorker.KEY_HELP_ID to helpId))
            .setRunAttemptCount(runAttemptCount)
            .build()

    private fun addRequest(
        questionId: String? = "q0",
        reason: HelpReason = HelpReason.CANNOT_GRADE,
        notify: NotifyResult? = null,
    ) = repo.add(
        FakeHelpRepository.openRequest(id = "h1", questionId = questionId, reason = reason, notifyResult = notify),
    )

    @Test
    fun okMarksSentWithQuestionText() = runTest {
        addRequest()

        assertEquals(Result.success(), worker().doWork())

        assertEquals(listOf("🔔 Bé Na cần anh/chị xem 1 câu (Toán, Bài 2a). Mở tablet → Chế độ anh/chị."), sent)
        assertEquals(listOf(FakeHelpRepository.Notified("h1", NotifyResult.SENT, now)), repo.notified)
    }

    @Test
    fun subjectFollowsQuestionType() = runTest {
        addRequest()
        question = question(type = QuestionType.READING, label = "Câu 3")

        worker().doWork()

        assertEquals("🔔 Bé Na cần anh/chị xem 1 câu (Tiếng Việt, Câu 3). Mở tablet → Chế độ anh/chị.", sent.single())
        assertEquals("Toán", subjectName(QuestionType.WORD_PROBLEM))
        assertEquals("Toán", subjectName(QuestionType.COMPARE))
        assertEquals("Toán", subjectName(QuestionType.FILL_BLANK))
        assertEquals("Bài tập", subjectName(QuestionType.OTHER))
    }

    @Test
    fun pageRequestTextNamesTheReason() = runTest {
        addRequest(questionId = null, reason = HelpReason.UNREADABLE)
        question = null

        assertEquals(Result.success(), worker().doWork())

        assertEquals(
            "🔔 Bé Na cần anh/chị xem bài (mình chưa đọc được ảnh). Mở tablet → Chế độ anh/chị.",
            sent.single(),
        )
        assertEquals(NotifyResult.SENT, repo.request("h1").notifyResult)
    }

    @Test
    fun pageTextForEachReasonIsShortAndHasNoPhoto() {
        val texts = HelpReason.entries.map { pageHelpMessage("Na", it) }

        assertEquals(HelpReason.entries.size, texts.toSet().size)
        texts.forEach { assertTrue(it, it.startsWith("🔔 Bé Na cần anh/chị xem bài (") && it.length < 120) }
    }

    @Test
    fun sampleNicknameIsNotDoubled() {
        assertEquals(
            "🔔 Bé lớp 2 cần anh/chị xem 1 câu (Toán, Bài 1a). Mở tablet → Chế độ anh/chị.",
            helpMessage("Bé lớp 2", "Toán", "Bài 1a"),
        )
    }

    @Test
    fun resolvedRequestSendsNothing() = runTest {
        repo.add(FakeHelpRepository.openRequest(id = "h1", questionId = "q0").copy(status = HelpStatus.RESOLVED))

        assertEquals(Result.success(), worker().doWork())

        assertTrue(sent.isEmpty())
        assertTrue(repo.notified.isEmpty())
    }

    @Test
    fun missingConfigMarksNoConfigWithoutRetry() = runTest {
        addRequest()
        reply = AppResult.Error(AppError.MissingConfig)

        assertEquals(Result.success(), worker().doWork())

        assertEquals(NotifyResult.NO_CONFIG, repo.notified.single().result)
    }

    @Test
    fun networkErrorRetriesAndSavesNothing() = runTest {
        addRequest()
        reply = AppResult.Error(AppError.Network)

        assertEquals(Result.retry(), worker(runAttemptCount = 0).doWork())

        assertTrue(repo.notified.isEmpty())
        assertNull(repo.request("h1").notifyResult)
    }

    @Test
    fun rateLimitedAndServerBusyRetryBeforeTheLastTry() = runTest {
        addRequest()

        reply = AppResult.Error(AppError.RateLimited)
        assertEquals(Result.retry(), worker(runAttemptCount = 1).doWork())
        reply = AppResult.Error(AppError.ServerBusy)
        assertEquals(Result.retry(), worker(runAttemptCount = 3).doWork())

        assertTrue(repo.notified.isEmpty())
    }

    @Test
    fun fifthTryMarksFailed() = runTest {
        addRequest()
        reply = AppResult.Error(AppError.Network)

        // runAttemptCount starts at 0, so 4 is the 5th try.
        assertEquals(Result.success(), worker(runAttemptCount = 4).doWork())

        assertEquals(NotifyResult.FAILED, repo.notified.single().result)
    }

    @Test
    fun otherErrorMarksFailedWithoutRetry() = runTest {
        addRequest()
        reply = AppResult.Error(AppError.Unexpected("telegram 400"))

        assertEquals(Result.success(), worker().doWork())

        assertEquals(NotifyResult.FAILED, repo.notified.single().result)
    }

    @Test
    fun alreadySentIsNotSentAgain() = runTest {
        addRequest(notify = NotifyResult.SENT)

        assertEquals(Result.success(), worker().doWork())

        assertTrue(sent.isEmpty())
        assertTrue(repo.notified.isEmpty())
    }

    @Test
    fun earlierFailureIsTriedAgain() = runTest {
        addRequest(notify = NotifyResult.FAILED)

        worker().doWork()

        assertEquals(1, sent.size)
        assertEquals(NotifyResult.SENT, repo.request("h1").notifyResult)
    }

    @Test
    fun requestNotFoundIsSuccessWithoutSend() = runTest {
        assertEquals(Result.success(), worker(helpId = "missing").doWork())

        assertTrue(sent.isEmpty())
    }

    @Test
    fun databaseErrorAfterSendDoesNotRetry() = runTest {
        addRequest()
        repo.markNotifiedError = IllegalStateException("database is locked")

        // A retry would send the same message again.
        assertEquals(Result.success(), worker().doWork())

        assertEquals(1, sent.size)
    }

    @Test
    fun databaseErrorBeforeSendRetriesThenStops() = runTest {
        addRequest()
        repo.getError = IllegalStateException("database is locked")

        assertEquals(Result.retry(), worker(runAttemptCount = 0).doWork())
        assertEquals(Result.failure(), worker(runAttemptCount = 4).doWork())

        assertTrue(sent.isEmpty())
    }

    @Test
    fun factoryReturnsNullForOtherWorkers() {
        // Catch real WorkerParameters from the builder, then ask the app factory for another class.
        var params: WorkerParameters? = null
        val catching = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker? {
                params = workerParameters
                return factory.createWorker(appContext, workerClassName, workerParameters)
            }
        }
        val worker = TestListenableWorkerBuilder.from(context, NotifyWorker::class.java)
            .setWorkerFactory(catching)
            .build()

        assertEquals(NotifyWorker::class.java, worker.javaClass)
        // null: WorkManager then falls back to its default factory.
        assertNull(factory.createWorker(context, "com.example.OtherWorker", params!!))
    }

    private fun question(type: QuestionType, label: String) = CheckQuestion(
        id = "q0",
        sessionId = "s1",
        index = 0,
        label = label,
        type = type,
        taskText = "Tính",
        passageText = "",
        readAnswer = "27 + 18 = 44",
        math = MathItem("27", "+", "18", "44", MathBlank.RESULT),
        unsure = emptyList(),
        confirmedAnswer = "27 + 18 = 44",
        confirmedMath = null,
        readFixedByKid = false,
        status = QuestionStatus.NEEDS_HELP,
        outcome = null,
        helpLevel = 0,
        hints = emptyList(),
        messageForKid = "",
        wrongAttempts = 0,
    )
}
