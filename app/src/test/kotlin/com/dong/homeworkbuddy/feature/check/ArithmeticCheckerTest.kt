package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigInteger

class ArithmeticCheckerTest {
    private fun arithmetic(left: String, op: String, right: String, result: String) =
        ArithmeticChecker.check(MathItem(left, op, right, result, MathBlank.RESULT), QuestionType.ARITHMETIC)

    private fun fill(left: String, op: String, right: String, result: String, blank: MathBlank) =
        ArithmeticChecker.check(MathItem(left, op, right, result, blank), QuestionType.FILL_BLANK)

    private fun compare(left: String, sign: String, right: String) =
        ArithmeticChecker.check(MathItem(left, sign, right, "", MathBlank.OP), QuestionType.COMPARE)

    // ARITHMETIC

    @Test
    fun wrongSumGivesTheExpectedNumber() {
        assertEquals(MathVerdict.Incorrect("45"), arithmetic("27", "+", "18", "35"))
        assertEquals(MathVerdict.Correct, arithmetic("27", "+", "18", "45"))
    }

    @Test
    fun subtractionWithBorrowing() {
        assertEquals(MathVerdict.Correct, arithmetic("45", "−", "17", "28"))
        assertEquals(MathVerdict.Correct, arithmetic("45", "-", "17", "28"))
        assertEquals(MathVerdict.Correct, arithmetic("45", "–", "17", "28"))
        assertEquals(MathVerdict.Incorrect("28"), arithmetic("45", "-", "17", "32"))
    }

    @Test
    fun multiplicationWithAllSignVariants() {
        for (sign in listOf("×", "x", "X", "*", " × ")) {
            assertEquals("sign '$sign'", MathVerdict.Correct, arithmetic("6", sign, "7", "42"))
        }
        assertEquals(MathVerdict.Incorrect("42"), arithmetic("6", "×", "7", "48"))
    }

    @Test
    fun exactDivisionWithAllSignVariants() {
        for (sign in listOf(":", "÷", "/")) {
            assertEquals("sign '$sign'", MathVerdict.Correct, arithmetic("56", sign, "8", "7"))
        }
        assertEquals(MathVerdict.Incorrect("7"), arithmetic("56", ":", "8", "6"))
    }

    @Test
    fun divisionWithRemainderGoesToAi() {
        // "7 : 2" has a remainder ("có dư"). The code does not grade it.
        assertEquals(MathVerdict.CannotParse, arithmetic("7", ":", "2", "3"))
        assertEquals(MathVerdict.CannotParse, arithmetic("7", ":", "2", "3 dư 1"))
    }

    @Test
    fun divisionByZeroGoesToAi() {
        assertEquals(MathVerdict.CannotParse, arithmetic("8", ":", "0", "0"))
    }

    @Test
    fun vietnameseThousandsSeparators() {
        assertEquals(MathVerdict.Correct, arithmetic("1.250", "+", "3 750", "5000"))
        assertEquals(MathVerdict.Correct, arithmetic("1250", "+", "3750", "5.000"))
        assertEquals(MathVerdict.Correct, arithmetic(" 1 250 ", "+", "3.750", " 5 000 "))
    }

    @Test
    fun bigGrade4Numbers() {
        assertEquals(MathVerdict.Correct, arithmetic("1.234.567", "+", "8.765.433", "10.000.000"))
        assertEquals(MathVerdict.Incorrect("2469134"), arithmetic("1 234 567", "×", "2", "2 469 124"))
        assertEquals(MathVerdict.Correct, arithmetic("987654321987654321", "×", "1000", "987654321987654321000"))
    }

    @Test
    fun negativeResultIsComputed() {
        assertEquals(MathVerdict.Incorrect("-5"), arithmetic("3", "-", "8", "5"))
        assertEquals(MathVerdict.Correct, arithmetic("3", "-", "8", "-5"))
    }

    @Test
    fun arithmeticNeedsTheResultAsBlank() {
        val item = MathItem("27", "+", "18", "45", MathBlank.LEFT)
        assertEquals(MathVerdict.CannotParse, ArithmeticChecker.check(item, QuestionType.ARITHMETIC))
    }

