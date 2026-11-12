package com.dong.homeworkbuddy.core.remote

import com.dong.homeworkbuddy.core.common.AppError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The error table of [Backend] (see its KDoc and CONTRACT.md §3). One place, so status codes and
 * `ok: false` AI answers map the same way.
 */
internal object BackendErrors {
    /** Same list as ERROR_CODES in server/src/shared/api.ts. */
    val KNOWN_CODES: Set<String> = setOf(
        "UNAUTHENTICATED",
        "DEVICE_REVOKED",
        "FORBIDDEN",
        "INVALID_BODY",
        "NOT_FOUND",
        "PHOTO_MISSING",
        "ALREADY_DECIDED",
        "TASK_RUNNING",
        "BUDGET_EXCEEDED",
        "AI_RATE_LIMITED",
        "AI_BUSY",
        "AI_REFUSED",
        "AI_TRUNCATED",
        "AI_BAD_RESPONSE",
        "INTERNAL",
    )

    private const val MAX_CODE_LENGTH = 40

    /** A non-2xx answer: read `code` from the error envelope (if any), then map. */
    fun forStatus(status: Int, body: String, json: Json): AppError = map(status, codeOf(body, json), body)

    /**
     * The code comes first: the server sends AI_TRUNCATED and AI_BAD_RESPONSE with status 502, and
     * they must not become ServerBusy. Without a known code (for example a Cloudflare error page),
     * the status decides.
     * [body] is the raw answer. Only Rejected keeps it, so the caller can read extra fields.
     */
    fun map(status: Int, code: String?, body: String): AppError = when {
        code == "UNAUTHENTICATED" || code == "DEVICE_REVOKED" -> AppError.MissingConfig

        code == "AI_RATE_LIMITED" || code == "BUDGET_EXCEEDED" -> AppError.RateLimited

        code == "AI_BUSY" || code == "INTERNAL" -> AppError.ServerBusy

        code == "AI_REFUSED" -> AppError.Refused

        code == "AI_TRUNCATED" -> AppError.Truncated

        code == "AI_BAD_RESPONSE" -> AppError.BadResponse("AI_BAD_RESPONSE")

        // ALREADY_DECIDED, PHOTO_MISSING, TASK_RUNNING, INVALID_BODY, NOT_FOUND, FORBIDDEN.
        code != null && code in KNOWN_CODES -> AppError.Rejected(code, body)

        status == 401 -> AppError.MissingConfig

        status == 429 -> AppError.RateLimited

        status >= 500 -> AppError.ServerBusy

        // Only fixed words, the status and the server's code: never the body.
        code != null -> AppError.Unexpected("HTTP $status code ${code.take(MAX_CODE_LENGTH)}")

        else -> AppError.Unexpected("HTTP $status")
    }

    /** The `code` field of a JSON error body, or null when the body is not our error envelope. */
    private fun codeOf(body: String, json: Json): String? = try {
        val code = (json.parseToJsonElement(body) as? JsonObject)?.get("code") as? JsonPrimitive
        code?.takeIf { it.isString }?.content
    } catch (_: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException: the body is not JSON (an HTML page).
        null
    }
}
