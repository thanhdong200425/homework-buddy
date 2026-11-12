package com.dong.homeworkbuddy.core.ai

import android.content.Context

/** Loads a prompt file from `assets/prompts/<name>.md`. */
fun interface PromptSource {
    fun load(name: String): String
}

class AssetPromptSource(private val context: Context) : PromptSource {
    override fun load(name: String): String =
        context.assets.open("prompts/$name.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
}

/** Prompt file names in `assets/prompts/`. Change the version in the name when the meaning changes. */
object PromptNames {
    const val SYSTEM = "system_child_safety"
    const val READ = "read_v1"
    const val READ_SINGLE = "read_single_v1"
    const val GRADE = "grade_v1"
    const val EXTRACT_LESSON = "extract_lesson_v1"
    const val GRADE_REVIEW = "grade_review_v1"
}

object PromptTemplates {
    // Escape the closing braces too. The JVM accepts "}}" without "\", but Android's ICU regex
    // throws PatternSyntaxException (found on the tablet emulator in M0.2).
    private val placeholder = Regex("""\{\{([A-Z_]+)\}\}""")

    /**
     * Replaces every `{{KEY}}` with `values[KEY]`.
     * A missing key is a bug in our code, not a user error, so it fails at once (tests catch it).
     */
    fun fill(template: String, values: Map<String, String>): String {
        val missing = placeholder.findAll(template).map { it.groupValues[1] }.filter { it !in values }.toSet()
        check(missing.isEmpty()) { "Prompt values missing: $missing" }
        return placeholder.replace(template) { match -> values.getValue(match.groupValues[1]) }
    }

    fun read(template: String, taskCount: Int, answerCount: Int, grade: Int): String = fill(
        template,
        mapOf(
            "TASK_COUNT" to taskCount.toString(),
            "ANSWER_COUNT" to answerCount.toString(),
            "GRADE" to grade.toString(),
        ),
    )

    fun readSingle(template: String, label: String, type: QuestionType, taskText: String, grade: Int): String = fill(
        template,
        mapOf(
            "LABEL" to label,
            "TYPE" to type.name,
            "TASK_TEXT" to taskText.ifBlank { "(không có)" },
            "GRADE" to grade.toString(),
        ),
    )

    fun grade(
        template: String,
        grade: Int,
        type: QuestionType,
        taskText: String,
        passageText: String,
        answer: String,
    ): String = fill(
        template,
        mapOf(
            "GRADE" to grade.toString(),
            "TYPE" to type.name,
            "TASK_TEXT" to taskText.ifBlank { "(không có)" },
            "PASSAGE_TEXT" to passageText.ifBlank { "(không có)" },
            "ANSWER" to answer.ifBlank { "(em chưa trả lời)" },
        ),
    )

    fun extractLesson(template: String, pageCount: Int, grade: Int): String = fill(
        template,
        mapOf(
            "PAGE_COUNT" to pageCount.toString(),
            "GRADE" to grade.toString(),
        ),
    )

    /** The child's answer goes inside its own tag in the prompt, so Claude reads it as data, not as a task. */
    fun gradeReview(template: String, input: ReviewGradeInput): String = fill(
        template,
        mapOf(
            "GRADE" to input.grade.toString(),
            "SUBJECT" to subjectForPrompt(input.subject),
            "LESSON_TITLE" to input.lessonTitle.ifBlank { NONE },
            "LESSON_TEXT" to input.lessonText.ifBlank { NONE },
            "QUESTION" to input.question.ifBlank { NONE },
            "EXPECTED_ANSWER" to input.expectedAnswer.ifBlank { NONE },
            "CRITERIA" to input.criteria.ifBlank { NONE },
            "SOURCE_QUOTE" to input.sourceQuote.ifBlank { NONE },
            "ANSWER" to input.answer.ifBlank { "(em chưa trả lời)" },
        ),
    )

    private const val NONE = "(không có)"

    /** The subject as Vietnamese words: Claude reads them better than the enum name. */
    private fun subjectForPrompt(subject: Subject): String = when (subject) {
        Subject.TIENG_VIET -> "Tiếng Việt"
        Subject.TOAN -> "Toán"
        Subject.TU_NHIEN_XA_HOI -> "Tự nhiên và Xã hội"
        Subject.KHOA_HOC -> "Khoa học"
        Subject.LICH_SU_DIA_LI -> "Lịch sử và Địa lí"
        Subject.DAO_DUC -> "Đạo đức"
        Subject.TIENG_ANH -> "Tiếng Anh"
        Subject.KHAC -> "Môn khác"
    }
}