    // FILL_BLANK

    @Test
    fun fillBlankOnTheRight() {
        assertEquals(MathVerdict.Correct, fill("35", "+", "15", "50", MathBlank.RIGHT))
        assertEquals(MathVerdict.Incorrect("15"), fill("35", "+", "25", "50", MathBlank.RIGHT))
        assertEquals(MathVerdict.Correct, fill("6", "×", "7", "42", MathBlank.RIGHT))
        assertEquals(MathVerdict.Incorrect("7"), fill("6", "×", "8", "42", MathBlank.RIGHT))
        assertEquals(MathVerdict.Correct, fill("50", "-", "15", "35", MathBlank.RIGHT))
        assertEquals(MathVerdict.Correct, fill("42", ":", "6", "7", MathBlank.RIGHT))
        assertEquals(MathVerdict.Incorrect("6"), fill("42", ":", "7", "7", MathBlank.RIGHT))
        // The student wrote 0, so the task would divide by zero. The task itself has one answer.
        assertEquals(MathVerdict.Incorrect("6"), fill("42", ":", "0", "7", MathBlank.RIGHT))
    }

    @Test
    fun fillBlankOnTheLeft() {
        assertEquals(MathVerdict.Correct, fill("45", "−", "17", "28", MathBlank.LEFT))
        assertEquals(MathVerdict.Incorrect("45"), fill("44", "−", "17", "28", MathBlank.LEFT))
        assertEquals(MathVerdict.Correct, fill("56", ":", "8", "7", MathBlank.LEFT))
        assertEquals(MathVerdict.Incorrect("56"), fill("57", ":", "8", "7", MathBlank.LEFT))
        assertEquals(MathVerdict.Correct, fill("15", "+", "35", "50", MathBlank.LEFT))
        assertEquals(MathVerdict.Correct, fill("7", "x", "6", "42", MathBlank.LEFT))
    }

    @Test
    fun fillBlankInTheResult() {
        assertEquals(MathVerdict.Correct, fill("35", "+", "15", "50", MathBlank.RESULT))
        assertEquals(MathVerdict.Incorrect("50"), fill("35", "+", "15", "40", MathBlank.RESULT))
    }

    @Test
    fun fillBlankWithoutAWholeNumberAnswerGoesToAi() {
        // 6 × _ = 43 and 43 : _ = 6 have no whole-number answer.
        assertEquals(MathVerdict.CannotParse, fill("6", "×", "7", "43", MathBlank.RIGHT))
        assertEquals(MathVerdict.CannotParse, fill("43", ":", "7", "6", MathBlank.RIGHT))
        // _ × 0 = 5 has no answer at all.
        assertEquals(MathVerdict.CannotParse, fill("5", "×", "0", "5", MathBlank.LEFT))
    }

    @Test
    fun fillBlankWhereAnyNumberWorks() {
        // _ × 0 = 0 is true for every number, so the student's number is right.
        assertEquals(MathVerdict.Correct, fill("9", "×", "0", "0", MathBlank.LEFT))
        // 0 : _ = 0 is true for every number except 0.
        assertEquals(MathVerdict.Correct, fill("0", ":", "4", "0", MathBlank.RIGHT))
    }

    @Test
    fun fillBlankNegativeAnswer() {
        // 17 − _ = 28 → −11. Grade 2 and 4 do not have it, but the math is still right.
        assertEquals(MathVerdict.Incorrect("-11"), fill("17", "-", "11", "28", MathBlank.RIGHT))
        assertEquals(MathVerdict.Correct, fill("17", "-", "−11", "28", MathBlank.RIGHT))
    }

    @Test
    fun fillBlankForTheOperatorGoesToAi() {
        assertEquals(MathVerdict.CannotParse, fill("5", "+", "3", "8", MathBlank.OP))
        assertEquals(MathVerdict.CannotParse, fill("5", "+", "3", "8", MathBlank.NONE))
    }

    // COMPARE

