package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class TelegramNotifierTest {
    private val token = "123456:ABC-secret_TOKEN"
    private val chatId = "987654321"
    private val text = "🔔 Bé Na cần anh/chị xem 1 câu (Toán, Bài 2a). Mở tablet → Chế độ anh/chị."

    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun notifier(token: String = this.token, chatId: String = this.chatId) =
        TelegramNotifier(http, token, chatId, baseUrl = server.url("/"))

    private fun reply(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body)

    @Test
    fun postsJsonToBotPath() = runTest {
        server.enqueue(reply(200, """{"ok":true,"result":{"message_id":1}}"""))

        assertEquals(AppResult.Ok(Unit), notifier().send(text))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/bot$token/sendMessage", request.path)
        assertEquals("application/json; charset=utf-8", request.getHeader("Content-Type"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(chatId, body.getValue("chat_id").jsonPrimitive.content)
        assertEquals(text, body.getValue("text").jsonPrimitive.content)
    }

    @Test
    fun okFalseIsUnexpectedWithCode() = runTest {
        server.enqueue(reply(400, """{"ok":false,"error_code":400,"description":"Bad Request: chat not found"}"""))

        assertEquals(AppResult.Error(AppError.Unexpected("telegram 400")), notifier().send(text))
    }

    @Test
    fun http429IsRateLimited() = runTest {
        server.enqueue(
            reply(
                429,
                """{"ok":false,"error_code":429,"description":"Too Many Requests: retry after 5",""" +
                    """"parameters":{"retry_after":5}}""",
            ),
        )

        assertEquals(AppResult.Error(AppError.RateLimited), notifier().send(text))
    }

    @Test
    fun http500IsServerBusy() = runTest {
        server.enqueue(reply(500, "Internal Server Error"))

        assertEquals(AppResult.Error(AppError.ServerBusy), notifier().send(text))
    }

    @Test
    fun okReplyThatIsNotJsonIsBadResponse() = runTest {
        server.enqueue(reply(200, "<html>proxy page</html>"))

        assertEquals(AppResult.Error(AppError.BadResponse("telegram reply is not JSON")), notifier().send(text))
    }

    @Test
    fun serverDownIsNetwork() = runTest {
        val down = MockWebServer()
        down.start()
        val url = down.url("/")
        down.shutdown()

        val result = TelegramNotifier(http, token, chatId, baseUrl = url).send(text)

        assertEquals(AppResult.Error(AppError.Network), result)
    }

    @Test
    fun blankTokenOrChatIdIsMissingConfigWithoutRequest() = runTest {
        assertEquals(AppResult.Error(AppError.MissingConfig), notifier(token = "").send(text))
        assertEquals(AppResult.Error(AppError.MissingConfig), notifier(token = "  ").send(text))
        assertEquals(AppResult.Error(AppError.MissingConfig), notifier(chatId = "").send(text))

        assertEquals(0, server.requestCount)
    }

    @Test
    fun errorsNeverContainToken() = runTest {
        server.enqueue(reply(401, """{"ok":false,"error_code":401,"description":"Unauthorized"}"""))
        server.enqueue(reply(404, """{"ok":false,"error_code":404,"description":"Not Found"}"""))
        server.enqueue(reply(429, """{"ok":false,"error_code":429,"parameters":{"retry_after":3}}"""))
        server.enqueue(reply(502, "Bad Gateway"))
        server.enqueue(reply(200, "not json"))
        val results = List(5) { notifier().send(text) }.toMutableList()

        val down = MockWebServer()
        down.start()
        val url = down.url("/")
        down.shutdown()
        results += TelegramNotifier(http, token, chatId, baseUrl = url).send(text)

        for (result in results) {
            assertFalse(result.toString(), result.toString().contains(token))
            assertFalse(result.toString(), result.toString().contains("secret_TOKEN"))
        }
    }

    @Test
    fun helpMessageText() {
        assertEquals(
            "🔔 Bé Na cần anh/chị xem 1 câu (Toán, Bài 2a). Mở tablet → Chế độ anh/chị.",
            helpMessage(nickname = "Na", subject = "Toán", label = "Bài 2a"),
        )
    }

    @Test
    fun lessonReviewMessageText() {
        assertEquals(
            "📚 Bé Bin vừa thêm bài \"Cây tre Việt Nam\". Mở tablet → Chế độ anh/chị để duyệt.",
            lessonReviewMessage(nickname = "Bin", title = "Cây tre Việt Nam"),
        )
    }
}
