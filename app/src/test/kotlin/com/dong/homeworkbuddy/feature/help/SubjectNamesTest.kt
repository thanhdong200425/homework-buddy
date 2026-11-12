package com.dong.homeworkbuddy.feature.help

import com.dong.homeworkbuddy.core.ai.QuestionType
import org.junit.Assert.assertEquals
import org.junit.Test

class SubjectNamesTest {
    @Test
    fun subjectFollowsQuestionType() {
        assertEquals("Toán", subjectName(QuestionType.ARITHMETIC))
        assertEquals("Toán", subjectName(QuestionType.FILL_BLANK))
        assertEquals("Toán", subjectName(QuestionType.COMPARE))
        assertEquals("Toán", subjectName(QuestionType.WORD_PROBLEM))
        assertEquals("Tiếng Việt", subjectName(QuestionType.READING))
        assertEquals("Bài tập", subjectName(QuestionType.OTHER))
    }
}
