package com.dong.homeworkbuddy.core.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.Timeout
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Uses the real SDK client against MockWebServer. No real API key and no real network. */
class ClaudeClientTest {
    private lateinit var server: MockWebServer
    private lateinit var sdk: AnthropicClient
    private lateinit var logger: InMemoryAiCallLogger
    private lateinit var claude: ClaudeClient

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        // maxRetries = 0, so error tests get one response and finish fast.
        sdk = AnthropicOkHttpClient.builder()
            .apiKey(TEST_KEY)
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .timeout(Duration.ofSeconds(5))
            .build()
        logger = InMemoryAiCallLogger()
        claude = ClaudeClient(sdk, logger, clock = stepClock(START, Duration.ofMillis(1_500)))
    }

    @After
    fun tearDown() {
        sdk.close()
        server.shutdown()
    }

    @Test
    fun requestHasModelImagesTextAndOutputConfig() = runTest {
        server.enqueue(okResponse(messageJson(stopReason = "end_turn", text = GRADE_JSON)))

        callGrade(images = listOf(PreparedImage(IMAGE_1, 10, 20), PreparedImage(IMAGE_2, 30, 40)))

        val request = server.takeRequest()
        assertEquals("/v1/messages", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("claude-haiku-5-5", body.string("model"))
        assertEquals(1_024L, body["max_tokens"]!!.jsonPrimitive.long)
        assertEquals(SYSTEM, body.string("system"))

        val message = body["messages"]!!.jsonArray.single().jsonObject
        assertEquals("user", message.string("role"))
        val content = message["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("image", "image", "text"), content.map { it.string("type") })
        val firstSource = content[0]["source"]!!.jsonObject
        assertEquals("base64", firstSource.string("type"))
        assertEquals("image/jpeg", firstSource.string("media_type"))
        assertEquals(IMAGE_1, firstSource.string("data"))
        assertEquals(IMAGE_2, content[1]["source"]!!.jsonObject.string("data"))
        assertEquals(USER_TEXT, content[2].string("text"))

        val outputConfig = body["output_config"]!!.jsonObject
        assertEquals("low", outputConfig.string("effort"))
        val format = outputConfig["format"]!!.jsonObject
        assertEquals("json_schema", format.string("type"))
        assertEquals(JsonSchemas.grade, format["schema"])

        for (key in listOf("temperature", "top_p", "top_k", "thinking")) {
            assertFalse("Request must not send $key", key in body)
        }
    }

    @Test
    fun thinkingThenTextReturnsDecodedValueAndLogsUsage() = runTest {
        server.enqueue(okResponse(messageJson(stopReason = "end_turn", text = GRADE_JSON)))

        val result = callGrade()

        assertEquals(AppResult.Ok(GradeResult(Verdict.CORRECT, "Giỏi lắm!", emptyList(), "")), result)
        val record = logger.records.single()
        assertEquals(
            AiCallRecord(
                kind = AiCallKind.GRADE,
                model = "claude-haiku-5-5",
                inputTokens = 2_000,
                outputTokens = 300,
                // 2,000 × $0.10/M + 300 × $0.50/M = 200 + 150 micro-USD.
                costMicroUsd = 350,
                ok = true,
                errorKind = null,
                errorDetail = null,
                at = START,
                durationMs = 1_500,
                responseText = GRADE_JSON,
            ),
            record,
        )
        // The log never holds the photos or the API key.
        assertFalse(record.toString().contains(IMAGE_1))
        assertFalse(record.toString().contains(TEST_KEY))
    }

    @Test
    fun refusalReturnsRefusedAndStillLogsTokens() = runTest {
        server.enqueue(okResponse(messageJson(stopReason = "refusal", text = "")))

        assertEquals(AppResult.Error(AppError.Refused), callGrade())
        val record = logger.records.single()
        assertFalse(record.ok)
        assertEquals("Refused", record.errorKind)
        assertEquals(2_000L, record.inputTokens)
        assertEquals(350L, record.costMicroUsd)
        assertNull(record.responseText)
    }

    @Test
    fun maxTokensReturnsTruncated() = runTest {
        server.enqueue(okResponse(messageJson(stopReason = "max_tokens", text = """{"verdict":"COR""")))

        assertEquals(AppResult.Error(AppError.Truncated), callGrade())
        assertEquals("Truncated", logger.records.single().errorKind)
        assertEquals("""{"verdict":"COR""", logger.records.single().responseText)
    }

    @Test
    fun invalidJsonReturnsBadResponse() = runTest {
        server.enqueue(okResponse(messageJson(stopReason = "end_turn", text = "not json")))

        val result = callGrade()

        assertTrue(result is AppResult.Error && result.error is AppError.BadResponse)
        assertEquals("BadResponse", logger.records.single().errorKind)
        assertEquals("not json", logger.records.single().responseText)
    }

    @Test
    fun http429ReturnsRateLimited() = runTest {
        server.enqueue(errorResponse(429, "rate_limit_error"))

        assertEquals(AppResult.Error(AppError.RateLimited), callGrade())
        val record = logger.records.single()
        assertFalse(record.ok)
        assertEquals("RateLimited", record.errorKind)
        assertEquals(0L, record.inputTokens)
        assertEquals(0L, record.costMicroUsd)
        assertNull(record.responseText)
    }

    @Test
    fun http529OverloadedReturnsServerBusy() = runTest {
        server.enqueue(errorResponse(529, "overloaded_error"))

        assertEquals(AppResult.Error(AppError.ServerBusy), callGrade())
    }

    @Test
    fun http500ReturnsServerBusy() = runTest {
        server.enqueue(errorResponse(500, "api_error"))

        assertEquals(AppResult.Error(AppError.ServerBusy), callGrade())
    }

    @Test
    fun http400ReturnsUnexpectedWithStatusAndTypeOnly() = runTest {
        server.enqueue(errorResponse(400, "invalid_request_error"))

        val result = callGrade()

        // Only the status and the error type. No prompt text, no photo data.
        assertEquals(AppResult.Error(AppError.Unexpected("HTTP 400 invalid_request_error")), result)
        assertEquals("HTTP 400 invalid_request_error", logger.records.single().errorDetail)
    }

    @Test
    fun http401ReturnsUnexpected() = runTest {
        server.enqueue(errorResponse(401, "authentication_error"))

        assertEquals(AppResult.Error(AppError.Unexpected("HTTP 401 authentication_error")), callGrade())
    }

    @Test
    fun connectionDropReturnsNetwork() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        assertEquals(AppResult.Error(AppError.Network), callGrade())
        assertEquals("Network", logger.records.single().errorKind)
    }

    @Test
    fun factoryClientRetriesOnceThenSucceeds() = runTest {
        val appClient = createAnthropicClient(TEST_KEY, baseUrl = server.url("/").toString())
        try {
            // The app client retries once (short waits for the child), so 1 error + 1 success = 2 requests.
            server.enqueue(errorResponse(529, "overloaded_error").addHeader("retry-after-ms", "10"))
            server.enqueue(okResponse(messageJson(stopReason = "end_turn", text = GRADE_JSON)))

            val result = ClaudeClient(appClient, logger).structured(
                AiCallKind.TEST,
                SYSTEM,
                emptyList(),
                USER_TEXT,
                JsonSchemas.grade,
                AiEffort.LOW,
                1_024,
            ) { Json.decodeFromString<GradeResult>(it) }

            assertTrue(result is AppResult.Ok)
            assertEquals(2, server.requestCount)
            // One log record per structured() call, not per HTTP attempt.
            assertEquals(1, logger.records.size)
        } finally {
            appClient.close()
        }
    }

    @Test
    fun extractLessonGetsTheLongTimeoutAndOtherCallsDoNot() = runTest {
        // Client timeouts of 1 s. EXTRACT_LESSON gets 5 s per request. The server answers after 2 s.
        val shortClient = AnthropicOkHttpClient.builder()
            .apiKey(TEST_KEY)
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .timeout(Timeout.builder().read(Duration.ofSeconds(1)).request(Duration.ofSeconds(1)).build())
            .build()
        try {
            val longTimeouts = mapOf(AiCallKind.EXTRACT_LESSON to Duration.ofSeconds(5))
            val client = ClaudeClient(shortClient, logger, longTimeouts = longTimeouts)
            suspend fun call(kind: AiCallKind) = client.structured(
                kind,
                SYSTEM,
                emptyList(),
                USER_TEXT,
                JsonSchemas.grade,
                AiEffort.LOW,
                1_024,
            ) { Json.decodeFromString<GradeResult>(it) }
            fun slowAnswer() = okResponse(messageJson(stopReason = "end_turn", text = GRADE_JSON))
                .setHeadersDelay(2, TimeUnit.SECONDS)

            // The long call first. Why: after a timeout, OkHttp marks the server address as failed and the
            // next call to this test server can fail to connect. That is a test setup problem, not the app.
            server.enqueue(slowAnswer())
            assertTrue(call(AiCallKind.EXTRACT_LESSON) is AppResult.Ok)

            server.enqueue(slowAnswer())
            assertEquals(AppResult.Error(AppError.Network), call(AiCallKind.GRADE))
        } finally {
            shortClient.close()
        }
    }

    @Test
    fun appTimeoutsAreSixtySecondsAndTwoMinutesForLessons() {
        assertEquals(Duration.ofSeconds(60), ClaudeTimeouts.DEFAULT)
        assertEquals(mapOf(AiCallKind.EXTRACT_LESSON to Duration.ofSeconds(120)), ClaudeTimeouts.LONG_CALLS)
    }

    private suspend fun callGrade(images: List<PreparedImage> = listOf(PreparedImage(IMAGE_1, 10, 20))) =
        claude.structured(
            kind = AiCallKind.GRADE,
            system = SYSTEM,
            images = images,
            text = USER_TEXT,
            schema = JsonSchemas.grade,
            effort = AiEffort.LOW,
            maxTokens = 1_024,
        ) { Json.decodeFromString<GradeResult>(it) }

    private fun JsonObject.string(key: String): String = this[key]!!.jsonPrimitive.content

    private fun okResponse(body: String) = MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body)

    private fun errorResponse(code: Int, type: String) = MockResponse()
        .setResponseCode(code)
        .addHeader("Content-Type", "application/json")
        .setBody(
            buildJsonObject {
                put("type", "error")
                putJsonObject("error") {
                    put("type", type)
                    put("message", "test error")
                }
            }.toString(),
        )

    /** A Messages API response with a thinking block, then a text block. */
    private fun messageJson(stopReason: String, text: String): String = buildJsonObject {
        put("id", "msg_test")
        put("type", "message")
        put("role", "assistant")
        put("model", "claude-haiku-5-5")
        putJsonArray("content") {
            add(
                buildJsonObject {
                    put("type", "thinking")
                    put("thinking", "")
                    put("signature", "sig_test")
                },
            )
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", text)
                },
            )
        }
        put("stop_reason", stopReason)
        put("stop_sequence", null as String?)
        putJsonObject("usage") {
            put("input_tokens", 2_000)
            put("output_tokens", 300)
        }
    }.toString()

    private companion object {
        const val TEST_KEY = "test-key-not-real"
        const val SYSTEM = "SYSTEM PROMPT"
        const val USER_TEXT = "Grade this answer."
        const val IMAGE_1 = "aW1hZ2Utb25l"
        const val IMAGE_2 = "aW1hZ2UtdHdv"
        val START: Instant = Instant.parse("2026-11-11T03:00:00Z")
        val GRADE_JSON = buildJsonObject {
            put("verdict", "CORRECT")
            put("messageForKid", "Giỏi lắm!")
            putJsonArray("hints") {}
            put("cannotGradeReason", "")
        }.toString()

        /** Each call returns the next time, [step] later than the one before. */
        fun stepClock(start: Instant, step: Duration): () -> Instant {
            var next = start
            return { next.also { next = next.plus(step) } }
        }
    }
}
