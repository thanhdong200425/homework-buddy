package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.ai.QuestionType

/** The subject name of a check question, for parent mode. The server has its own copy (notify/texts.ts). */
fun subjectName(type: QuestionType): String = when (type) {
    QuestionType.ARITHMETIC, QuestionType.FILL_BLANK, QuestionType.COMPARE, QuestionType.WORD_PROBLEM -> "Toán"
    QuestionType.READING -> "Tiếng Việt"
    QuestionType.OTHER -> "Bài tập"
}
