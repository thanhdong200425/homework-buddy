package com.dong.homeworkbuddy.core.remote

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The [Backend] with OkHttp 4.12.0 and kotlinx.serialization.
 *
 * - Every request has `Authorization: Bearer <deviceToken>`. The token is never logged and never put
 *   in an error: errors only carry fixed words, the HTTP status and the server's error code.
 * - An empty token or a missing/broken base URL → [AppError.MissingConfig], with no network call.
 * - The error table is in [BackendErrors] (the same as the KDoc of [Backend]).
 * - Cancelling the coroutine cancels the HTTP call (for example when the child leaves the screen).
 * - It does not record errors with ErrorReporter. Why: the sync runs every 15 s, so an offline tablet
 *   would write one event per try. The callers record what matters (HomeworkAi for AI calls).
 *
 * [baseUrl]: for example "https://homework-buddy.example.workers.dev" (`BuildConfig.SERVER_URL`).
 * [json]: see [BackendJson]. Use the default unless a test needs something else.
 */
class OkHttpBackend(
    private val http: OkHttpClient,
    baseUrl: String,
    deviceToken: String,
    private val json: Json = BackendJson,
) : Backend {
    private val base: HttpUrl? = baseUrl.trim().takeIf { it.isNotEmpty() }?.toHttpUrlOrNull()
    private val token: String = deviceToken.trim()

    override suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit> {
        // addPathSegment() encodes the id, so a strange id cannot change the path.
        val url = base?.newBuilder()
            ?.encodedPath("/")
            ?.addPathSegments(PHOTOS_PATH)
            ?.addPathSegment(photoId)
            ?.build()
        // A byte array body has a known length, so OkHttp sends Content-Length (the server needs it).
        val reply = when (val sent = send(url, "PUT", jpeg.toRequestBody(JPEG))) {
            is AppResult.Ok -> sent.value
            is AppResult.Error -> return sent
        }
        return if (reply.isSuccess) AppResult.Ok(Unit) else errorFor(reply)
    }

    override suspend fun <I, O> post(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        outSerializer: KSerializer<O>,
    ): AppResult<O> {
        val requestBody = when (val encoded = encode(body, inSerializer)) {
            is AppResult.Ok -> encoded.value
            is AppResult.Error -> return encoded
        }
        val reply = when (val sent = send(resolve(path), "POST", requestBody)) {
            is AppResult.Ok -> sent.value
            is AppResult.Error -> return sent
        }
        return if (reply.isSuccess) decode(reply.body, outSerializer) else errorFor(reply)
    }

    override suspend fun <O> get(path: String, outSerializer: KSerializer<O>): AppResult<O> {
        val reply = when (val sent = send(resolve(path), "GET", null)) {
            is AppResult.Ok -> sent.value
            is AppResult.Error -> return sent
        }
        return if (reply.isSuccess) decode(reply.body, outSerializer) else errorFor(reply)
    }

    override suspend fun <I, O> postAi(
        path: String,
        body: I,
        inSerializer: KSerializer<I>,
        resultSerializer: KSerializer<O>,
    ): AppResult<AiAnswer<O>> {
        val requestBody = when (val encoded = encode(body, inSerializer)) {
            is AppResult.Ok -> encoded.value
            is AppResult.Error -> return encoded
        }
        // The whole body is read before we look at it: it can start with keep-alive spaces
        // (one every 20 s while Claude works), and the JSON line comes at the end.
        val reply = when (val sent = send(resolve(path), "POST", requestBody)) {
            is AppResult.Ok -> sent.value
            is AppResult.Error -> return sent
        }
        return if (reply.isSuccess) decodeEnvelope(reply.body.trim(), resultSerializer) else errorFor(reply)
    }

    /**
     * `{ ok: true, result, usage }` → Ok. `{ ok: false, code, message }` → the error table.
     * Anything else → BadResponse.
     */
    private fun <O> decodeEnvelope(text: String, resultSerializer: KSerializer<O>): AppResult<AiAnswer<O>> {
        if (text.isEmpty()) return AppResult.Error(AppError.BadResponse("AI answer is empty"))
        return try {
            val envelope = json.parseToJsonElement(text) as? JsonObject
                ?: return AppResult.Error(AppError.BadResponse("AI answer is not a JSON object"))
            when ((envelope["ok"] as? JsonPrimitive)?.booleanOrNull) {
                true -> {
                    val result = json.decodeFromJsonElement(resultSerializer, envelope.required("result"))
                    val usage = json.decodeFromJsonElement(AiUsage.serializer(), envelope.required("usage"))
                    AppResult.Ok(AiAnswer(result, usage))
                }

                false -> {
                    val code = (envelope["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    AppResult.Error(BackendErrors.map(OK_STATUS, code, text))
                }

                null -> AppResult.Error(AppError.BadResponse("AI answer has no ok field"))
            }
        } catch (e: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException. Only the class name: the
            // message can quote the answer, and the answer holds child text.
            AppResult.Error(AppError.BadResponse("decode ${e.javaClass.simpleName}"))
        }
    }

    private fun JsonObject.required(name: String): JsonElement =
        get(name) ?: throw IllegalArgumentException("missing field")

    private fun <O> decode(text: String, serializer: KSerializer<O>): AppResult<O> = try {
        AppResult.Ok(json.decodeFromString(serializer, text))
    } catch (e: IllegalArgumentException) {
        AppResult.Error(AppError.BadResponse("decode ${e.javaClass.simpleName}"))
    }

    private fun <I> encode(body: I, serializer: KSerializer<I>): AppResult<RequestBody> = try {
        // A String body also has a known length, so OkHttp sends Content-Length (sync push checks it).
        AppResult.Ok(json.encodeToString(serializer, body).toRequestBody(JSON))
    } catch (e: IllegalArgumentException) {
        AppResult.Error(AppError.Unexpected("encode ${e.javaClass.simpleName}"))
    }

    private fun errorFor(reply: HttpReply): AppResult.Error =
        AppResult.Error(BackendErrors.forStatus(reply.status, reply.body, json))

    /** "/api/device/…?after=1" relative to the base URL. Null when there is no base URL. */
    private fun resolve(path: String): HttpUrl? = base?.resolve(path)

    /** Sends one request. Only the transport errors are handled here; the status is read by the caller. */
    private suspend fun send(url: HttpUrl?, method: String, body: RequestBody?): AppResult<HttpReply> {
        if (url == null || token.isEmpty()) return AppResult.Error(AppError.MissingConfig)
        val request = try {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .method(method, body)
                .build()
        } catch (_: IllegalArgumentException) {
            // OkHttp rejects a header value with a line break or a non-ASCII character: a broken token.
            return AppResult.Error(AppError.MissingConfig)
        }
        return try {
            AppResult.Ok(http.newCall(request).reply())
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // No internet, DNS, timeout (read 30 s, whole call 130 s), or the connection broke while
            // we read the body. The exception message is dropped: it can contain the URL.
            AppResult.Error(AppError.Network)
        } catch (e: Exception) {
            AppResult.Error(AppError.Unexpected("http ${e.javaClass.simpleName}"))
        }
    }

    /** Status and the whole body as text. The body is small JSON (a photo upload answers 204). */
    private class HttpReply(val status: Int, val body: String) {
        val isSuccess: Boolean get() = status in 200..299
    }

    /**
     * Runs the call on OkHttp's threads and reads the whole body there.
     * Why not execute() in withContext(IO): a blocking read cannot see coroutine cancellation.
     * Here cancel() stops the socket, so a cancelled AI call does not keep the connection for 2 minutes.
     */
    private suspend fun Call.reply(): HttpReply = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val reply = try {
                        response.use { HttpReply(it.code, it.body?.string().orEmpty()) }
                    } catch (e: IOException) {
                        cont.resumeWithException(e)
                        return
                    }
                    cont.resume(reply)
                }
            },
        )
    }

    companion object {
        private const val PHOTOS_PATH = "api/device/photos"
        private const val OK_STATUS = 200
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val JPEG = "image/jpeg".toMediaType()

        /**
         * Read timeout per read. The AI routes send a keep-alive space every 20 s. 60 s (not 30 s) because
         * POST /decisions with help.regrade can wait for a Claude call without keep-alive spaces.
         */
        const val READ_TIMEOUT_SECONDS = 60L

        /** Write timeout per write (a 1 MB photo on slow Wi-Fi). */
        const val WRITE_TIMEOUT_SECONDS = 30L

        /** The whole call. The server gives Claude 120 s, plus a little time for the network. */
        const val CALL_TIMEOUT_SECONDS = 130L

        /** The OkHttp client for the Worker (CONTRACT.md §13). One per app. */
        fun httpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * JSON for the Worker API.
 * - ignoreUnknownKeys: a newer server may add fields.
 * - encodeDefaults: a DTO field with a default value is still sent. zod fields are required unless
 *   api.ts says `.optional()`, so a missing field would be INVALID_BODY.
 * - Nulls are sent as `null` (explicitNulls stays true): `.nullable()` fields need the key. For an
 *   `.optional()` field, leave it out of the DTO or give it a non-null value.
 */
val BackendJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
