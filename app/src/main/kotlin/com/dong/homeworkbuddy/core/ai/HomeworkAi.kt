package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.serialization.json.Json

/**
 * The homework tasks we ask Claude to do: read a page, read one fixed answer, grade one answer,
 * and for M3 read a lesson and grade one review answer ([LessonAi]).
 * It builds the prompts and the schemas, so screens and repositories never touch prompt text.
 *
 * [ai] is null when there is no API key in local.properties. Then every call returns MissingConfig.
 */
class HomeworkAi(
    private val ai: StructuredAi?,
    private val prompts: PromptSource,
    private val json: Json = Json { ignoreUnknownKeys = true },
    // LOW until the eval in M0.4 says otherwise. See DECISIONS.md.
    private val readEffort: AiEffort = AiEffort.LOW,
    private val gradeEffort: AiEffort = AiEffort.LOW,
    // M3: no eval yet, so the same start value as M1.
    private val lessonEffort: AiEffort = AiEffort.LOW,
) : LessonAi {
    private val system: String by lazy { prompts.load(PromptNames.SYSTEM) }

    /** Reads the task pages and the answer pages. Task images come first, as the prompt says. */
    suspend fun read(
        taskImages: List<PreparedImage>,
        answerImages: List<PreparedImage>,
        grade: Int,
    ): AppResult<ReadResult> {
        val client = ai ?: return AppResult.Error(AppError.MissingConfig)
        val text = PromptTemplates.read(prompts.load(PromptNames.READ), taskImages.size, answerImages.size, grade)
        return client.structured(
            kind = AiCallKind.READ,
            system = system,
            images = taskImages + answerImages,
            text = text,
            schema = JsonSchemas.read,
            effort = readEffort,
            maxTokens = READ_MAX_TOKENS,
            decode = { json.decodeFromString<ReadResult>(it) },
        )
    }

    /** Reads one answer that the child fixed in the notebook and photographed again. */
    suspend fun readSingle(
        answerImage: PreparedImage,
        label: String,
        type: QuestionType,
        taskText: String,
        grade: Int,
    ): AppResult<ReadResult> {
        val client = ai ?: return AppResult.Error(AppError.MissingConfig)
        val text = PromptTemplates.readSingle(prompts.load(PromptNames.READ_SINGLE), label, type, taskText, grade)
        return client.structured(
            kind = AiCallKind.READ_SINGLE,
            system = system,
            images = listOf(answerImage),
            text = text,
            schema = JsonSchemas.read,
            effort = readEffort,
            maxTokens = READ_SINGLE_MAX_TOKENS,
            decode = { json.decodeFromString<ReadResult>(it) },
        )
    }

    /** Grades one answer that the child has confirmed. No image: the confirmed text is the input. */
    suspend fun grade(
        grade: Int,
        type: QuestionType,
        taskText: String,
        passageText: String,
        answer: String,
    ): AppResult<GradeResult> {
        val client = ai ?: return AppResult.Error(AppError.MissingConfig)
        val text = PromptTemplates.grade(prompts.load(PromptNames.GRADE), grade, type, taskText, passageText, answer)
        return client.structured(
            kind = AiCallKind.GRADE,
            system = system,
            images = emptyList(),
            text = text,
            schema = JsonSchemas.grade,
            effort = gradeEffort,
            maxTokens = GRADE_MAX_TOKENS,
            decode = { json.decodeFromString<GradeResult>(it) },
        )
    }

    /** Reads 1–4 printed book pages of one lesson. Pages go in the order the child took them. */
    override suspend fun extractLesson(pages: List<PreparedImage>, grade: Int): AppResult<LessonExtract> {
        val client = ai ?: return AppResult.Error(AppError.MissingConfig)
        val text = PromptTemplates.extractLesson(prompts.load(PromptNames.EXTRACT_LESSON), pages.size, grade)
        return client.structured(
            kind = AiCallKind.EXTRACT_LESSON,
            system = system,
            images = pages,
            text = text,
            schema = LessonJsonSchemas.extract,
            effort = lessonEffort,
            maxTokens = EXTRACT_LESSON_MAX_TOKENS,
            decode = { json.decodeFromString<LessonExtract>(it) },
        )
    }

    /** Grades one review answer. No image: the lesson text and the item are the input. */
    override suspend fun gradeReview(input: ReviewGradeInput): AppResult<ReviewGrade> {
        val client = ai ?: return AppResult.Error(AppError.MissingConfig)
        val text = PromptTemplates.gradeReview(prompts.load(PromptNames.GRADE_REVIEW), input)
        return client.structured(
            kind = AiCallKind.GRADE_REVIEW,
            system = system,
            images = emptyList(),
            text = text,
            schema = LessonJsonSchemas.reviewGrade,
            effort = lessonEffort,
            maxTokens = GRADE_REVIEW_MAX_TOKENS,
            decode = { json.decodeFromString<ReviewGrade>(it) },
        )
    }

    private companion object {
        // Thinking tokens count inside max_tokens, so leave room above the JSON size.
        const val READ_MAX_TOKENS = 12_000L
        const val READ_SINGLE_MAX_TOKENS = 6_000L
        const val GRADE_MAX_TOKENS = 4_000L

        // Up to 4 pages of copied text (about 2,000 words) plus up to 8 items, plus thinking.
        const val EXTRACT_LESSON_MAX_TOKENS = 16_000L

        // The answer is 3 short fields. The lesson text is input, so it does not count here.
        const val GRADE_REVIEW_MAX_TOKENS = 3_000L
    }
}
