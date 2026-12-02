package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.serialization.Serializable

// M3 contract, AI part: what the server returns when Claude reads lesson pages and when it grades a
// review answer. Same shapes as `LessonExtract` and `ReviewGrade` in server/src/shared/api.ts.
// The JSON schemas live on the server (server/src/worker/ai/schemas/). Change this file only on
// purpose: data, logic and UI use it.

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

    /**
     * Made by the AI on the web from another item ("Tạo câu tương tự", server/CONTRACT.md §16).
     * The parent approved it. [com.dong.homeworkbuddy.feature.review.ReviewItem.similarOf] is the item it was
     * made from. The extract call never returns this value.
     */
    SIMILAR,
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
    /**
     * The id the server gave this item (a UUID). The tablet stores the item with this id, so a later
     * approval (on the tablet or on the web) talks about the same item. "" only in old data and tests.
     */
    val id: String = "",
)

/**
 * The lesson that the server read. The server already dropped the items that the lesson text
 * does not support (grounding, at most 8 items), and every item has an [ExtractedItem.id].
 */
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
    /**
     * True for SIMILAR items and generated items without a source quote. These may differ from the
     * lesson text and can be graded using the approved question, answer and criteria.
     */
    val similar: Boolean,
    /**
     * How the child answered (English lessons, CONTRACT.md §19): spelling counts for TYPED, not for VOICE.
     * Null = not sent (other subjects).
     */
    val answerSource: GradeAnswerSource? = null,
)

/** `GradeReviewRequest.answerSource` (CONTRACT.md §19). */
@Serializable
enum class GradeAnswerSource { VOICE, TYPED }

/**
 * The M3 AI calls. HomeworkAi implements them with our server (prompts extract_lesson_v1 and grade_review_v1).
 * - Model: always Claude Haiku 5.5 (the user's rule). The server picks it; there is no model parameter.
 * - Errors are values, like every other AI call.
 */
interface LessonAi {
    /**
     * Reads 1–4 printed book pages of lesson [lessonId] and writes review questions.
     * The server keeps the result as the lesson's draft (lesson_drafts), so it can send the parent
     * the questions when the lesson arrives by sync.
     */
    suspend fun extractLesson(lessonId: String, pages: List<PreparedImage>, grade: Int): AppResult<LessonExtract>

    /** Grades one review answer that the child confirmed. */
    suspend fun gradeReview(input: ReviewGradeInput): AppResult<ReviewGrade>
}
