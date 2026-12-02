package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.feature.review.AnswerSource.CHOICE
import com.dong.homeworkbuddy.feature.review.AnswerSource.TYPED
import com.dong.homeworkbuddy.feature.review.AnswerSource.VOICE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishAnswerTest {
    @Test
    fun normalizeIgnoresCaseSpacesPunctuationAndQuotes() {
        assertEquals("what time is it", EnglishAnswer.normalize("  What   time is it? "))
        assertEquals("i am fine thank you", EnglishAnswer.normalize("\"I'm fine, thank you!\""))
        assertEquals("i am fine", EnglishAnswer.normalize("I’m fine."))
        // No-break space from a pasted text.
        assertEquals("good morning", EnglishAnswer.normalize("Good\u00A0morning"))
    }

    @Test
    fun exactMatchAfterNormalizing() {
        assertTrue(EnglishAnswer.matches("monday", "Monday", TYPED))
        assertTrue(EnglishAnswer.matches("What time is it", "What time is it?", TYPED))
        assertTrue(EnglishAnswer.matches("  i GET up at six o'clock ", "I get up at six o'clock.", VOICE))
    }

    @Test
    fun blankAnswerNeverMatches() {
        assertFalse(EnglishAnswer.matches("  ", "Monday", TYPED))
        assertFalse(EnglishAnswer.matches("?!", "*", TYPED))
    }

    @Test
    fun alternativesWithPipe() {
        assertTrue(EnglishAnswer.matches("on Monday", "Monday|On Monday", TYPED))
        assertTrue(EnglishAnswer.matches("monday", "Monday | On Monday", TYPED))
        assertFalse(EnglishAnswer.matches("Sunday", "Monday|On Monday", TYPED))
    }

    @Test
    fun oneWrongLetterTypedIsNoMatch() {
        assertFalse(EnglishAnswer.matches("Mondai", "Monday", TYPED))
        assertFalse(EnglishAnswer.matches("What tim is it", "What time is it", TYPED))
    }

    @Test
    fun wildcardMatchesOneOrMoreWords() {
        val expected = "I'm * years old"
        assertTrue(EnglishAnswer.isPersonal(expected))
        assertTrue(EnglishAnswer.matches("I'm nine years old", expected, TYPED))
        assertTrue(EnglishAnswer.matches("im 9 years old", expected, TYPED))
        assertTrue(EnglishAnswer.matches("I'm nine and a half years old", expected, VOICE))
        assertFalse(EnglishAnswer.matches("I am fine", expected, TYPED))
        assertFalse(EnglishAnswer.matches("I am fine", expected, VOICE))
        // `*` needs at least one word.
        assertFalse(EnglishAnswer.matches("I'm years old", expected, TYPED))
    }

    @Test
    fun severalWildcards() {
        val expected = "I get up at * I go to school at * I go to bed at *"
        assertTrue(
            EnglishAnswer.matches(
                "I get up at six. I go to school at seven. I go to bed at nine o'clock.",
                expected,
                TYPED,
            ),
        )
        assertFalse(EnglishAnswer.matches("I get up at six. I go to school at seven.", expected, TYPED))
    }

    @Test
    fun wildcardAtTheEnd() {
        assertTrue(EnglishAnswer.matches("I get up at six o'clock", "I get up at *", VOICE))
        assertFalse(EnglishAnswer.matches("I get up at", "I get up at *", TYPED))
    }

    @Test
    fun isPersonalOnlyWithAStar() {
        assertFalse(EnglishAnswer.isPersonal("Monday"))
        assertFalse(EnglishAnswer.isPersonal("Monday|On Monday"))
    }

    @Test
    fun voiceIgnoresArticlesAndSplitWords() {
        // The recognizer split "o'clock".
        assertTrue(EnglishAnswer.matches("I get up at six o clock", "I get up at six o'clock", VOICE))
        // "a" dropped.
        assertTrue(EnglishAnswer.matches("I have big dog", "I have a big dog", VOICE))
        // A missing word that is not an article: the AI decides.
        assertFalse(EnglishAnswer.matches("What time it", "What time is it", VOICE))
        // Words in the wrong order do not count.
        assertFalse(EnglishAnswer.matches("dog big a have I", "I have a big dog", VOICE))
    }

    @Test
    fun voiceNeverAcceptsAWrongOrSwappedWord() {
        assertFalse(EnglishAnswer.matches("It is under the table", "It is on the table", VOICE))
        assertFalse(EnglishAnswer.matches("I go to school at eight o'clock", "I go to school at seven o'clock", VOICE))
        assertFalse(EnglishAnswer.matches("What you do do on Sundays", "What do you do on Sundays", VOICE))
    }

    @Test
    fun voiceRulesAreOnlyForVoice() {
        assertFalse(EnglishAnswer.matches("I get up at six o clock", "I get up at six o'clock", TYPED))
        assertFalse(EnglishAnswer.matches("I have big dog", "I have a big dog", CHOICE))
    }

    @Test
    fun shortFormsEqualLongForms() {
        assertTrue(EnglishAnswer.matches("I am nine years old", "I'm * years old", TYPED))
        assertTrue(EnglishAnswer.matches("It is eight thirty", "It's eight thirty", VOICE))
        assertTrue(EnglishAnswer.matches("what's the time", "What is the time", TYPED))
        assertTrue(EnglishAnswer.matches("I dont like it", "I don't like it", TYPED))
        // "its" is also a real word, so it is not made long.
        assertFalse(EnglishAnswer.matches("Its eight thirty", "It's eight thirty", TYPED))
    }

    @Test
    fun templateBlanksAreNotAnAnswer() {
        assertFalse(EnglishAnswer.matches("I get up at ___", "I get up at *", TYPED))
        assertFalse(EnglishAnswer.matches("I get up at ___.", "I get up at *", VOICE))
        assertFalse(EnglishAnswer.matches("I'm ___ years old", "I'm * years old", TYPED))
    }

    @Test
    fun vietnameseExpectedDropsMeaningPrefix() {
        assertTrue(EnglishAnswer.matches("thứ hai", "thứ Hai", VOICE))
        assertTrue(EnglishAnswer.matches("nghĩa là thứ Hai", "thứ Hai", VOICE))
        assertTrue(EnglishAnswer.matches("là thứ hai", "thứ Hai", TYPED))
        assertTrue(EnglishAnswer.matches("thứ hai", "nghĩa là thứ Hai", TYPED))
        // Decomposed tone marks from some keyboards (NFD) still match.
        assertTrue(EnglishAnswer.matches("quả táo", "quả táo", TYPED))
        // Another way to say it: the AI decides, so no local match.
        assertFalse(EnglishAnswer.matches("trái táo", "quả táo", VOICE))
    }

    @Test
    fun wrongLanguageOnlyForAnEnglishExpectedAnswer() {
        assertTrue(EnglishAnswer.isWrongLanguage("bây giờ là ba giờ mười lăm", "It's three fifteen."))
        assertTrue(EnglishAnswer.isWrongLanguage("tôi chín tuổi", "I'm * years old"))
        // English answer, or a Vietnamese expected answer: the normal rules decide.
        assertFalse(EnglishAnswer.isWrongLanguage("it's three fifty", "It's three fifteen."))
        assertFalse(EnglishAnswer.isWrongLanguage("Monday", "thứ Hai"))
        assertFalse(EnglishAnswer.isWrongLanguage("trái táo", "quả táo"))
        // Vietnamese without tone marks looks English, so the AI decides.
        assertFalse(EnglishAnswer.isWrongLanguage("thu hai", "Monday"))
    }

    @Test
    fun choiceComparesTheWholeOption() {
        assertTrue(EnglishAnswer.matches("I get up at six o'clock.", "I get up at six o'clock.", CHOICE))
        assertFalse(EnglishAnswer.matches("I'm nine years old.", "I get up at six o'clock.", CHOICE))
    }
}
