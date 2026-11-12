package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import java.math.BigInteger

/** The result of a code check of one math item. */
sealed interface MathVerdict {
    data object Correct : MathVerdict

    /** [expected] is what the blank should be: plain digits ("45", "-11"), or ">", "<", "=" for COMPARE. */
    data class Incorrect(val expected: String) : MathVerdict

    /** The code cannot grade this item. The caller then grades it with AI. */
    data object CannotParse : MathVerdict
}

/**
 * Grades short math items with code, without AI. Code is always right with whole numbers; AI can make mistakes.
 * - Supports + − × : on whole numbers (BigInteger, so grade 4 numbers in the millions are fine).
 * - ARITHMETIC: `a op b = _`. FILL_BLANK: the blank can be LEFT, RIGHT or RESULT. COMPARE: `a _ b`.
 * - Anything else (fractions, decimals, units, division with a remainder, unreadable parts) → [MathVerdict.CannotParse].
 */
object ArithmeticChecker {
    fun check(item: MathItem, type: QuestionType): MathVerdict = when (type) {
        QuestionType.ARITHMETIC -> if (item.blank == MathBlank.RESULT) checkEquation(item) else MathVerdict.CannotParse
        QuestionType.FILL_BLANK -> checkEquation(item)
        QuestionType.COMPARE -> checkCompare(item)
        else -> MathVerdict.CannotParse
    }

    private enum class Op { PLUS, MINUS, TIMES, DIVIDE }

    /** `left op right = result`, where the student wrote the [MathItem.blank] part. */
    private fun checkEquation(item: MathItem): MathVerdict {
        val op = parseOp(item.op) ?: return MathVerdict.CannotParse
        val left = parseNumber(item.left) ?: return MathVerdict.CannotParse
        val right = parseNumber(item.right) ?: return MathVerdict.CannotParse
        val result = parseNumber(item.result) ?: return MathVerdict.CannotParse
        val (studentAnswer, expected) = when (item.blank) {
            MathBlank.RESULT -> result to apply(op, left, right)
            MathBlank.LEFT -> left to solveLeft(op, right, result)
            MathBlank.RIGHT -> right to solveRight(op, left, result)
            MathBlank.OP, MathBlank.NONE -> return MathVerdict.CannotParse
        }
        if (expected != null) {
            return if (studentAnswer == expected) MathVerdict.Correct else MathVerdict.Incorrect(expected.toString())
        }
        // No single whole-number answer. Some tasks accept any number, for example `_ × 0 = 0`.
        // So the student is right if their number makes the equation true. Otherwise AI grades it.
        return if (apply(op, left, right) == result) MathVerdict.Correct else MathVerdict.CannotParse
    }

    /** `left _ right`: the student wrote the sign in [MathItem.op]. */
    private fun checkCompare(item: MathItem): MathVerdict {
        if (item.blank != MathBlank.OP || item.result.isNotBlank()) return MathVerdict.CannotParse
        val written = item.op.trim()
        if (written !in COMPARE_SIGNS) return MathVerdict.CannotParse
        val left = parseNumber(item.left) ?: return MathVerdict.CannotParse
        val right = parseNumber(item.right) ?: return MathVerdict.CannotParse
        val expected = when (left.compareTo(right).coerceIn(-1, 1)) {
            1 -> ">"
            -1 -> "<"
            else -> "="
        }
        return if (written == expected) MathVerdict.Correct else MathVerdict.Incorrect(expected)
    }

    private val COMPARE_SIGNS = setOf(">", "<", "=")

    /**
     * `a op b`, or null when the answer is not a whole number.
     * Division must be exact. A remainder means a "có dư" task, and AI grades those.
     */
    private fun apply(op: Op, a: BigInteger, b: BigInteger): BigInteger? = when (op) {
        Op.PLUS -> a + b
        Op.MINUS -> a - b
        Op.TIMES -> a * b
        Op.DIVIDE -> exactDivide(a, b)
    }

    /** `x op b = c` → the one whole-number x, or null if there is none or more than one. */
    private fun solveLeft(op: Op, b: BigInteger, c: BigInteger): BigInteger? = when (op) {
        Op.PLUS -> c - b
        Op.MINUS -> c + b
        Op.TIMES -> exactDivide(c, b)
        Op.DIVIDE -> if (b.signum() == 0) null else c * b
    }

    /** `a op x = c` → the one whole-number x, or null if there is none or more than one. */
    private fun solveRight(op: Op, a: BigInteger, c: BigInteger): BigInteger? = when (op) {
        Op.PLUS -> c - a

        Op.MINUS -> a - c

        Op.TIMES -> exactDivide(c, a)

        // x = a : c, and x must not be 0 because the task divides by x.
        Op.DIVIDE -> exactDivide(a, c)?.takeIf { it.signum() != 0 }
    }

    /** a : b when it has no remainder. Null for a remainder or for division by zero. */
    private fun exactDivide(a: BigInteger, b: BigInteger): BigInteger? {
        if (b.signum() == 0) return null
        val (quotient, remainder) = a.divideAndRemainder(b)
        return if (remainder.signum() == 0) quotient else null
    }

    private fun parseOp(raw: String): Op? = when (raw.trim()) {
        "+" -> Op.PLUS
        "-", "−", "–" -> Op.MINUS
        "x", "X", "*", "×" -> Op.TIMES
        ":", "÷", "/" -> Op.DIVIDE
        else -> null
    }

    // A whole number: plain digits ("1250"), or groups of 3 digits split by "." or by spaces
    // ("1.250", "1 250 000"), the Vietnamese way. A leading minus is allowed.
    // A comma is never accepted: in Vietnamese "2,5" is a decimal number.
    private val PLAIN = Regex("""\d+""")
    private val GROUPED_DOT = Regex("""\d{1,3}(\.\d{3})+""")
    private val GROUPED_SPACE = Regex("""\d{1,3}( \d{3})+""")

    /** Parses a whole number as a child writes it, or returns null. */
    internal fun parseNumber(raw: String): BigInteger? {
        // No-break spaces come from copied or formatted text. Treat them as normal spaces.
        var text = raw.replace('\u00A0', ' ').replace('\u202F', ' ').trim()
        var negative = false
        if (text.isNotEmpty() && text[0] in MINUS_SIGNS) {
            negative = true
            text = text.substring(1).trimStart()
        }
        val valid = PLAIN.matches(text) || GROUPED_DOT.matches(text) || GROUPED_SPACE.matches(text)
        if (!valid) return null
        val value = BigInteger(text.filter { it.isDigit() })
        return if (negative) value.negate() else value
    }

    private val MINUS_SIGNS = setOf('-', '−', '–')
}
