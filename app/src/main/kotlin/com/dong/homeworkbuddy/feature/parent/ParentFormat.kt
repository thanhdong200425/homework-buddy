package com.dong.homeworkbuddy.feature.parent

import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import java.time.Instant
import java.time.format.DateTimeFormatter

// Text helpers for parent mode. Pure functions, so unit tests can check them without Compose.
// - Numbers use whole-number math, not String.format: with a Vietnamese locale, String.format
//   writes "0,12" instead of "0.12".

/** The exchange rate for the "≈ ...đ" estimate on the parent home screen. */
internal const val VND_PER_USD = 26_000L

private const val MICRO_PER_CENT = 10_000L
private const val MICRO_PER_TEN_THOUSANDTH = 100L

/** Monthly cost, to the cent: "$0.12". More than 0 but less than half a cent: "< $0.01". */
internal fun formatUsd(microUsd: Long): String {
    val micro = microUsd.coerceAtLeast(0)
    val cents = (micro + MICRO_PER_CENT / 2) / MICRO_PER_CENT
    if (micro > 0 && cents == 0L) return "< $0.01"
    return "$" + cents / 100 + "." + (cents % 100).toString().padStart(2, '0')
}

/** One AI call costs much less than a cent, so the log shows 4 decimals: "$0.0012". */
internal fun formatUsdPrecise(microUsd: Long): String {
    val micro = microUsd.coerceAtLeast(0)
    val units = (micro + MICRO_PER_TEN_THOUSANDTH / 2) / MICRO_PER_TEN_THOUSANDTH
    if (micro > 0 && units == 0L) return "< $0.0001"
    return "$" + units / 10_000 + "." + (units % 10_000).toString().padStart(4, '0')
}

/** "≈ 3.100đ": the cost in đồng, rounded to 100 đ, with "." between thousands. */
internal fun formatVnd(microUsd: Long): String {
    val micro = microUsd.coerceAtLeast(0)
    // micro-USD × 26,000 đ / 1,000,000, then rounded to 100 đ.
    val hundreds = (micro * VND_PER_USD + 50_000_000L) / 100_000_000L
    if (micro > 0 && hundreds == 0L) return "< 100đ"
    return "≈ " + groupThousands(hundreds * 100) + "đ"
}

/** 12345 → "12.345" (Vietnamese style). */
internal fun groupThousands(value: Long): String {
    val digits = value.coerceAtLeast(0).toString()
    val firstGroup = digits.length % 3
    return buildString {
        digits.forEachIndexed { index, char ->
            if (index > 0 && (index - firstGroup) % 3 == 0) append('.')
            append(char)
        }
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(AppClock.ZONE)
private val TIME_DATE = DateTimeFormatter.ofPattern("HH:mm dd/MM").withZone(AppClock.ZONE)
private val LOG_TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(AppClock.ZONE)

/** "14:05" in Vietnam time. */
internal fun formatTime(instant: Instant): String = TIME.format(instant)

/** "14:05 11/11" in Vietnam time. */
internal fun formatTimeDate(instant: Instant): String = TIME_DATE.format(instant)

/** "11/11 14:05:09" in Vietnam time, for the AI log. */
internal fun formatLogTime(instant: Instant): String = LOG_TIME.format(instant)

internal fun reasonText(reason: HelpReason): String = when (reason) {
    HelpReason.CANNOT_GRADE -> "App không chấm được"

    HelpReason.TOO_MANY_TRIES -> "Em đã sửa nhiều lần mà chưa đúng"

    HelpReason.KID_ASKED -> "Em bấm \"Gọi anh/chị\""

    HelpReason.UNREADABLE -> "App không đọc được ảnh"

    // Parent mode never lists these (the parent answers them on the web). Here so every reason has a text.
    HelpReason.REVIEW_EXPLAIN -> "Em nhờ giải thích 1 câu ôn bài"
}

internal fun kindText(kind: AiCallKind): String = when (kind) {
    AiCallKind.READ -> "Đọc bài"
    AiCallKind.READ_SINGLE -> "Đọc lại 1 câu"
    AiCallKind.GRADE -> "Chấm bài"
    AiCallKind.EXTRACT_LESSON -> "Đọc bài học"
    AiCallKind.GRADE_REVIEW -> "Chấm ôn tập"
    AiCallKind.TEST -> "Thử kỹ thuật"
}

internal fun typeText(type: QuestionType): String = when (type) {
    QuestionType.ARITHMETIC -> "phép tính"
    QuestionType.FILL_BLANK -> "điền vào chỗ trống"
    QuestionType.COMPARE -> "so sánh"
    QuestionType.WORD_PROBLEM -> "bài toán có lời văn"
    QuestionType.READING -> "đọc hiểu"
    QuestionType.OTHER -> "khác"
}
