package com.dong.homeworkbuddy.core.ai

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

// Request bodies of POST /api/device/ai/*. Field names, types and order are the same as the zod
// schemas in server/src/shared/api.ts (ReadRequest, ReadSingleRequest, GradeRequest,
// ExtractLessonRequest, GradeReviewRequest). No default values and no nulls, so every field is
// always in the JSON, whatever the Json settings are. One exception: GradeReviewRequest.answerSource
// is optional on the server and is left out of the JSON when it is null.
//
// taskId: one UUID per logical AI call. HomeworkAi sends the same taskId again when it retries
// after TASK_RUNNING, so the server never runs the same task twice.

/** Paths of the AI tasks on the Worker (CONTRACT.md §5). */
internal object AiPaths {
    const val READ = "/api/device/ai/read"
    const val READ_SINGLE = "/api/device/ai/read-single"
    const val GRADE = "/api/device/ai/grade"
    const val EXTRACT_LESSON = "/api/device/ai/extract-lesson"
    const val GRADE_REVIEW = "/api/device/ai/grade-review"
}

/** Task photos first, then answer photos (the prompt says so). 0–8 task photos, 1–8 answer photos. */
@Serializable
data class ReadRequest(
    val taskId: String,
    val taskPhotoIds: List<String>,
    val answerPhotoIds: List<String>,
    val grade: Int,
)

/** One answer that the child fixed in the notebook and photographed again. */
@Serializable
data class ReadSingleRequest(
    val taskId: String,
    val photoId: String,
    val label: String,
    val type: QuestionType,
    val taskText: String,
    val grade: Int,
)

/** One confirmed answer. No photo. */
@Serializable
data class GradeRequest(
    val taskId: String,
    val grade: Int,
    val type: QuestionType,
    val taskText: String,
    val passageText: String,
    val answer: String,
)

/** 1–4 book pages of one lesson, in the order the child took them. */
@Serializable
data class ExtractLessonRequest(val taskId: String, val lessonId: String, val photoIds: List<String>, val grade: Int)

/** One review answer. No photo. Same fields as [ReviewGradeInput], plus the taskId. */
@Serializable
data class GradeReviewRequest(
    val taskId: String,
    val grade: Int,
    val subject: Subject,
    val lessonTitle: String,
    val lessonText: String,
    val question: String,
    val expectedAnswer: String,
    val criteria: String,
    val sourceQuote: String,
    val answer: String,
    /** Origin SIMILAR. Always sent (false for other items), so the server never has to guess. */
    val similar: Boolean,
    /**
     * English lessons only (CONTRACT.md §19). Null is never sent: the server schema is
     * `z.enum(["VOICE", "TYPED"]).optional()`, which rejects `null`.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val answerSource: GradeAnswerSource? = null,
)
