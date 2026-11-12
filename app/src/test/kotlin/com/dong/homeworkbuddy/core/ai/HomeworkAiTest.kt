package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeworkAiTest {
    private val prompts = PromptSource { name -> File("src/main/assets/prompts/$name.md").readText() }
    private val image = PreparedImage(base64 = "AAAA", width = 10, height = 10)

    private val readJson = """
        {"imageQuality":"CLEAR","passageText":"","questions":[
          {"label":"Bài 1a","type":"ARITHMETIC","taskText":"27 + 18 = ?","answerLines":["27 + 18 = 35"],
           "math":{"left":"27","op":"+","right":"18","result":"35","blank":"RESULT"},"unsure":[]}]}
    """.trimIndent()

    private val extractJson = """
        {"imageQuality":"CLEAR","subject":"TIENG_VIET","title":"Bài 1: Cây bàng",
         "sourceText":"Mùa thu, lá bàng chuyển sang màu đỏ.","items":[
          {"question":"Mùa thu lá bàng màu gì?","answer":"Màu đỏ.","hint":"Đoạn nói về mùa thu.",
           "criteria":"Nói được màu đỏ.","sourceQuote":"Mùa thu, lá bàng chuyển sang màu đỏ.","origin":"BOOK"}]}
    """.trimIndent()

    private fun reviewInput() = ReviewGradeInput(
        grade = 2,
        subject = Subject.TU_NHIEN_XA_HOI,
        lessonTitle = "Bài 3: Cây xanh",
        lessonText = "Cây xanh cho bóng mát. Cây cần nước, ánh sáng và không khí.",
        question = "Cây cần gì để sống?",
        expectedAnswer = "Nước, ánh sáng và không khí.",
        criteria = "Có nước và ánh sáng.",
        sourceQuote = "Cây cần nước, ánh sáng và không khí.",
        answer = "cay can nuoc va anh sang",
    )

    @Test
    fun noApiKeyGivesMissingConfig() = runTest {
        val ai = HomeworkAi(ai = null, prompts = prompts)
        assertEquals(AppResult.Error(AppError.MissingConfig), ai.read(emptyList(), listOf(image), grade = 2))
        assertEquals(AppResult.Error(AppError.MissingConfig), ai.grade(2, QuestionType.READING, "", "", "x"))
    }

    @Test
    fun readSendsTaskImagesFirstAndDecodes() = runTest {
        val fake = FakeStructuredAi(listOf(readJson))
        val ai = HomeworkAi(ai = fake, prompts = prompts)

        val result = ai.read(taskImages = listOf(image), answerImages = listOf(image, image), grade = 2)

        val read = (result as AppResult.Ok).value
        assertEquals("35", read.questions.single().math.result)
        val request = fake.requests.single()
        assertEquals(AiCallKind.READ, request.kind)
        assertEquals(3, request.imageCount)
        assertTrue(request.text.contains("1 ảnh đầu"))
        assertTrue(request.text.contains("2 ảnh sau"))
        assertTrue(request.system.contains("Bạn là AI"))
        assertEquals(JsonSchemas.read, request.schema)
        assertEquals(AiEffort.LOW, request.effort)
    }

    @Test
    fun gradeSendsNoImageAndDecodes() = runTest {
        val fake = FakeStructuredAi(
            listOf(
                """{"verdict":"INCORRECT","messageForKid":"Em xem lại nhé.","hints":["a","b","c"],"cannotGradeReason":""}""",
            ),
        )
        val ai = HomeworkAi(ai = fake, prompts = prompts)

        val result = ai.grade(4, QuestionType.WORD_PROBLEM, "Có 5 quả...", "", "5 + 3 = 9 quả")

        assertEquals(Verdict.INCORRECT, (result as AppResult.Ok).value.verdict)
        assertEquals(0, fake.requests.single().imageCount)
        assertEquals(JsonSchemas.grade, fake.requests.single().schema)
    }

    @Test
    fun noApiKeyGivesMissingConfigForLessonCalls() = runTest {
        val ai = HomeworkAi(ai = null, prompts = prompts)
        assertEquals(AppResult.Error(AppError.MissingConfig), ai.extractLesson(listOf(image), grade = 2))
        assertEquals(AppResult.Error(AppError.MissingConfig), ai.gradeReview(reviewInput()))
    }

    @Test
    fun extractLessonSendsAllPagesAndDecodes() = runTest {
        val fake = FakeStructuredAi(listOf(extractJson))
        val ai = HomeworkAi(ai = fake, prompts = prompts)

        val result = ai.extractLesson(listOf(image, image, image), grade = 4)

        val lesson = (result as AppResult.Ok).value
        assertEquals(Subject.TIENG_VIET, lesson.subject)
        assertEquals("Bài 1: Cây bàng", lesson.title)
        assertEquals(ReviewOrigin.BOOK, lesson.items.single().origin)
        val request = fake.requests.single()
        assertEquals(AiCallKind.EXTRACT_LESSON, request.kind)
        assertEquals(3, request.imageCount)
        assertEquals(LessonJsonSchemas.extract, request.schema)
        assertEquals(AiEffort.LOW, request.effort)
        assertEquals(16_000L, request.maxTokens)
        assertTrue(request.system.contains("Bạn là AI"))
        assertTrue(request.text.contains("3 ảnh"))
        assertTrue(request.text.contains("Em học lớp 4"))
        assertFalse(request.text.contains("{{"))
    }

    @Test
    fun gradeReviewSendsNoImageAndFillsEveryField() = runTest {
        val fake = FakeStructuredAi(
            listOf("""{"verdict":"CANNOT_GRADE","messageForKid":"Mình chưa chấm.","cannotGradeReason":"AN TOÀN: x"}"""),
        )
        val ai = HomeworkAi(ai = fake, prompts = prompts)

        val result = ai.gradeReview(reviewInput())

        val grade = (result as AppResult.Ok).value
        assertEquals(Verdict.CANNOT_GRADE, grade.verdict)
        assertEquals("AN TOÀN: x", grade.cannotGradeReason)
        val request = fake.requests.single()
        assertEquals(AiCallKind.GRADE_REVIEW, request.kind)
        assertEquals(0, request.imageCount)
        assertEquals(LessonJsonSchemas.reviewGrade, request.schema)
        assertEquals(AiEffort.LOW, request.effort)
        assertEquals(3_000L, request.maxTokens)
        assertTrue(request.system.contains("Bạn là AI"))
        for (part in listOf(
            "Lớp: 2",
            "Môn: Tự nhiên và Xã hội",
            "Bài: Bài 3: Cây xanh",
            "<cau_hoi>Cây cần gì để sống?</cau_hoi>",
            "<dap_an>Nước, ánh sáng và không khí.</dap_an>",
            "<tieu_chi>Có nước và ánh sáng.</tieu_chi>",
            "<trich_dan>Cây cần nước, ánh sáng và không khí.</trich_dan>",
            "cay can nuoc va anh sang",
            "Cây xanh cho bóng mát.",
        )) {
            assertTrue("Missing: $part", request.text.contains(part))
        }
        assertFalse(request.text.contains("{{"))
    }

    @Test
    fun errorsPassThrough() = runTest {
        val ai = HomeworkAi(ai = FakeStructuredAi(listOf(AppError.RateLimited)), prompts = prompts)
        assertEquals(AppResult.Error(AppError.RateLimited), ai.read(emptyList(), listOf(image), grade = 2))
    }
}
