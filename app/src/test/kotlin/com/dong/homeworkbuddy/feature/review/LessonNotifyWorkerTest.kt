package com.dong.homeworkbuddy.feature.review

import android.content.Context
import android.content.ContextWrapper
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.core.work.AppWorkerFactory
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.FakeHelpRepository
import com.dong.homeworkbuddy.feature.help.NotifyResult
import com.dong.homeworkbuddy.feature.help.TelegramSender
import com.dong.homeworkbuddy.feature.help.lessonReviewMessage
import com.dong.homeworkbuddy.feature.help.unreadLessonMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// Same setup as NotifyWorkerTest: the worker never uses its context, so no Robolectric is needed.
class LessonNotifyWorkerTest {
    private val now = Instant.parse("2026-11-11T09:30:00Z")
    private val context: Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }
    private val repo = FakeLessonRepository(profiles = listOf(KidProfile("kid-4", "Bé Bin", 4)))
    private val sent = mutableListOf<String>()
    private var reply: AppResult<Unit> = AppResult.Ok(Unit)
    private val sender = TelegramSender { text ->
        sent += text
        reply
    }

    // The real app factory, so this test also checks how WorkManager creates the worker.
    private val factory = AppWorkerFactory(
        helpRepository = { FakeHelpRepository() },
        lessonRepository = { repo },
        telegram = { sender },
        clock = { FixedAppClock(now) },
    )

    private fun worker(lessonId: String = "l1", runAttemptCount: Int = 0): LessonNotifyWorker =
        TestListenableWorkerBuilder.from(context, LessonNotifyWorker::class.java)
            .setWorkerFactory(factory)
            .setInputData(workDataOf(LessonNotifyWorker.KEY_LESSON_ID to lessonId))
            .setRunAttemptCount(runAttemptCount)
            .build()

    private fun addLesson(
        status: LessonStatus = LessonStatus.PENDING_REVIEW,
        extracted: Boolean = true,
        title: String = "Bài 5: Em có xinh tươi không?",
        notify: NotifyResult? = null,
    ) = repo.add(
        FakeLessonRepository.lesson(
            id = "l1",
            profileId = "kid-4",
            status = status,
            title = title,
            extracted = extracted,
            notifyResult = notify,
        ),
    )

    @Test
    fun extractedLessonSendsTitleWithNicknameOnly() = runTest {
        addLesson()

        assertEquals(Result.success(), worker().doWork())

        assertEquals(
            listOf("📚 Bé Bin vừa thêm bài \"Bài 5: Em có xinh tươi không?\". Mở tablet → Chế độ anh/chị để duyệt."),
            sent,
        )
        assertEquals(listOf(FakeLessonRepository.Notified("l1", NotifyResult.SENT, now)), repo.notified)
    }

    @Test
    fun unreadLessonSendsTheNoContentText() = runTest {
        addLesson(extracted = false, title = "")

        worker().doWork()

        assertEquals(
            "📚 Bé Bin vừa gửi ảnh một bài mới (mình chưa đọc được). Mở tablet → Chế độ anh/chị để xem.",
            sent.single(),
        )
    }

    @Test
    fun messageTextRules() {
        assertEquals(
            "📚 Bé Na vừa thêm một bài mới. Mở tablet → Chế độ anh/chị để duyệt.",
            lessonReviewMessage("Na", "   "),
        )
        // Spaces and line breaks in the printed title become one space, and a long title is cut.
        val long = lessonReviewMessage("Na", "Bài  1:\nCây " + "a".repeat(200))
        assertTrue(long, long.contains("\"Bài 1: Cây aaa"))
        assertTrue(long, long.length < 160)
        assertEquals(unreadLessonMessage("Bé lớp 2"), unreadLessonMessage("lớp 2"))
    }

    @Test
    fun lessonNotPendingAnyMoreSendsNothing() = runTest {
        for (status in listOf(LessonStatus.READY, LessonStatus.REJECTED, LessonStatus.DRAFT)) {
            addLesson(status = status)

            assertEquals(Result.success(), worker().doWork())
        }

        assertTrue(sent.isEmpty())
        assertTrue(repo.notified.isEmpty())
    }

    @Test
    fun alreadySentIsNotSentAgain() = runTest {
        addLesson(notify = NotifyResult.SENT)

        assertEquals(Result.success(), worker().doWork())

        assertTrue(sent.isEmpty())
    }

    @Test
    fun earlierFailureIsTriedAgain() = runTest {
        addLesson(notify = NotifyResult.FAILED)

        worker().doWork()

        assertEquals(1, sent.size)
        assertEquals(NotifyResult.SENT, repo.stored("l1")?.notifyResult)
    }

    @Test
    fun missingConfigMarksNoConfigWithoutRetry() = runTest {
        addLesson()
        reply = AppResult.Error(AppError.MissingConfig)

        assertEquals(Result.success(), worker().doWork())

        assertEquals(NotifyResult.NO_CONFIG, repo.notified.single().result)
    }

    @Test
    fun networkRateLimitAndServerErrorsRetryBeforeTheLastTry() = runTest {
        addLesson()

        reply = AppResult.Error(AppError.Network)
        assertEquals(Result.retry(), worker(runAttemptCount = 0).doWork())
        reply = AppResult.Error(AppError.RateLimited)
        assertEquals(Result.retry(), worker(runAttemptCount = 1).doWork())
        reply = AppResult.Error(AppError.ServerBusy)
        assertEquals(Result.retry(), worker(runAttemptCount = 3).doWork())

        assertTrue(repo.notified.isEmpty())
    }

    @Test
    fun fifthTryMarksFailed() = runTest {
        addLesson()
        reply = AppResult.Error(AppError.Network)

        // runAttemptCount starts at 0, so 4 is the 5th try.
        assertEquals(Result.success(), worker(runAttemptCount = 4).doWork())

        assertEquals(NotifyResult.FAILED, repo.notified.single().result)
    }

    @Test
    fun otherErrorMarksFailedWithoutRetry() = runTest {
        addLesson()
        reply = AppResult.Error(AppError.Unexpected("telegram 400"))

        assertEquals(Result.success(), worker().doWork())

        assertEquals(NotifyResult.FAILED, repo.notified.single().result)
    }

    @Test
    fun lessonNotFoundIsSuccessWithoutSend() = runTest {
        assertEquals(Result.success(), worker(lessonId = "missing").doWork())

        assertTrue(sent.isEmpty())
    }

    @Test
    fun missingProfileMarksFailed() = runTest {
        repo.profiles = emptyList()
        addLesson()

        assertEquals(Result.success(), worker().doWork())

        assertTrue(sent.isEmpty())
        assertEquals(NotifyResult.FAILED, repo.notified.single().result)
    }

    @Test
    fun databaseErrorAfterSendDoesNotRetry() = runTest {
        addLesson()
        repo.markNotifiedError = IllegalStateException("database is locked")

        // A retry would send the same message again.
        assertEquals(Result.success(), worker().doWork())

        assertEquals(1, sent.size)
    }

    @Test
    fun databaseErrorBeforeSendRetriesThenStops() = runTest {
        addLesson()
        repo.lessonError = IllegalStateException("database is locked")

        assertEquals(Result.retry(), worker(runAttemptCount = 0).doWork())
        assertEquals(Result.failure(), worker(runAttemptCount = 4).doWork())

        assertTrue(sent.isEmpty())
    }
}
