package com.dong.homeworkbuddy.core.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.core.JsonValue
import com.anthropic.core.RequestOptions
import com.anthropic.core.Timeout
import com.anthropic.errors.AnthropicInvalidDataException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.RateLimitException
import com.anthropic.models.ErrorType
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** How much Claude thinks before it answers. Chosen per call by the eval in M0.4. */
enum class AiEffort { LOW, MEDIUM, HIGH }

/** One structured-output request. [ClaudeClient] is the real one; tests use a fake. */
interface StructuredAi {
    suspend fun <T> structured(
        kind: AiCallKind,
        system: String,
        images: List<PreparedImage>,
        text: String,
        schema: JsonObject,
        effort: AiEffort,
        maxTokens: Long,
        decode: (String) -> T,
    ): AppResult<T>
}

/**
 * The only place that calls Claude. Every call is logged with [AiCallLogger].
 *
 * - It sends no temperature, top_p or top_k. API version 2026-10-21 returns 400 for them.
 * - It does not set thinking. Haiku 5.5 runs adaptive thinking by default.
 * - It never throws (except coroutine cancellation). Errors come back as [AppResult.Error].
 * - [longTimeouts]: call kinds that may take longer than the client timeout (see [ClaudeTimeouts]).
 *   Only the read and the full-request timeouts change. Connect and write stay as in the client.
 */
