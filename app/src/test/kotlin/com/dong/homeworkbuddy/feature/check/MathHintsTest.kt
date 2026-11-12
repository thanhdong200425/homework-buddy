package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MathHintsTest {
    private fun arithmetic(left: String, op: String, right: String, result: String) =
        MathHints.hintsFor(MathItem(left, op, right, result, MathBlank.RESULT), QuestionType.ARITHMETIC)

    private fun fill(left: String, op: String, right: String, result: String, blank: MathBlank) =
        MathHints.hintsFor(MathItem(left, op, right, result, blank), QuestionType.FILL_BLANK)

    private fun compare(left: String, sign: String, right: String) =
        MathHints.hintsFor(MathItem(left, sign, right, "", MathBlank.OP), QuestionType.COMPARE)

    /** Fails when any hint has [answer] as a whole number ("45" in "145" does not count). */
    private fun assertNeverSays(answer: String, hints: List<String>) {
        val pattern = Regex("""(?<!\d)$answer(?!\d)""")
        hints.forEach { hint -> assertFalse("Hint says the answer $answer: $hint", pattern.containsMatchIn(hint)) }
    }

    private fun assertThreeHints(hints: List<String>) {
        assertEquals(3, hints.size)
        assertTrue(hints.all { it.isNotBlank() })
        assertEquals(3, hints.toSet().size)
    }

    @Test
    fun everyOperationGetsThreeHintsWithAWorkedExampleLast() {
        val cases = listOf(
            arithmetic("27", "+", "18", "35"),
            arithmetic("45", "-", "17", "32"),
            arithmetic("6", "×", "7", "48"),
            arithmetic("56", ":", "8", "6"),
            fill("35", "+", "25", "50", MathBlank.RIGHT),
            compare("45", "<", "38"),
        )
        for (hints in cases) {
            assertThreeHints(hints)
            assertTrue("Last hint is not an example: ${hints[2]}", hints[2].startsWith("Ví dụ"))
        }
    }

    @Test
    fun hintsNeverSayTheAnswer() {
        assertNeverSays("45", arithmetic("27", "+", "18", "35"))
        assertNeverSays("15", arithmetic("7", "+", "8", "16"))
        assertNeverSays("28", arithmetic("45", "−", "17", "32"))
        assertNeverSays("8", arithmetic("15", "-", "7", "9"))
        assertNeverSays("42", arithmetic("6", "x", "7", "48"))
        assertNeverSays("92", arithmetic("23", "×", "4", "82"))
        assertNeverSays("7", arithmetic("56", ":", "8", "6"))
        assertNeverSays("21", arithmetic("84", ":", "4", "22"))
        assertNeverSays("15", fill("35", "+", "25", "50", MathBlank.RIGHT))
        assertNeverSays("42", fill("18", "-", "12", "30", MathBlank.LEFT))
        assertNeverSays("1625", arithmetic("1.250", "+", "375", "1.525"))
        assertNeverSays("1.625", arithmetic("1.250", "+", "375", "1.525"))
    }

    @Test
    fun compareHintsNeverShowTheRightSign() {
        val hints = compare("45", "<", "38")

        hints.forEach { hint ->
            assertFalse(hint, hint.contains("45 > 38"))
            assertFalse(hint, hint.contains("38 < 45"))
        }
        assertTrue(hints[1].contains("hàng chục"))
    }

    @Test
    fun secondHintUsesTheRealDigits() {
        assertTrue(arithmetic("27", "+", "18", "35")[1].contains("7 + 8 = 15"))
        assertTrue(arithmetic("45", "-", "17", "32")[1].contains("15 − 7"))
        assertTrue(fill("35", "+", "25", "50", MathBlank.RIGHT)[1].contains("50 − 35"))
    }

    @Test
    fun exampleUsesOtherNumbers() {
        val example = arithmetic("27", "+", "18", "35")[2]
        assertFalse(example.contains("27"))
        assertFalse(example.contains("18"))

        // The first small example is "8 + 5 = 13", so a task with 8 must get another one.
        val other = arithmetic("8", "+", "5", "12")[2]
        assertFalse(other.contains("8 + 5"))
        assertNeverSays("13", listOf(other))
    }

    @Test
    fun noSingleAnswerGivesGeneralHintsWithoutNumbers() {
        // A division with a remainder: the code cannot tell the answer.
        val remainder = arithmetic("7", ":", "2", "3")
        val unknownSign = arithmetic("7", "?", "2", "9")

        for (hints in listOf(remainder, unknownSign)) {
            assertThreeHints(hints)
            assertTrue(hints.none { hint -> hint.any { it.isDigit() } })
        }
    }
}
