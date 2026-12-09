package com.dong.homeworkbuddy.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenTextTest {
    @Test
    fun plainTextIsOnePlainPart() {
        val parts = parseSpoken("Lá bàng mùa thu có màu gì?")

        assertEquals(listOf(TextPart.Plain("Lá bàng mùa thu có màu gì?")), parts)
        assertEquals("Lá bàng mùa thu có màu gì?", displayText(parts))
        assertNull(choiceOptions(parts))
    }

    @Test
    fun emptyTextHasNoParts() {
        assertEquals(emptyList<TextPart>(), parseSpoken(""))
        assertEquals("", displayText(emptyList()))
    }

    @Test
    fun mixedEnglishAndListenParts() {
        val parts = parseSpoken("🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời theo mẫu: {en:I get up at ___.}")

        assertEquals(
            listOf(
                TextPart.Plain("🎧 Cô hỏi: "),
                TextPart.Listen("What time do you get up?"),
                TextPart.Plain(" Em trả lời theo mẫu: "),
                TextPart.English("I get up at ___."),
            ),
            parts,
        )
    }

    @Test
    fun displayTextHidesListenAndChoiceParts() {
        val parts = parseSpoken("{chon:Monday|Sunday|Friday} Em nghe được từ nào? {nghe:Monday}")

        assertEquals("Em nghe được từ nào?", displayText(parts))
    }

    @Test
    fun displayTextKeepsEnglishTextAndUsesSingleSpaces() {
        val parts = parseSpoken("Cô hỏi: {nghe:How are you?}  Em đọc: {en:I'm fine.}")

        assertEquals("Cô hỏi: Em đọc: I'm fine.", displayText(parts))
    }

    @Test
    fun speechPartsHaveTheirLanguages() {
        val parts = parseSpoken("Nghe rồi đọc to câu này: {nghe:I get up at six.} {en:I get up at six.} {chon:a|b}")

        assertEquals(
            listOf(
                SpeechPart("Nghe rồi đọc to câu này:", SpokenLang.VI),
                SpeechPart("I get up at six.", SpokenLang.EN),
                SpeechPart("I get up at six.", SpokenLang.EN),
            ),
            speechParts(parts),
        )
    }

    @Test
    fun brokenBracesStayPlainText() {
        listOf(
            "{en:abc",
            "en:abc}",
            "{xx:abc}",
            "{en:}",
            "{nghe:   }",
            "{en:a{b}c}",
        ).forEach { text ->
            assertEquals(text, listOf(TextPart.Plain(text)), parseSpoken(text))
        }
    }

    @Test
    fun aBrokenBraceNextToAGoodOneKeepsBoth() {
        val parts = parseSpoken("{en:abc {en:Monday}")

        assertEquals(listOf(TextPart.Plain("{en:abc "), TextPart.English("Monday")), parts)
    }

    @Test
    fun choiceWithTwoToFourOptions() {
        assertEquals(listOf("on", "in"), choiceOptions(parseSpoken("{chon:on|in}")))
        assertEquals(listOf("on", "in", "at"), choiceOptions(parseSpoken("Chọn: {chon: on | in | at }")))
        assertEquals(listOf("a", "b", "c", "d"), choiceOptions(parseSpoken("{chon:a|b|c|d}")))
    }

    @Test
    fun choiceWithOneOrFiveOptionsOrABlankOptionIsPlainText() {
        listOf("{chon:on}", "{chon:a|b|c|d|e}", "{chon:a||b}").forEach { text ->
            val parts = parseSpoken(text)
            assertNull(text, choiceOptions(parts))
            assertEquals(text, listOf(TextPart.Plain(text)), parts)
        }
    }

    @Test
    fun answerLangIsVietnameseWithAnyVietnameseLetterOrToneMark() {
        assertEquals(SpokenLang.VI, answerLang("thứ Hai"))
        assertEquals(SpokenLang.VI, answerLang("quả táo"))
        assertEquals(SpokenLang.VI, answerLang("đi học"))
        assertEquals(SpokenLang.VI, answerLang("ăn"))
        // Decomposed tone marks (NFD) count too.
        assertEquals(SpokenLang.VI, answerLang("táo"))
        assertEquals(SpokenLang.EN, answerLang("Monday"))
        assertEquals(SpokenLang.EN, answerLang("I get up at *"))
        // Known limit: Vietnamese without tone marks looks like English.
        assertEquals(SpokenLang.EN, answerLang("ba"))
    }

    // The same examples as server/src/shared/english-level.test.ts: both sides must give the same levels.
    @Test
    fun englishLevelMatchesTheServerExamples() {
        assertEquals(1, englishLevel("{chon:Monday|Sunday|Friday} Em nghe được từ nào? {nghe:Monday}", "Monday"))
        assertEquals(2, englishLevel("{en:Monday} nghĩa là gì?", "thứ Hai"))
        assertEquals(3, englishLevel("\"Thứ Hai\" tiếng Anh là từ gì?", "Monday"))
        assertEquals(4, englishLevel("Sắp xếp thành câu: {en:time / it / What / is}", "What time is it"))
        assertEquals(3, englishLevel("{chon:on}", "on"))
        assertEquals(3, englishLevel("{en:abc", "abc"))
        // A no-break space counts as a space on both sides.
        assertEquals(4, englishLevel("q", "Good\u00A0morning teacher"))
    }

    @Test
    fun englishLevelOfOtherShapes() {
        // A choice item is level 1 even with a long answer.
        assertEquals(1, englishLevel("Em chọn: {chon:I'm fine.|I'm nine.}", "I'm fine."))
        // Two English words: still a word item.
        assertEquals(3, englishLevel("Nghe và viết lại: {nghe:ice cream}", "ice cream"))
        // A personal sentence with `*`.
        assertEquals(4, englishLevel("🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời.", "I get up at *"))
    }

    @Test
    fun speakableTextReplacesUnderscoreBlanks() {
        assertEquals("I get up at, .", speakableText("I get up at ___."))
        assertEquals("I play football, Sundays.", speakableText("I play football ___ Sundays."))
        assertEquals("Em điền, vào chỗ trống", speakableText("Em điền ...... vào chỗ trống"))
        assertEquals("Wait, here", speakableText("Wait … here"))
    }

    @Test
    fun speakableTextJoinsALetterHintIntoOnePause() {
        assertEquals("M,", speakableText("M _ _ _ _ _"))
        assertEquals("Gợi ý: M,", speakableText("Gợi ý: M _ _ _ _ _"))
    }

    @Test
    fun speakableTextReadsWordsToOrderWithoutSlash() {
        assertEquals("time, it, What, is", speakableText("time / it / What / is"))
    }

    @Test
    fun speakableTextKeepsNormalText() {
        assertEquals("What time is it?", speakableText("What time is it?"))
        assertEquals("Đúng rồi! Em giỏi quá.", speakableText("  Đúng rồi!   Em giỏi quá.  "))
        assertEquals("1/2", speakableText("1/2"))
    }

    @Test
    fun speakableTextIsEmptyWhenOnlyBlanksAreLeft() {
        assertEquals("", speakableText("___"))
        assertEquals("", speakableText(" _ _ _ "))
        assertEquals("is my friend.", speakableText("___ is my friend."))
    }
}