class ClaudeClient(
    private val client: AnthropicClient,
    private val logger: AiCallLogger,
    private val clock: () -> Instant = { Instant.now() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val longTimeouts: Map<AiCallKind, Duration> = ClaudeTimeouts.LONG_CALLS,
) : StructuredAi {
    // The user's rule (2026-11-11): this app uses only Claude Haiku 5.5. It is not a parameter on purpose,
    // so no screen, build flag or fallback can switch to another model.
    private val model: String = CostTable.HAIKU_5_5

    /**
     * Sends [images] (JPEG) and [text] in one user message and asks for JSON that matches [schema].
     * [decode] turns the JSON text into [T], for example with kotlinx-serialization.
     */
    override suspend fun <T> structured(
        kind: AiCallKind,
        system: String,
        images: List<PreparedImage>,
        text: String,
        schema: JsonObject,
        effort: AiEffort,
        maxTokens: Long,
        decode: (String) -> T,
    ): AppResult<T> {
        val startedAt = clock()
        val outcome = try {
            val params = buildParams(system, images, text, schema, effort, maxTokens)
            val options = requestOptions(kind)
            val message = withContext(io) { client.messages().create(params, options) }
            readMessage(message, decode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome(AppResult.Error(e.toAppError()))
        }
        log(kind, outcome, startedAt)
        return outcome.result
    }

    /**
     * The SDK merges these options with the client options field by field.
     * So a long kind changes only read and request, and every other kind keeps the client timeouts.
     */
    private fun requestOptions(kind: AiCallKind): RequestOptions {
        val long = longTimeouts[kind] ?: return RequestOptions.none()
        // Read too, not only request: a non-streaming answer sends no byte until Claude is done,
        // so the 60 s read timeout of the client would stop the call first.
        return RequestOptions.builder().timeout(Timeout.builder().read(long).request(long).build()).build()
    }

    private fun buildParams(
        system: String,
        images: List<PreparedImage>,
        text: String,
        schema: JsonObject,
        effort: AiEffort,
        maxTokens: Long,
    ): MessageCreateParams {
        val imageBlocks = images.map { image ->
            ContentBlockParam.ofImage(
                ImageBlockParam.builder()
                    .source(
                        Base64ImageSource.builder()
                            .data(image.base64)
                            .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                            .build(),
                    )
                    .build(),
            )
        }
        val textBlock = ContentBlockParam.ofText(TextBlockParam.builder().text(text).build())
        return MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .system(system)
            .addUserMessageOfContentBlockParams(imageBlocks + textBlock)
            .outputConfig(
                OutputConfig.builder()
                    .effort(effort.toSdk())
                    .format(JsonOutputFormat.builder().schema(schema.toSdkSchema()).build())
                    .build(),
            )
            .build()
    }

    private fun <T> readMessage(message: Message, decode: (String) -> T): Outcome<T> {
        val usage = message.usage()
        // Only text blocks hold the answer. Thinking blocks are skipped.
        val responseText = message.content()
            .mapNotNull { block -> block.text().orElse(null)?.text() }
            .joinToString("")
        // Check the stop reason first: after a refusal or a cut-off, the text is not valid JSON.
        val result: AppResult<T> = when (message.stopReason().orElse(null)) {
            StopReason.REFUSAL -> AppResult.Error(AppError.Refused)
            StopReason.MAX_TOKENS -> AppResult.Error(AppError.Truncated)
            else -> decodeText(responseText, decode)
        }
        return Outcome(result, usage.inputTokens(), usage.outputTokens(), responseText.ifEmpty { null })
    }

    private fun <T> decodeText(text: String, decode: (String) -> T): AppResult<T> {
        if (text.isBlank()) return AppResult.Error(AppError.BadResponse("The answer has no text block"))
        return try {
            AppResult.Ok(decode(text))
        } catch (e: Exception) {
            AppResult.Error(AppError.BadResponse((e.message ?: e.javaClass.simpleName).take(MAX_DETAIL_LENGTH)))
        }
    }

    private suspend fun log(kind: AiCallKind, outcome: Outcome<*>, startedAt: Instant) {
        val error = (outcome.result as? AppResult.Error)?.error
        val record = AiCallRecord(
            kind = kind,
            model = model,
            inputTokens = outcome.inputTokens,
            outputTokens = outcome.outputTokens,
            costMicroUsd = CostTable.costMicroUsd(model, outcome.inputTokens, outcome.outputTokens),
            ok = error == null,
            errorKind = error?.javaClass?.simpleName,
            errorDetail = error?.detailOrNull(),
            at = startedAt,
            durationMs = Duration.between(startedAt, clock()).toMillis(),
            responseText = outcome.responseText,
        )
        try {
            logger.log(record)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A broken log must not hide the answer from the child. The AI call itself worked.
        }
    }

    /** The result of one call, plus what we log. Tokens are 0 when there was no response. */
    private class Outcome<T>(
        val result: AppResult<T>,
        val inputTokens: Long = 0,
        val outputTokens: Long = 0,
        val responseText: String? = null,
    )

    private companion object {
        const val MAX_DETAIL_LENGTH = 300
    }
}

/**
 * Maps SDK exceptions to [AppError]. The order matters: subclasses come before their parents.
 * - 429 is [RateLimitException].
 * - 529 (overloaded), 503 and 504 are subclasses of [InternalServerException] (all 5xx).
 */
private fun Exception.toAppError(): AppError = when (this) {
    is RateLimitException -> AppError.RateLimited

    is InternalServerException -> AppError.ServerBusy

    is AnthropicServiceException ->
        if (errorType().orElse(null) == ErrorType.OVERLOADED_ERROR) {
            AppError.ServerBusy
        } else {
            // Only the status and the error type. Never the request body: it holds the photos.
            val type = errorType().map { it.asString() }.orElse("unknown_error")
            AppError.Unexpected("HTTP ${statusCode()} $type")
        }

    is AnthropicIoException, is IOException -> AppError.Network

    // The SDK could not read the response JSON, or a required field was missing.
    is AnthropicInvalidDataException -> AppError.BadResponse("Cannot read the API response")

    else -> AppError.Unexpected(javaClass.simpleName)
}

private fun AppError.detailOrNull(): String? = when (this) {
    is AppError.BadResponse -> detail
    is AppError.Unexpected -> detail
    else -> null
}

private fun AiEffort.toSdk(): OutputConfig.Effort = when (this) {
    AiEffort.LOW -> OutputConfig.Effort.LOW
    AiEffort.MEDIUM -> OutputConfig.Effort.MEDIUM
    AiEffort.HIGH -> OutputConfig.Effort.HIGH
}

/** The SDK takes the schema as a map of top-level keys to [JsonValue]. */
private fun JsonObject.toSdkSchema(): JsonOutputFormat.Schema = JsonOutputFormat.Schema.builder()
    .additionalProperties(mapValues { (_, value) -> JsonValue.from(value.toPlain()) })
    .build()

/** kotlinx JSON → plain Kotlin values (Map, List, String, Boolean, Long, Double, null). */
private fun JsonElement.toPlain(): Any? = when (this) {
    JsonNull -> null
    is JsonPrimitive -> if (isString) content else booleanOrNull ?: longOrNull ?: doubleOrNull ?: content
    is JsonObject -> mapValues { (_, value) -> value.toPlain() }
    is JsonArray -> map { it.toPlain() }
}
