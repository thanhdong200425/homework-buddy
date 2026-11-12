package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.feature.review.FakeLessonAi.Companion.extract
import com.dong.homeworkbuddy.feature.review.FakeLessonAi.Companion.item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

class LessonGroundingTest {
    private val text = "Bài 1: Cây bàng\nGiữa sân trường em có một cây bàng rất to.\n" +
        "Mùa hè, tán lá bàng xòe rộng như một chiếc ô khổng lồ.\nMùa thu, lá bàng chuyển sang màu đỏ."

    @Test
    fun exactQuoteIsKept() {
        val items = listOf(item(quote = "Mùa thu, lá bàng chuyển sang màu đỏ."))

        assertEquals(items, LessonGrounding.groundedItems(extract(items, sourceText = text)))
    }

    @Test
    fun quoteWithOtherSpacingCaseAndPunctuationIsFound() {
        val items = listOf(
            item(quote = "mùa THU   lá bàng chuyển sang màu đỏ"),
            item(quote = "  Giữa sân trường em có một cây bàng rất to … "),
            // The quote runs over a line break in the text.
            item(quote = "rất to. Mùa hè, tán lá"),
        )

        assertEquals(3, LessonGrounding.groundedItems(extract(items, sourceText = text)).size)
    }

    @Test
    fun inventedQuoteIsDropped() {
        val kept = item(question = "Cây bàng ở đâu?", quote = "Giữa sân trường em có một cây bàng rất to.")
        val invented = item(question = "Cây bàng cao bao nhiêu?", quote = "Cây bàng cao mười mét.")

        assertEquals(listOf(kept), LessonGrounding.groundedItems(extract(listOf(invented, kept), sourceText = text)))
    }

    @Test
    fun wrongToneMarkIsNotTheSameWord() {
        // "mau do" without tone marks is other words in Vietnamese, so it is not support for the answer.
        val items = listOf(item(quote = "Mùa thu, lá bàng chuyển sang mau do."))

        assertTrue(LessonGrounding.groundedItems(extract(items, sourceText = text)).isEmpty())
    }

    @Test
    fun decomposedDiacriticsMatchPrecomposedText() {
        // The same words, but each tone mark is a separate combining character (NFD).
        val decomposed = Normalizer.normalize("Mùa thu, lá bàng chuyển sang màu đỏ.", Normalizer.Form.NFD)
        val items = listOf(item(quote = decomposed))

        assertEquals(1, LessonGrounding.groundedItems(extract(items, sourceText = text)).size)
        assertEquals(
            LessonGrounding.normalize("Chuyển sang MÀU ĐỎ"),
            LessonGrounding.normalize(Normalizer.normalize("chuyển sang màu đỏ", Normalizer.Form.NFD)),
        )
    }

    @Test
    fun partOfAWordIsNotAMatch() {
        // "àng chuyển" is inside "bàng chuyển", but it does not start at a whole word.
        val items = listOf(item(quote = "àng chuyển sang màu đỏ"))

        assertTrue(LessonGrounding.groundedItems(extract(items, sourceText = text)).isEmpty())
    }

    @Test
    fun blankQuestionAnswerOrQuoteIsDropped() {
        val items = listOf(
            item(question = "  "),
            item(answer = ""),
            item(quote = " "),
            item(quote = "…!?"),
            item(),
        )

        assertEquals(listOf(item()), LessonGrounding.groundedItems(extract(items, sourceText = text)))
    }

    @Test
    fun keepsAtMostEightItemsInOrder() {
        val items = List(10) { item(question = "Câu $it") }

        val kept = LessonGrounding.groundedItems(extract(items, sourceText = text))

        assertEquals((0 until 8).map { "Câu $it" }, kept.map { it.question })
    }

    @Test
    fun groundKeepsTheOtherFields() {
        val lesson = extract(listOf(item(), item(quote = "Không có trong bài.")), sourceText = text)

        val grounded = LessonGrounding.ground(lesson)

        assertEquals(lesson.copy(items = listOf(item())), grounded)
    }

    @Test
    fun normalizeKeepsLettersAndDigitsOnly() {
        assertEquals("bài 5 em có xinh tươi không", LessonGrounding.normalize("  Bài 5: Em có xinh tươi không?! "))
        assertEquals("", LessonGrounding.normalize(" ... "))
    }
}
