package com.dong.homeworkbuddy.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.AiCallRecord
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class RoomAiCallLoggerTest {
    private lateinit var db: AppDatabase
    private lateinit var logger: RoomAiCallLogger

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        logger = RoomAiCallLogger(db.aiCallLogDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun log_savesEveryField() = runTest {
        val record = record(at = Instant.parse("2026-11-11T08:00:00.250Z"), cost = 1_234).copy(
            ok = false,
            errorKind = "RateLimited",
            errorDetail = "HTTP 429",
            responseText = """{"verdict":"CORRECT"}""",
        )

        logger.log(record)

        val row = db.aiCallLogDao().latest(10).single()
        assertEquals(AiCallKind.GRADE, row.kind)
        assertEquals("claude-haiku-5-5", row.model)
        assertEquals(100L, row.inputTokens)
        assertEquals(20L, row.outputTokens)
        assertEquals(1_234L, row.costMicroUsd)
        assertEquals(false, row.ok)
        assertEquals("RateLimited", row.errorKind)
        assertEquals("HTTP 429", row.errorDetail)
        assertEquals(record.at, row.at)
        assertEquals(850L, row.durationMs)
        assertEquals("""{"verdict":"CORRECT"}""", row.responseText)
    }

    @Test
    fun log_cutsALongResponseTo4000Chars() = runTest {
        logger.log(record(at = Instant.parse("2026-11-11T08:00:00Z"), cost = 1).copy(responseText = "a".repeat(5_000)))
        logger.log(record(at = Instant.parse("2026-11-11T08:01:00Z"), cost = 1).copy(responseText = null))

        val (noText, longText) = db.aiCallLogDao().latest(10)
        assertNull(noText.responseText)
        assertEquals("a".repeat(4_000), longText.responseText)
    }

    @Test
    fun costSince_sumsTheCallsFromThatInstant() = runTest {
        val t1 = Instant.parse("2026-11-10T08:00:00Z")
        val t2 = Instant.parse("2026-11-11T08:00:00Z")
        val t3 = Instant.parse("2026-11-12T08:00:00Z")
        logger.log(record(at = t1, cost = 100))
        logger.log(record(at = t2, cost = 20))
        logger.log(record(at = t3, cost = 3))

        assertEquals(123L, logger.costSince(t1.minusSeconds(1)))
        // The start instant is included.
        assertEquals(23L, logger.costSince(t2))
        assertEquals(3L, logger.costSince(t2.plusMillis(1)))
        assertEquals(0L, logger.costSince(t3.plusSeconds(1)))
    }

    @Test
    fun costSince_isZeroWhenThereAreNoCalls() = runTest {
        assertEquals(0L, logger.costSince(Instant.EPOCH))
    }

    private fun record(at: Instant, cost: Long) = AiCallRecord(
        kind = AiCallKind.GRADE,
        model = "claude-haiku-5-5",
        inputTokens = 100,
        outputTokens = 20,
        costMicroUsd = cost,
        ok = true,
        errorKind = null,
        errorDetail = null,
        at = at,
        durationMs = 850,
        responseText = "{}",
    )
}
