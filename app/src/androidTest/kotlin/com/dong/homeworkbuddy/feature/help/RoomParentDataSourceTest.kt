package com.dong.homeworkbuddy.feature.help

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReadQuestion
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.RoomAiCallLogger
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.check.RoomCheckRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class RoomParentDataSourceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private val clock = FixedAppClock(Instant.parse("2026-11-11T08:00:00Z"))
    private lateinit var check: RoomCheckRepository
    private lateinit var logger: RoomAiCallLogger
    private lateinit var source: RoomParentDataSource

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        check = RoomCheckRepository(db, tmp.newFolder("files"), Json { ignoreUnknownKeys = true }, clock = clock)
        logger = RoomAiCallLogger(db.aiCallLogDao())
        source = RoomParentDataSource(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun stats_emptyDatabase_isAllZero() = runTest {
        assertEquals(ParentStats(0, 0, 0, 0), source.stats(Instant.parse("2026-11-11T08:00:00Z")))
    }

    @Test
    fun stats_monthStartsAtMidnightVietnamTime() = runTest {
        // Vietnam is UTC+7. November 1 00:00 in Vietnam = October 31 17:00 UTC.
        logCall("2026-10-31T16:59:59.999Z", cost = 1) // October 31, 23:59 in Vietnam: last month
        logCall("2026-10-31T17:00:00Z", cost = 10) // November 1, 00:00 in Vietnam
        logCall("2026-10-31T17:30:00Z", cost = 100) // November 1, 00:30 in Vietnam
        logCall("2026-11-11T08:00:00Z", cost = 1_000) // exactly now: counted
        logCall("2026-11-11T08:00:00.001Z", cost = 10_000) // after now: not counted

        val stats = source.stats(Instant.parse("2026-11-11T08:00:00Z"))

        assertEquals(1_110L, stats.costThisMonthMicroUsd)
        assertEquals(3, stats.aiCallsThisMonth)
    }

    @Test
    fun stats_onTheFirstDayInVietnam_isStillTheUtcDayBefore() = runTest {
        logCall("2026-10-31T16:00:00Z", cost = 5) // October 31, 23:00 in Vietnam
        logCall("2026-10-31T17:10:00Z", cost = 7) // November 1, 00:10 in Vietnam

        // November 1, 00:30 in Vietnam. In UTC it is still October 31, but the month is November.
        val stats = source.stats(Instant.parse("2026-10-31T17:30:00Z"))

        assertEquals(7L, stats.costThisMonthMicroUsd)
        assertEquals(1, stats.aiCallsThisMonth)
    }

    @Test
    fun stats_confirmedQuestionsOfSessionsStartedInTheLast30Days() = runTest {
        val now = Instant.parse("2026-11-11T08:00:00Z")
        // 30 days before now. This window also has days of October: it does not use the month.
        val windowStart = Instant.parse("2026-10-12T08:00:00Z")

        // Too old by 1 ms: not counted.
        sessionWithQuestions(windowStart.minusMillis(1), confirmed = 2, fixedByKid = 1)
        // On the first instant of the window: counted.
        sessionWithQuestions(windowStart, confirmed = 1, fixedByKid = 1)
        // Inside, with one question that is not confirmed yet: only the confirmed ones count.
        sessionWithQuestions(Instant.parse("2026-11-10T01:00:00Z"), confirmed = 2, fixedByKid = 0, unconfirmed = 1)
        // Started after now: not counted.
        sessionWithQuestions(now.plusMillis(1), confirmed = 3, fixedByKid = 3)

        val stats = source.stats(now)

        assertEquals(3, stats.confirmedQuestions30d)
        assertEquals(1, stats.readFixedByKid30d)
    }

    @Test
    fun latestAiCalls_newestFirst_withEveryField() = runTest {
        val old = record("2026-11-11T07:00:00Z", cost = 1)
        val newest = record("2026-11-11T09:00:00Z", cost = 3).copy(
            kind = AiCallKind.GRADE,
            ok = false,
            errorKind = "RateLimited",
            errorDetail = "HTTP 429",
            responseText = null,
        )
        val middle = record("2026-11-11T08:00:00Z", cost = 2)
        listOf(old, newest, middle).forEach { logger.log(it) }

        assertEquals(listOf(newest, middle, old), source.latestAiCalls(10))
        assertEquals(listOf(newest, middle), source.latestAiCalls(2))
        assertTrue(source.latestAiCalls(0).isEmpty())
        assertTrue(source.latestAiCalls(-1).isEmpty())
    }

    private suspend fun logCall(at: String, cost: Long) = logger.log(record(at, cost))

    private fun record(at: String, cost: Long) = AiCallRecord(
        kind = AiCallKind.READ,
        model = "claude-haiku-5-5",
        inputTokens = 1_000,
        outputTokens = 200,
        costMicroUsd = cost,
        ok = true,
        errorKind = null,
        errorDetail = null,
        at = Instant.parse(at),
        durationMs = 1_200,
        responseText = "{}",
    )

    /** One session started at [startedAt] with confirmed (some fixed by the child) and unconfirmed questions. */
    private suspend fun sessionWithQuestions(
        startedAt: Instant,
        confirmed: Int,
        fixedByKid: Int,
        unconfirmed: Int = 0,
    ) {
        check.ensureSampleProfiles()
        clock.instant = startedAt
        val session = check.startSession(check.profiles().first().id)
        val questions = check.saveReadResult(session.id, readResult(confirmed + unconfirmed))
        questions.take(confirmed).forEachIndexed { index, question ->
            check.updateQuestion(
                question.copy(
                    confirmedAnswer = question.readAnswer,
                    readFixedByKid = index < fixedByKid,
                    status = QuestionStatus.CONFIRMED,
                ),
            )
        }
    }

    private fun readResult(count: Int) = ReadResult(
        imageQuality = ImageQuality.CLEAR,
        passageText = "",
        questions = List(count) { index ->
            ReadQuestion(
                label = "Bài ${index + 1}",
                type = QuestionType.ARITHMETIC,
                taskText = "Tính:",
                answerLines = listOf("2 + $index = ${2 + index}"),
                math = MathItem("2", "+", "$index", "${2 + index}", MathBlank.RESULT),
                unsure = emptyList(),
            )
        },
    )
}
