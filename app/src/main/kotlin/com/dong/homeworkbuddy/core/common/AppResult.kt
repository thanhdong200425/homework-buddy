package com.dong.homeworkbuddy.core.common

/**
 * Errors are values: repositories and clients return [AppResult] and never throw across layers.
 */
sealed interface AppResult<out T> {
    data class Ok<out T>(val value: T) : AppResult<T>

    data class Error(val error: AppError) : AppResult<Nothing>
}

/** All errors the UI may need to show. Each layer maps its own exceptions to one of these. */
sealed interface AppError {
    /** No API key or bot token in local.properties. */
    data object MissingConfig : AppError

    /** No internet, DNS error, or timeout. Safe to retry. */
    data object Network : AppError

    /** The service asked us to slow down (HTTP 429). Safe to retry later. */
    data object RateLimited : AppError

    /** The service had a problem (HTTP 5xx or "overloaded"). Safe to retry later. */
    data object ServerBusy : AppError

    /** Claude declined to answer (stop_reason = refusal). */
    data object Refused : AppError

    /** The answer was cut off at max_tokens, so the JSON is incomplete. */
    data object Truncated : AppError

    /** The answer was not the JSON we asked for. */
    data class BadResponse(val detail: String) : AppError

    /** Any other error, for example HTTP 400 or 401. Not safe to retry without a change. */
    data class Unexpected(val detail: String) : AppError

    /**
     * Our server said no with a known error code (`server/CONTRACT.md`), for example
     * `ALREADY_DECIDED`, `PHOTO_MISSING` or `TASK_RUNNING`. [body] is the raw JSON answer, so the caller
     * can read extra fields (for example the decision that won).
     */
    data class Rejected(val code: String, val body: String) : AppError
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Ok -> AppResult.Ok(transform(value))
    is AppResult.Error -> this
}