    @Test
    fun compareNumbers() {
        assertEquals(MathVerdict.Correct, compare("45", ">", "38"))
        assertEquals(MathVerdict.Incorrect(">"), compare("45", "<", "38"))
        assertEquals(MathVerdict.Incorrect(">"), compare("45", "=", "38"))
        assertEquals(MathVerdict.Correct, compare("38", "<", "45"))
        assertEquals(MathVerdict.Correct, compare("1.000", "=", "1000"))
        assertEquals(MathVerdict.Incorrect("<"), compare("9 999", ">", "10.000"))
        assertEquals(MathVerdict.Correct, compare("45", " > ", "38"))
    }

    @Test
    fun compareWithBadPartsGoesToAi() {
        assertEquals(MathVerdict.CannotParse, compare("45", "", "38"))
        assertEquals(MathVerdict.CannotParse, compare("45", "+", "38"))
        assertEquals(MathVerdict.CannotParse, compare("27 + 5", ">", "30"))
        val withResult = MathItem("45", ">", "38", "7", MathBlank.OP)
        assertEquals(MathVerdict.CannotParse, ArithmeticChecker.check(withResult, QuestionType.COMPARE))
        val wrongBlank = MathItem("45", ">", "38", "", MathBlank.RESULT)
        assertEquals(MathVerdict.CannotParse, ArithmeticChecker.check(wrongBlank, QuestionType.COMPARE))
    }

    // Input the code cannot grade

    @Test
    fun decimalsFractionsAndUnitsGoToAi() {
        assertEquals(MathVerdict.CannotParse, arithmetic("2,5", "+", "1", "3,5"))
        assertEquals(MathVerdict.CannotParse, arithmetic("1/2", "+", "1/4", "3/4"))
        assertEquals(MathVerdict.CannotParse, arithmetic("12", "+", "5", "17 cm"))
        assertEquals(MathVerdict.CannotParse, arithmetic("12.5", "+", "1", "13.5"))
        assertEquals(MathVerdict.CannotParse, arithmetic("1,250", "+", "1", "1,251"))
    }

    @Test
    fun emptyPartsGoToAi() {
        assertEquals(MathVerdict.CannotParse, arithmetic("27", "+", "18", ""))
        assertEquals(MathVerdict.CannotParse, arithmetic("", "+", "18", "45"))
        assertEquals(MathVerdict.CannotParse, arithmetic("27", "", "18", "45"))
        assertEquals(MathVerdict.CannotParse, arithmetic("", "", "", ""))
        assertEquals(MathVerdict.CannotParse, arithmetic("27", "+", "18", "   "))
    }

    @Test
    fun otherQuestionTypesGoToAi() {
        val item = MathItem("27", "+", "18", "45", MathBlank.RESULT)
        for (type in listOf(QuestionType.READING, QuestionType.WORD_PROBLEM, QuestionType.OTHER)) {
            assertEquals("type $type", MathVerdict.CannotParse, ArithmeticChecker.check(item, type))
        }
        val empty = MathItem("", "", "", "", MathBlank.NONE)
        assertEquals(MathVerdict.CannotParse, ArithmeticChecker.check(empty, QuestionType.READING))
    }

    // Number parsing

    @Test
    fun parseNumberAcceptsVietnameseWritings() {
        assertEquals(BigInteger.valueOf(1250), ArithmeticChecker.parseNumber("1250"))
        assertEquals(BigInteger.valueOf(1250), ArithmeticChecker.parseNumber("1.250"))
        assertEquals(BigInteger.valueOf(1250), ArithmeticChecker.parseNumber("1 250"))
        assertEquals(BigInteger.valueOf(1250), ArithmeticChecker.parseNumber("1\u00A0250"))
        assertEquals(BigInteger.valueOf(1250000), ArithmeticChecker.parseNumber(" 1.250.000 "))
        assertEquals(BigInteger.valueOf(-11), ArithmeticChecker.parseNumber("−11"))
    }

    @Test
    fun parseNumberRejectsOtherWritings() {
        val texts = listOf(
            "", " ", "2,5", "12.50", "1.25", "1.2500", "1 25", "1.250 000", "1..250", "abc", "5cm", "1/2", "--5",
        )
        for (text in texts) {
            assertNull("'$text'", ArithmeticChecker.parseNumber(text))
        }
    }
}
