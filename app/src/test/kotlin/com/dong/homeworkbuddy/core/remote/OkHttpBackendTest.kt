package com.dong.homeworkbuddy.core.remote

import com.dong.homeworkbuddy.core.ai.GradeResult
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class OkHttpBackendTest {
    @Serializable
    data class Ping(val taskId: String, val note: String = "default")

    @Serializable
    data class Pong(val n: Int)

    private val server = MockWebServer().apply { start() }
    private val token = "tok_SECRET_123"

    // Short timeouts, so the timeout test is fast. The app uses OkHttpBackend.httpClient().
    private val http = OkHttpClient.Builder()
        .readTimeout(1, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private fun backend(token: String = this.token, baseUrl: String = server.url("/").toString()) =
        OkHttpBackend(http, baseUrl, token)

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun json(status: Int, body: String) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun aiGrade(backend: OkHttpBackend = backend()) =
        backend.postAi("/api/device/ai/grade", Ping("t1"), Ping.serializer(), GradeResult.serializer())

    private val gradeResult =
        """{"verdict":"CORRECT","messageForKid":"Đúng rồi!","hints":[],"cannotGradeReason":""}"""
    private val usage =
        """{"inputTokens":1200,"outputTokens":300,"costMicroUsd":270,"durationMs":4321,"model":"claude-haiku-5-5"}"""

    // ---------- Requests ----------

    @Test
    fun postSendsBearerTokenAndJsonWithContentLength() = runTest {
        server.enqueue(json(200, """{"n":7,"extra":"ignored"}"""))

        val result = backend().post("/api/device/decisions", Ping("t1"), Ping.serializer(), Pong.serializer())

        assertEquals(AppResult.Ok(Pong(7)), result)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/device/decisions", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        val body = request.body.readUtf8()
        assertEquals(body.toByteArray().size.toString(), request.getHeader("Content-Length"))
        // encodeDefaults: a field with a default value is still sent (zod needs every field).
        assertEquals("""{"taskId":"t1","note":"default"}""", body)
    }

    @Test
    fun putPhotoSendsJpegWithKnownContentLength() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        val jpeg = ByteArray(5_000) { (it % 251).toByte() }

        val result = backend().putPhoto("photo-1_A", jpeg)

        assertEquals(AppResult.Ok(Unit), result)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/device/photos/photo-1_A", request.path)
        assertEquals("image/jpeg", request.getHeader("Content-Type"))
        assertEquals("5000", request.getHeader("Content-Length"))
        assertEquals(null, request.getHeader("Transfer-Encoding"))
        assertArrayEquals(jpeg, request.body.readByteArray())
        assertEquals("Bearer $token", request.getHeader("Authorization"))
    }

    @Test
    fun putPhotoEncodesTheIdAsOnePathSegment() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        backend().putPhoto("../x", byteArrayOf(1))

        assertEquals("/api/device/photos/..%2Fx", server.takeRequest().path)
    }

    @Test
    fun getKeepsTheQuery() = runTest {
        server.enqueue(json(200, """{"n":1}"""))

        val result = backend().get("/api/device/sync/pull?after=42", Pong.serializer())

        assertEquals(AppResult.Ok(Pong(1)), result)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/device/sync/pull?after=42", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
    }

    // ---------- Missing config: no request at all ----------

    @Test
    fun emptyTokenIsMissingConfigWithoutARequest() = runTest {
        val noToken = backend(token = "  ")

        assertEquals(AppResult.Error(AppError.MissingConfig), noToken.putPhoto("p1", byteArrayOf(1)))
        assertEquals(
            AppResult.Error(AppError.MissingConfig),
            noToken.post("/api/device/decisions", Ping("t1"), Ping.serializer(), Pong.serializer()),
        )
        assertEquals(AppResult.Error(AppError.MissingConfig), noToken.get("/api/device/bootstrap", Pong.serializer()))
        assertEquals(AppResult.Error(AppError.MissingConfig), aiGrade(noToken))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun emptyOrBrokenBaseUrlIsMissingConfig() = runTest {
        assertEquals(AppResult.Error(AppError.MissingConfig), aiGrade(backend(baseUrl = "")))
        assertEquals(AppResult.Error(AppError.MissingConfig), aiGrade(backend(baseUrl = "not a url")))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun tokenWithLineBreakIsMissingConfig() = runTest {
        assertEquals(AppResult.Error(AppError.MissingConfig), aiGrade(backend(token = "abc\ndef")))
        assertEquals(0, server.requestCount)
    }

    // ---------- Error table (Backend KDoc) ----------

    @Test
    fun everyErrorCodeMapsToItsAppError() = runTest {
        fun body(code: String) = """{"code":"$code","message":"m"}"""
        val cases = listOf(
            Triple(401, body("UNAUTHENTICATED"), AppError.MissingConfig),
            Triple(401, body("DEVICE_REVOKED"), AppError.MissingConfig),
            Triple(429, body("AI_RATE_LIMITED"), AppError.RateLimited),
            Triple(429, body("BUDGET_EXCEEDED"), AppError.RateLimited),
            Triple(503, body("AI_BUSY"), AppError.ServerBusy),
            Triple(500, body("INTERNAL"), AppError.ServerBusy),
            Triple(422, body("AI_REFUSED"), AppError.Refused),
            // 502 + a code: the code wins, so these are not ServerBusy.
            Triple(502, body("AI_TRUNCATED"), AppError.Truncated),
            Triple(502, body("AI_BAD_RESPONSE"), AppError.BadResponse("AI_BAD_RESPONSE")),
            Triple(409, body("ALREADY_DECIDED"), AppError.Rejected("ALREADY_DECIDED", body("ALREADY_DECIDED"))),
            Triple(409, body("PHOTO_MISSING"), AppError.Rejected("PHOTO_MISSING", body("PHOTO_MISSING"))),
            Triple(409, body("TASK_RUNNING"), AppError.Rejected("TASK_RUNNING", body("TASK_RUNNING"))),
            Triple(400, body("INVALID_BODY"), AppError.Rejected("INVALID_BODY", body("INVALID_BODY"))),
            Triple(404, body("NOT_FOUND"), AppError.Rejected("NOT_FOUND", body("NOT_FOUND"))),
            Triple(403, body("FORBIDDEN"), AppError.Rejected("FORBIDDEN", body("FORBIDDEN"))),
            // No code (for example a Cloudflare page): the status decides.
            Triple(401, "", AppError.MissingConfig),
            Triple(429, "slow down", AppError.RateLimited),
            Triple(502, "<html>Bad gateway</html>", AppError.ServerBusy),
            Triple(418, "<html>teapot</html>", AppError.Unexpected("HTTP 418")),
            Triple(400, body("SOMETHING_NEW"), AppError.Unexpected("HTTP 400 code SOMETHING_NEW")),
        )
        for ((status, responseBody, expected) in cases) {
            server.enqueue(json(status, responseBody))
            server.enqueue(json(status, responseBody))
            server.enqueue(json(status, responseBody))
            val label = "$status $responseBody"
            assertEquals(label, AppResult.Error(expected), aiGrade())
            assertEquals(label, AppResult.Error(expected), backend().putPhoto("p1", byteArrayOf(1)))
            assertEquals(label, AppResult.Error(expected), backend().get("/api/device/bootstrap", Pong.serializer()))
        }
    }

    @Test
    fun rejectedKeepsTheRawBodyForExtraFields() = runTest {
        val body = """{"code":"ALREADY_DECIDED","message":"m","winner":{"seq":5}}"""
        server.enqueue(json(409, body))

        val result = backend().post("/api/device/decisions", Ping("d1"), Ping.serializer(), Pong.serializer())

        assertEquals(AppResult.Error(AppError.Rejected("ALREADY_DECIDED", body)), result)
    }

    @Test
    fun connectionErrorIsNetwork() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        assertEquals(AppResult.Error(AppError.Network), aiGrade())
    }

    @Test
    fun noServerIsNetwork() = runTest {
        // Nothing listens on port 1, so the connection is refused at once.
        assertEquals(AppResult.Error(AppError.Network), aiGrade(backend(baseUrl = "http://127.0.0.1:1/")))
    }

    @Test
    fun readTimeoutIsNetwork() = runTest {
        // No byte for 2 s, and the test client gives up after 1 s without a byte.
        server.enqueue(json(200, gradeResult).setHeadersDelay(2, TimeUnit.SECONDS))

        assertEquals(AppResult.Error(AppError.Network), aiGrade())
    }

    // ---------- AI answers ----------

    @Test
    fun aiAnswerWithLeadingKeepAliveSpacesDecodes() = runTest {
        server.enqueue(json(200, "   \n \n  {\"ok\":true,\"result\":$gradeResult,\"usage\":$usage}\n"))

        val result = aiGrade()

        val answer = (result as AppResult.Ok).value
        assertEquals(Verdict.CORRECT, answer.result.verdict)
        assertEquals("Đúng rồi!", answer.result.messageForKid)
        assertEquals(AiUsage(1200, 300, 270, 4321, "claude-haiku-5-5"), answer.usage)
        val request = server.takeRequest()
        assertEquals("/api/device/ai/grade", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
    }

    @Test
    fun aiAnswerSentSlowlyIsReadToTheEnd() = runTest {
        // Spaces come in small pieces with pauses shorter than the read timeout (like the 20 s keep-alive).
        val body = " ".repeat(40) + "{\"ok\":true,\"result\":$gradeResult,\"usage\":$usage}"
        server.enqueue(json(200, body).throttleBody(50, 100, TimeUnit.MILLISECONDS))

        assertTrue(aiGrade() is AppResult.Ok)
    }

    @Test
    fun okFalseEnvelopeUsesTheSameTable() = runTest {
        fun envelope(code: String) = "  {\"ok\":false,\"code\":\"$code\",\"message\":\"m\"}"
        val cases = mapOf(
            "AI_REFUSED" to AppError.Refused,
            "AI_TRUNCATED" to AppError.Truncated,
            "AI_BAD_RESPONSE" to AppError.BadResponse("AI_BAD_RESPONSE"),
            "AI_BUSY" to AppError.ServerBusy,
            "AI_RATE_LIMITED" to AppError.RateLimited,
            "BUDGET_EXCEEDED" to AppError.RateLimited,
            "INTERNAL" to AppError.ServerBusy,
            "PHOTO_MISSING" to AppError.Rejected("PHOTO_MISSING", envelope("PHOTO_MISSING").trim()),
        )
        for ((code, expected) in cases) {
            server.enqueue(json(200, envelope(code)))
            assertEquals(code, AppResult.Error(expected), aiGrade())
        }
    }

    @Test
    fun badAiAnswersAreBadResponse() = runTest {
        val bodies = listOf(
            "",
            "      ",
            "not json",
            "[1,2]",
            """{"result":$gradeResult,"usage":$usage}""",
            """{"ok":true,"usage":$usage}""",
            """{"ok":true,"result":$gradeResult}""",
            """{"ok":true,"result":{"verdict":"MAYBE"},"usage":$usage}""",
            """{"ok":true,"result":$gradeResult,"usage":$usage""",
        )
        for (body in bodies) {
            server.enqueue(json(200, body))
            val result = aiGrade()
            assertTrue("$body -> $result", (result as AppResult.Error).error is AppError.BadResponse)
        }
    }

    @Test
    fun badJsonFromPostAndGetIsBadResponse() = runTest {
        server.enqueue(json(200, "oops"))
        server.enqueue(json(200, """{"n":"seven"}"""))

        val post = backend().post("/api/device/decisions", Ping("t1"), Ping.serializer(), Pong.serializer())
        val get = backend().get("/api/device/bootstrap", Pong.serializer())

        assertTrue((post as AppResult.Error).error is AppError.BadResponse)
        assertTrue((get as AppResult.Error).error is AppError.BadResponse)
    }

    @Test
    fun errorsNeverContainTheTokenOrTheBody() = runTest {
        val childText = "Bé Na viết: 27 + 18 = 35"
        server.enqueue(json(200, "{\"ok\":true,\"result\":{\"verdict\":\"$childText\"},\"usage\":$usage}"))
        server.enqueue(json(418, childText))

        val results = listOf(aiGrade(), aiGrade())

        for (result in results) {
            assertFalse(result.toString(), result.toString().contains(token))
            assertFalse(result.toString(), result.toString().contains("27 + 18"))
        }
    }

    @Test
    fun aiAnswerOfAnotherTypeDecodes() = runTest {
        server.enqueue(json(200, "{\"ok\":true,\"result\":\"plain\",\"usage\":$usage}"))

        val result = backend().postAi("/api/device/ai/x", Ping("t1"), Ping.serializer(), String.serializer())

        assertEquals("plain", (result as AppResult.Ok).value.result)
    }

    // ---------- Cancellation ----------

    @Test
    fun cancellingTheCoroutineCancelsTheCall() = runBlocking {
        // The answer would take 2 s, longer than this test waits after the cancel.
        val answer = "{\"ok\":true,\"result\":$gradeResult,\"usage\":$usage}"
        server.enqueue(json(200, answer).setHeadersDelay(2, TimeUnit.SECONDS))
        val slowHttp = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val slow = OkHttpBackend(slowHttp, server.url("/").toString(), token)

        val call = async(Dispatchers.IO) { aiGrade(slow) }
        withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) }
        withTimeout(1_000) {
            call.cancel()
            call.join()
        }

        assertTrue(call.isCancelled)
    }
}
