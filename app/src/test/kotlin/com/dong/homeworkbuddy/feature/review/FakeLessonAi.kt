package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.ExtractedItem
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonAi
import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.ReviewGrade
import com.dong.homeworkbuddy.core.ai.ReviewGradeInput
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CompletableDeferred

/**
 * A fake [LessonAi]: returns the next queued result and records each call.
 * [extractGate]: when set, extractLesson waits for it. Tests use it to act while Claude is "reading".
 * [extractLessonIds]: the lessonId of each extractLesson call (kept apart, so [ExtractCall] stays the same).
 */
class FakeLessonAi : LessonAi {
    data class ExtractCall(val pageCount: Int, val grade: Int)

    val extracts = ArrayDeque<AppResult<LessonExtract>>()
    val grades = ArrayDeque<AppResult<ReviewGrade>>()
    val extractCalls = mutableListOf<ExtractCall>()
    val extractLessonIds = mutableListOf<String>()
    val extractPages = mutableListOf<List<PreparedImage>>()
    val gradeCalls = mutableListOf<ReviewGradeInput>()
    var extractGate: CompletableDeferred<Unit>? = null

    override suspend fun extractLesson(
        lessonId: String,
        pages: List<PreparedImage>,
        grade: Int,
    ): AppResult<LessonExtract> {
        extractCalls += ExtractCall(pages.size, grade)
        extractLessonIds += lessonId
        extractPages += pages
        extractGate?.await()
        return extracts.removeFirstOrNull() ?: error("FakeLessonAi has no extract result left")
    }

    override suspend fun gradeReview(input: ReviewGradeInput): AppResult<ReviewGrade> {
        gradeCalls += input
        return grades.removeFirstOrNull() ?: error("FakeLessonAi has no grade result left")
    }

    fun enqueueGrade(verdict: Verdict, message: String = "", reason: String = "") {
        grades.addLast(AppResult.Ok(ReviewGrade(verdict, message, reason)))
    }

    companion object {
        const val SOURCE_TEXT = "Bài 1: Cây bàng\nGiữa sân trường em có một cây bàng rất to.\n" +
            "Mùa thu, lá bàng chuyển sang màu đỏ."

        fun item(
            question: String = "Lá bàng mùa thu có màu gì?",
            answer: String = "Màu đỏ.",
            quote: String = "Mùa thu, lá bàng chuyển sang màu đỏ.",
            origin: ReviewOrigin = ReviewOrigin.GENERATED,
            id: String = "",
        ) = ExtractedItem(
            question = question,
            answer = answer,
            hint = "Em nhớ lại đoạn nói về mùa thu nhé.",
            criteria = "Nói được màu đỏ.",
            sourceQuote = quote,
            origin = origin,
            id = id,
        )

        fun extract(
            items: List<ExtractedItem> = listOf(item()),
            quality: ImageQuality = ImageQuality.CLEAR,
            sourceText: String = SOURCE_TEXT,
            title: String = "Bài 1: Cây bàng",
        ) = LessonExtract(
            imageQuality = quality,
            subject = Subject.TIENG_VIET,
            title = title,
            sourceText = sourceText,
            items = items,
        )

        fun unreadable() = extract(items = emptyList(), quality = ImageQuality.UNREADABLE, sourceText = "", title = "")
    }
}
