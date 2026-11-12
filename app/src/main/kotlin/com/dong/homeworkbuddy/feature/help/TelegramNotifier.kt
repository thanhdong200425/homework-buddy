package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.feature.check.HelpReason
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Sends one plain text message to the parent's Telegram chat.
 *
 * The bot token is part of the URL (`/bot<token>/sendMessage`). So this class never logs the URL,
 * the request, the response, or an exception message. Errors only carry fixed text and the
 * Telegram error code.
 */
class TelegramNotifier(
    private val http: OkHttpClient,
    private val token: String,
    private val chatId: String,
    private val baseUrl: HttpUrl = "https://api.telegram.org/".toHttpUrl(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TelegramSender {
    override suspend fun send(text: String): AppResult<Unit> {
        if (token.isBlank() || chatId.isBlank()) return AppResult.Error(AppError.MissingConfig)

        val request = Request.Builder()
            .url(sendMessageUrl())
            .post(json.encodeToString(SendMessageBody.serializer(), SendMessageBody(chatId, text)).toRequestBody(JSON))
            .build()

        return withContext(io) {
            try {
                http.newCall(request).execute().use { response ->
                    toResult(response.code, response.body?.string().orEmpty())
                }
            } catch (e: IOException) {
                // Drop the exception: its message can contain the URL, and the URL contains the token.
                AppResult.Error(AppError.Network)
            }
        }
    }

    // addPathSegment() and not resolve("bot$token/..."): a token looks like "123:ABC", and
    // resolve() reads "bot123:" as a URL scheme.
    private fun sendMessageUrl(): HttpUrl = baseUrl.newBuilder()
        .addPathSegment("bot$token")
        .addPathSegment("sendMessage")
        .build()

    private fun toResult(httpCode: Int, body: String): AppResult<Unit> {
        val reply = try {
            json.decodeFromString(TelegramReply.serializer(), body)
        } catch (e: IllegalArgumentException) {
            // SerializationException is a subclass of IllegalArgumentException.
            null
        }
        val errorCode = reply?.errorCode
        return when {
            // Telegram puts parameters.retry_after in the body. We do not use it: the worker
            // retries with its own backoff.
            httpCode == 429 || errorCode == 429 -> AppResult.Error(AppError.RateLimited)

            httpCode >= 500 || (errorCode ?: 0) >= 500 -> AppResult.Error(AppError.ServerBusy)

            reply == null && httpCode in 200..299 -> AppResult.Error(AppError.BadResponse("telegram reply is not JSON"))

            reply?.ok == true -> AppResult.Ok(Unit)

            // Only the code, not "description": keep the error text short and fixed.
            else -> AppResult.Error(AppError.Unexpected("telegram ${errorCode ?: httpCode}"))
        }
    }

    @Serializable
    private data class SendMessageBody(@SerialName("chat_id") val chatId: String, val text: String)

    @Serializable
    private data class TelegramReply(val ok: Boolean, @SerialName("error_code") val errorCode: Int? = null)

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** Text for a help request. No real names: [nickname] is the child's nickname. */
fun helpMessage(nickname: String, subject: String, label: String): String =
    "🔔 Bé ${shortName(nickname)} cần anh/chị xem 1 câu ($subject, $label). Mở tablet → Chế độ anh/chị."

/**
 * Text for a new lesson that Claude read and that waits for a parent review.
 * [title] is the printed lesson title (book text, not personal data). It is cut to stay short.
 */
fun lessonReviewMessage(nickname: String, title: String): String {
    val name = shortName(nickname)
    val shown = title.trim().replace(Regex("""\s+"""), " ").take(MAX_TITLE_LENGTH)
    return if (shown.isEmpty()) {
        "📚 Bé $name vừa thêm một bài mới. Mở tablet → Chế độ anh/chị để duyệt."
    } else {
        "📚 Bé $name vừa thêm bài \"$shown\". Mở tablet → Chế độ anh/chị để duyệt."
    }
}

/** Text for a new lesson that Claude could not read: the parent looks at the photos on the tablet. */
fun unreadLessonMessage(nickname: String): String =
    "📚 Bé ${shortName(nickname)} vừa gửi ảnh một bài mới (mình chưa đọc được). Mở tablet → Chế độ anh/chị để xem."

private const val MAX_TITLE_LENGTH = 80

/**
 * Text for a page-level help request (no single question), for example a photo the app could not read.
 * No photo and no real name: only the nickname and a short reason.
 */
fun pageHelpMessage(nickname: String, reason: HelpReason): String {
    val why = when (reason) {
        HelpReason.UNREADABLE -> "mình chưa đọc được ảnh"
        HelpReason.CANNOT_GRADE -> "mình chưa chấm được bài"
        HelpReason.TOO_MANY_TRIES -> "bé đã thử nhiều lần"
        HelpReason.KID_ASKED -> "bé nhờ anh/chị giúp"
    }
    return "🔔 Bé ${shortName(nickname)} cần anh/chị xem bài ($why). Mở tablet → Chế độ anh/chị."
}

/** The sample nicknames start with "Bé" ("Bé lớp 2"); do not write "Bé Bé lớp 2". */
private fun shortName(nickname: String): String = nickname.trim().removePrefix("Bé ").removePrefix("bé ").trim()

/** The subject name for the Telegram message and for parent mode. */
fun subjectName(type: QuestionType): String = when (type) {
    QuestionType.ARITHMETIC, QuestionType.FILL_BLANK, QuestionType.COMPARE, QuestionType.WORD_PROBLEM -> "Toán"
    QuestionType.READING -> "Tiếng Việt"
    QuestionType.OTHER -> "Bài tập"
}
