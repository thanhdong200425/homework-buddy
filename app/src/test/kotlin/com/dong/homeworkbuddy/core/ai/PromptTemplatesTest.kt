package com.dong.homeworkbuddy.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PromptTemplatesTest {
    // Unit tests run with the module folder as the working directory.
    private fun asset(name: String): String = File("src/main/assets/prompts/$name.md").readText()

    @Test
    fun fillReplacesAllPlaceholders() {
        assertEquals(
            "Lớp 2, Bài 1",
            PromptTemplates.fill(
                "Lớp {{GRADE}}, {{LABEL}}",
                mapOf(
                    "GRADE" to "2",
                    "LABEL" to "Bài 1",
                ),
            ),
        )
    }

    @Test(expected = IllegalStateException::class)
    fun fillFailsOnMissingValue() {
        PromptTemplates.fill("Lớp {{GRADE}}", emptyMap())
    }

    @Test
    fun readPromptHasNoPlaceholderLeft() {
        val text = PromptTemplates.read(asset(PromptNames.READ), taskCount = 1, answerCount = 2, grade = 4)
        assertFalse(text.contains("{{"))
        assertTrue(text.contains("Em học lớp 4"))
    }

    @Test
    fun readSinglePromptHasNoPlaceholderLeft() {
        val text = PromptTemplates.readSingle(
            asset(PromptNames.READ_SINGLE),
            "Bài 2a",
            QuestionType.READING,
            "",
            grade = 2,
        )
        assertFalse(text.contains("{{"))
        assertTrue(text.contains("Đề: (không có)"))
    }

    @Test
    fun gradePromptHasNoPlaceholderLeft() {
        val text = PromptTemplates.grade(
            asset(PromptNames.GRADE),
            2,
            QuestionType.WORD_PROBLEM,
            "Có 5 quả cam...",
            "",
            "5 + 3 = 8 quả",
        )
        assertFalse(text.contains("{{"))
        assertTrue(text.contains("Câu trả lời của em: 5 + 3 = 8 quả"))
    }

    @Test
    fun extractLessonPromptHasNoPlaceholderLeft() {
        val text = PromptTemplates.extractLesson(asset(PromptNames.EXTRACT_LESSON), pageCount = 2, grade = 2)
        assertFalse(text.contains("{{"))
        assertTrue(text.contains("- 2 ảnh: các trang in"))
        assertTrue(text.contains("Em học lớp 2"))
        // Every value Claude may return is explained in the prompt.
        Subject.entries.forEach { assertTrue(it.name, text.contains(it.name)) }
        listOf("CLEAR", "BLURRY", "UNREADABLE", "BOOK", "GENERATED", "sourceQuote", "[tên]").forEach {
            assertTrue(it, text.contains(it))
        }
        assertFalse(text.contains("PARENT"))
    }

    @Test
    fun gradeReviewPromptHasNoPlaceholderLeft() {
        val input = ReviewGradeInput(
            grade = 4,
            subject = Subject.KHOA_HOC,
            lessonTitle = "Bài 2: Nước",
            lessonText = "Nước có ở sông, hồ và biển.",
            question = "Nước có ở đâu?",
            expectedAnswer = "Ở sông, hồ và biển.",
            criteria = "Nêu được ít nhất một nơi.",
            sourceQuote = "Nước có ở sông, hồ và biển.",
            answer = "o song",
        )

        val text = PromptTemplates.gradeReview(asset(PromptNames.GRADE_REVIEW), input)

        assertFalse(text.contains("{{"))
        assertTrue(text.contains("Môn: Khoa học"))
        assertTrue(text.contains("<cau_tra_loi_cua_em>\no song\n</cau_tra_loi_cua_em>"))
        assertTrue(text.contains("<bai_hoc>\nNước có ở sông, hồ và biển.\n</bai_hoc>"))
        assertTrue(text.contains("\"AN TOÀN:\""))
    }

    @Test
    fun gradeReviewPromptMarksEmptyFields() {
        val input = ReviewGradeInput(4, Subject.KHAC, "", "", "Câu hỏi?", "Đáp án.", "", "", answer = " ")

        val text = PromptTemplates.gradeReview(asset(PromptNames.GRADE_REVIEW), input)

        assertTrue(text.contains("Bài: (không có)"))
        assertTrue(text.contains("<tieu_chi>(không có)</tieu_chi>"))
        assertTrue(text.contains("(em chưa trả lời)"))
    }

    @Test
    fun answerThatLooksLikeAPlaceholderStaysAsText() {
        val input = ReviewGradeInput(2, Subject.TOAN, "t", "x", "q", "a", "c", "s", answer = "{{QUESTION}} \$1")

        val text = PromptTemplates.gradeReview(asset(PromptNames.GRADE_REVIEW), input)

        assertTrue(text.contains("<cau_tra_loi_cua_em>\n{{QUESTION}} \$1\n</cau_tra_loi_cua_em>"))
    }

    @Test
    fun systemPromptExists() {
        assertTrue(asset(PromptNames.SYSTEM).contains("Bạn là AI, không phải người"))
    }
}
