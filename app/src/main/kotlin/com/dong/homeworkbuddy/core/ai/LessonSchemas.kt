package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// M3 contract, AI part: what Claude returns when it reads lesson pages and when it grades a review answer.
// Same rules as Schemas.kt: every field is required, every object has additionalProperties = false,
// and "not used" is "" or an empty list. Change this file only on purpose: data, logic and UI use it.

/** School subjects of the Kết nối tri thức books for grades 2 and 4. */
@Serializable
enum class Subject { TIENG_VIET, TOAN, TU_NHIEN_XA_HOI, KHOA_HOC, LICH_SU_DIA_LI, DAO_DUC, TIENG_ANH, KHAC }

/** Where a review question comes from. */
@Serializable
enum class ReviewOrigin {
    /** Printed in the book. */
    BOOK,

    /** Written by Claude from the lesson text. */
    GENERATED,

    /** Added by the older sibling in parent mode. Claude never returns this value. */
    PARENT,
}

@Serializable
data class ExtractedItem(
    /** Short question for a child, in Vietnamese. */
    val question: String,
    /** Short right answer (one sentence at most). The app shows it only after the second miss. */
    val answer: String,
    /** Points the child to the right part of the lesson. Never contains the answer. */
    val hint: String,
    /** For the grader: what a right answer must contain, and which other wordings are fine. */
    val criteria: String,
    /** Words copied exactly from [LessonExtract.sourceText] that support the answer. */
    val sourceQuote: String,
    /** BOOK or GENERATED. */
    val origin: ReviewOrigin,
)

@Serializable
data class LessonExtract(
    val imageQuality: ImageQuality,
    val subject: Subject,
    /** The lesson title as printed, for example "Bài 5: Em có xinh tươi không?". "" if none. */
    val title: String,
    /** The printed lesson text, copied exactly, pages in order. */
    val sourceText: String,
    val items: List<ExtractedItem>,
)

@Serializable
data class ReviewGrade(
    /** CORRECT, INCORRECT or CANNOT_GRADE. */
    val verdict: Verdict,
    /** At most 2 short sentences for the child. When INCORRECT it never says the answer. */
    val messageForKid: String,
    /** Why it cannot grade. "" unless CANNOT_GRADE. Starts with "AN TOÀN:" for a safety case. */
    val cannotGradeReason: String,
)

/** Everything the grader needs for one review answer. No image. */
data class ReviewGradeInput(
    val grade: Int,
    val subject: Subject,
    val lessonTitle: String,
    val lessonText: String,
    val question: String,
    val expectedAnswer: String,
    val criteria: String,
    val sourceQuote: String,
    /** The text the child confirmed (from speech or typing). */
    val answer: String,
)

/**
 * The M3 AI calls. HomeworkAi implements it (prompts extract_lesson_v1 and grade_review_v1).
 * - Model: always Claude Haiku 5.5 (the user's rule). No model parameter here either.
 * - Errors are values, like every other AI call.
 */
interface LessonAi {
    /** Reads 1–4 printed book pages of one lesson and writes review questions. */
    suspend fun extractLesson(pages: List<PreparedImage>, grade: Int): AppResult<LessonExtract>

    /** Grades one review answer that the child confirmed. */
    suspend fun gradeReview(input: ReviewGradeInput): AppResult<ReviewGrade>
}

/** JSON schemas for the M3 structured-output requests. Keep them in sync with the classes above. */
object LessonJsonSchemas {
    val extract: JsonObject = JsonSchemas.obj(
        "imageQuality" to JsonSchemas.enumOf(ImageQuality.entries.map { it.name }),
        "subject" to JsonSchemas.enumOf(Subject.entries.map { it.name }),
        "title" to JsonSchemas.string(),
        "sourceText" to JsonSchemas.string(),
        "items" to JsonSchemas.arrayOf(
            JsonSchemas.obj(
                "question" to JsonSchemas.string(),
                "answer" to JsonSchemas.string(),
                "hint" to JsonSchemas.string(),
                "criteria" to JsonSchemas.string(),
                "sourceQuote" to JsonSchemas.string(),
                // PARENT is only for parent mode, so Claude cannot return it.
                "origin" to JsonSchemas.enumOf(listOf(ReviewOrigin.BOOK.name, ReviewOrigin.GENERATED.name)),
            ),
        ),
    )

    val reviewGrade: JsonObject = JsonSchemas.obj(
        "verdict" to JsonSchemas.enumOf(Verdict.entries.map { it.name }),
        "messageForKid" to JsonSchemas.string(),
        "cannotGradeReason" to JsonSchemas.string(),
    )
}
