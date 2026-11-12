package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import java.math.BigInteger

/**
 * Ready-made hints for a wrong short math item, so math needs no AI call (plan M1.7).
 *
 * - Always 3 hints in Vietnamese, for a child in grade 2 or 4:
 *   1. gentle, 2. more direct (with the real digits), 3. a worked example with other numbers.
 * - A hint never says the right answer. [hintsFor] checks every hint, and uses a safe hint
 *   without numbers when a hint would show the answer.
 * - Covers + − × : (the blank is the result, or one number for FILL_BLANK) and COMPARE (> < =).
 */
object MathHints {
    fun hintsFor(item: MathItem, type: QuestionType): List<String> {
        val blank = blankOf(item, type)
        val fallback = if (blank == MathBlank.OP) COMPARE_FALLBACK else FALLBACK
        // No single right answer (for example a division with a remainder): only general hints.
        val expected = expectedOf(item, blank) ?: return fallback.texts()
        val op = opOf(item.op)
        val draft = when (blank) {
            MathBlank.OP -> compareDraft(item)
            MathBlank.RESULT -> op?.let { resultDraft(it, item, expected) }
            MathBlank.LEFT, MathBlank.RIGHT -> op?.let { blankDraft(it, blank, item) }
            MathBlank.NONE -> null
        } ?: return fallback.texts()

        val taskNumbers = knownNumbers(item, blank) + listOfNotNull(ArithmeticChecker.parseNumber(expected))
        val safe = { text: String -> !reveals(text, expected, item) }
        val example = draft.examples.firstOrNull { example ->
            example.numbers.none { it in taskNumbers } && safe(example.text)
        }
        return listOf(
            draft.gentle?.takeIf(safe) ?: fallback.gentle,
            draft.direct?.takeIf(safe) ?: fallback.direct,
            example?.text ?: fallback.example,
        )
    }

    // ---------- Building blocks ----------

    private enum class Op(val sign: String) { PLUS("+"), MINUS("−"), TIMES("×"), DIVIDE(":") }

    /** Draft hints. A null hint is replaced by the fallback hint of the same level. */
    private class Draft(val gentle: String?, val direct: String?, val examples: List<Example>)

    /** A worked example. [numbers] are its numbers that must differ from the task's numbers. */
    private class Example(val text: String, vararg nums: Int) {
        val numbers: Set<BigInteger> = nums.map { BigInteger.valueOf(it.toLong()) }.toSet()
    }

    private class Fallback(val gentle: String, val direct: String, val example: String) {
        fun texts() = listOf(gentle, direct, example)
    }

    private fun opOf(raw: String): Op? = when (raw.trim()) {
        "+" -> Op.PLUS
        "-", "−", "–" -> Op.MINUS
        "x", "X", "*", "×" -> Op.TIMES
        ":", "÷", "/" -> Op.DIVIDE
        else -> null
    }

    /** The part the child wrote. For NONE we guess from the type, like the ViewModel does. */
    private fun blankOf(item: MathItem, type: QuestionType): MathBlank = when {
        item.blank != MathBlank.NONE -> item.blank
        type == QuestionType.COMPARE -> MathBlank.OP
        type == QuestionType.ARITHMETIC -> MathBlank.RESULT
        else -> MathBlank.NONE
    }

    /**
     * The right value of the blank: digits ("45") or a sign (">"). Null when the code cannot tell.
     * We put a dummy value in the blank, so the check works even when the child's part is not a number.
     */
    private fun expectedOf(item: MathItem, blank: MathBlank): String? {
        val probe = when (blank) {
            MathBlank.RESULT -> item.copy(result = "0", blank = blank)
            MathBlank.LEFT -> item.copy(left = "0", blank = blank)
            MathBlank.RIGHT -> item.copy(right = "0", blank = blank)
            MathBlank.OP -> item.copy(op = "=", result = "", blank = blank)
            MathBlank.NONE -> return null
        }
        val type = if (blank == MathBlank.OP) QuestionType.COMPARE else QuestionType.FILL_BLANK
        return when (val verdict = ArithmeticChecker.check(probe, type)) {
            is MathVerdict.Incorrect -> verdict.expected
            MathVerdict.Correct -> if (blank == MathBlank.OP) "=" else "0"
            MathVerdict.CannotParse -> null
        }
    }

    /** The numbers printed in the task (not the child's part). */
    private fun knownNumbers(item: MathItem, blank: MathBlank): Set<BigInteger> {
        val parts = buildList {
            if (blank != MathBlank.LEFT) add(item.left)
            if (blank != MathBlank.RIGHT) add(item.right)
            if (blank != MathBlank.RESULT && blank != MathBlank.OP) add(item.result)
        }
        return parts.mapNotNull { ArithmeticChecker.parseNumber(it) }.toSet()
    }

    // A number as we write it in hints: plain digits, or digits grouped with "." ("1.250").
    private val NUMBER_TOKEN = Regex("""\d{1,3}(?:\.\d{3})+(?!\d)|\d+""")

    /** True when [text] shows the answer: the expected number, or "45 > 38" for COMPARE. */
    private fun reveals(text: String, expected: String, item: MathItem): Boolean {
        if (expected in COMPARE_SIGNS) {
            val left = Regex.escape(item.left.trim())
            val right = Regex.escape(item.right.trim())
            val flipped = Regex.escape(flip(expected))
            val sign = Regex.escape(expected)
            val forward = Regex("""(?<!\d)$left\s*$sign\s*$right(?!\d)""")
            val backward = Regex("""(?<!\d)$right\s*$flipped\s*$left(?!\d)""")
            return forward.containsMatchIn(text) || backward.containsMatchIn(text)
        }
        val answer = ArithmeticChecker.parseNumber(expected) ?: return false
        return NUMBER_TOKEN.findAll(text).any { ArithmeticChecker.parseNumber(it.value) == answer }
    }

    private val COMPARE_SIGNS = setOf(">", "<", "=")

    private fun flip(sign: String) = when (sign) {
        ">" -> "<"
        "<" -> ">"
        else -> sign
    }

    private fun BigInteger.toSmallLong(): Long? = if (signum() >= 0 && bitLength() < 62) toLong() else null

    // ---------- a op b = ? ----------

    private fun resultDraft(op: Op, item: MathItem, expected: String): Draft? {
        val a = ArithmeticChecker.parseNumber(item.left)?.toSmallLong() ?: return null
        val b = ArithmeticChecker.parseNumber(item.right)?.toSmallLong() ?: return null
        val l = item.left.trim()
        val r = item.right.trim()
        return when (op) {
            Op.PLUS -> plusDraft(a, b, l, r)
            Op.MINUS -> minusDraft(a, b, l, r)
            Op.TIMES -> timesDraft(a, b, l, r)
            Op.DIVIDE -> divideDraft(a, b, l, r, quotient = expected.toLongOrNull())
        }
    }

    private fun plusDraft(a: Long, b: Long, l: String, r: String): Draft {
        if (a < 10 && b < 10) {
            val big = maxOf(a, b)
            val small = minOf(a, b)
            val direct = if (a + b > 10) {
                "Em tách $small để $big cộng thành 10 trước: $big + ${10 - big} = 10. " +
                    "Rồi em cộng thêm phần còn lại của $small nhé."
            } else {
                "Em bắt đầu từ $big rồi đếm thêm $small bước nhé."
            }
            return Draft("Em tính lại $l + $r thật chậm nhé. Em có thể đếm thêm trên ngón tay.", direct, PLUS_SMALL)
        }
        val ua = a % 10
        val ub = b % 10
        val sum = ua + ub
        val direct = if (sum >= 10) {
            "Hàng đơn vị: $ua + $ub = $sum, em viết ${sum - 10} và nhớ 1 sang hàng chục. Em đã cộng thêm 1 nhớ chưa?"
        } else {
            "Hàng đơn vị: $ua + $ub = $sum. Rồi em cộng tiếp từng hàng bên trái, nhớ thẳng cột nhé."
        }
        val examples = if (maxOf(a, b) <
            100
        ) {
            PLUS_TWO_DIGITS + PLUS_THREE_DIGITS
        } else {
            PLUS_THREE_DIGITS + PLUS_TWO_DIGITS
        }
        return Draft("Em đặt tính thẳng cột, rồi cộng từ hàng đơn vị sang trái nhé.", direct, examples)
    }

    private fun minusDraft(a: Long, b: Long, l: String, r: String): Draft {
        if (a <= 20 && b < 10) {
            val units = a % 10
            val direct = when {
                a <= 10 || units == 0L -> "Em nghĩ xem: $r cộng mấy thì bằng $l?"
                units < b -> "Em trừ về 10 trước: $l − $units = 10. Rồi em trừ tiếp phần còn lại của $r nhé."
                else -> "Em chỉ cần trừ hàng đơn vị: $units − $b. Hàng chục giữ nguyên nhé."
            }
            val examples = if (a <= 10) MINUS_COUNT_DOWN + MINUS_TEENS else MINUS_TEENS + MINUS_COUNT_DOWN
            return Draft("Em tính lại $l − $r thật chậm nhé. Em có thể đếm lùi.", direct, examples)
        }
        val ua = a % 10
        val ub = b % 10
        val direct = if (ua < ub) {
            "Hàng đơn vị: $ua không trừ được $ub, nên em lấy ${ua + 10} − $ub, rồi nhớ 1 sang hàng chục nhé."
        } else {
            "Hàng đơn vị: $ua − $ub = ${ua - ub}. Rồi em trừ tiếp từng hàng bên trái nhé."
        }
        val examples = if (a < 100) MINUS_TWO_DIGITS + MINUS_THREE_DIGITS else MINUS_THREE_DIGITS + MINUS_TWO_DIGITS
        return Draft("Em đặt tính thẳng cột, rồi trừ từ hàng đơn vị sang trái nhé.", direct, examples)
    }

    private fun timesDraft(a: Long, b: Long, l: String, r: String): Draft {
        if (a <= 10 && b <= 10) {
            // In Vietnamese schools "a × b" means "a taken b times": 2 × 3 = 2 + 2 + 2.
            val direct = when {
                b in 2L..5L -> "$l × $r là $l được lấy $r lần: ${List(b.toInt()) { l }.joinToString(" + ")}."
                b > 5 -> "Em tính $l × ${b - 1} trước, rồi cộng thêm $l nhé."
                else -> null
            }
            return Draft("Em đọc lại bảng nhân $l nhé.", direct, TIMES_SMALL)
        }
        // One number has one digit: multiply the other number digit by digit.
        val pair = when {
            b < 10 -> a to b
            a < 10 -> b to a
            else -> null
        }
        val direct = if (pair == null) {
            "Em nhân $l với từng chữ số của $r, rồi cộng các kết quả lại nhé."
        } else {
            val (many, one) = pair
            val units = many % 10
            val product = units * one
            if (product >= 10) {
                "Hàng đơn vị: $units × $one = $product, em viết ${product % 10} " +
                    "và nhớ ${product / 10} sang hàng chục nhé."
            } else {
                "Hàng đơn vị: $units × $one = $product. Rồi em nhân tiếp từng hàng bên trái nhé."
            }
        }
        return Draft("Em đặt tính, rồi nhân từ hàng đơn vị sang trái. Nhớ cộng thêm phần nhớ nhé.", direct, TIMES_BIG)
    }

    private fun divideDraft(a: Long, b: Long, l: String, r: String, quotient: Long?): Draft {
        if (b <= 10 && quotient != null && quotient <= 10) {
            return Draft(
                gentle = "Phép chia ngược với phép nhân. Em nhớ lại bảng nhân $r nhé.",
                direct = "Em tìm xem số nào nhân với $r thì bằng $l nhé: ? × $r = $l.",
                examples = DIVIDE_SMALL,
            )
        }
        val direct = if (b in 1L..9L) {
            // The first digits of a that are big enough to divide by b.
            val digits = a.toString()
            val first = digits.indices.map { digits.substring(0, it + 1) }.firstOrNull { it.toLong() >= b } ?: digits
            "Em bắt đầu với $first : $r trước, rồi hạ chữ số tiếp theo xuống nhé."
        } else {
            null
        }
        return Draft("Em đặt tính, rồi chia lần lượt từ chữ số bên trái của $l nhé.", direct, DIVIDE_BIG)
    }

    // ---------- a op ? = c and ? op b = c ----------

    private fun blankDraft(op: Op, blank: MathBlank, item: MathItem): Draft? {
        val l = item.left.trim()
        val r = item.right.trim()
        val c = item.result.trim()
        val known = if (blank == MathBlank.LEFT) r else l
        if (ArithmeticChecker.parseNumber(known) == null || ArithmeticChecker.parseNumber(c) == null) return null
        val direct = when (op) {
            Op.PLUS -> "Muốn tìm số hạng chưa biết, em lấy $c − $known nhé."

            Op.MINUS -> if (blank == MathBlank.LEFT) {
                "Muốn tìm số bị trừ, em lấy $c + $r nhé."
            } else {
                "Muốn tìm số trừ, em lấy $l − $c nhé."
            }

            Op.TIMES -> "Muốn tìm thừa số chưa biết, em lấy $c : $known nhé."

            Op.DIVIDE -> if (blank == MathBlank.LEFT) {
                "Muốn tìm số bị chia, em lấy $c × $r nhé."
            } else {
                "Muốn tìm số chia, em lấy $l : $c nhé."
            }
        }
        return Draft(
            gentle = "Em thử đặt số của em vào chỗ trống, rồi tính lại xem phép tính có đúng không nhé.",
            direct = direct,
            examples = FILL_PAIRS.getValue(op).map { (x, y) -> fillExample(op, blank, x, y) },
        )
    }

    /** A worked "find the missing number" example for `x op y = z`, with the blank at [blank]. */
    private fun fillExample(op: Op, blank: MathBlank, x: Int, y: Int): Example {
        val z = when (op) {
            Op.PLUS -> x + y
            Op.MINUS -> x - y
            Op.TIMES -> x * y
            Op.DIVIDE -> x / y
        }
        val s = op.sign
        val onLeft = blank == MathBlank.LEFT
        val equation = if (onLeft) "? $s $y = $z" else "$x $s ? = $z"
        val missing = if (onLeft) x else y
        val inverse = when (op) {
            Op.PLUS -> if (onLeft) "$z − $y" else "$z − $x"
            Op.MINUS -> if (onLeft) "$z + $y" else "$x − $z"
            Op.TIMES -> if (onLeft) "$z : $y" else "$z : $x"
            Op.DIVIDE -> if (onLeft) "$z × $y" else "$x : $z"
        }
        val text = "Ví dụ: $equation. Em lấy $inverse = $missing. Thử lại: $x $s $y = $z. Vậy số cần điền là $missing."
        return Example(text, x, y, z)
    }

    // ---------- a ? b (COMPARE) ----------

    private fun compareDraft(item: MathItem): Draft? {
        val a = ArithmeticChecker.parseNumber(item.left) ?: return null
        val b = ArithmeticChecker.parseNumber(item.right) ?: return null
        if (a.signum() < 0 || b.signum() < 0) return null
        val l = item.left.trim()
        val r = item.right.trim()
        val da = a.toString()
        val db = b.toString()
        val direct = when {
            da.length != db.length ->
                "Số $l có ${da.length} chữ số, số $r có ${db.length} chữ số. " +
                    "Số nào có nhiều chữ số hơn thì lớn hơn nhé."

            da == db -> "Em so sánh từng chữ số của $l và $r nhé. Các chữ số có giống nhau hết không?"

            else -> {
                val i = da.indices.first { da[it] != db[it] }
                val same = if (i > 0) "Các chữ số bên trái giống nhau. " else ""
                "${same}Em nhìn ${placeName(da.length - 1 - i)}: $l có ${da[i]}, $r có ${db[i]}. " +
                    "Em so sánh ${da[i]} và ${db[i]} nhé."
            }
        }
        val examples = if (a.max(b) < BigInteger.valueOf(100)) COMPARE_SMALL else COMPARE_BIG
        return Draft(
            gentle = "Em so sánh hai số từ chữ số bên trái nhé. " +
                "Nhớ: đầu nhọn của dấu > hoặc < luôn chỉ vào số bé hơn.",
            direct = direct,
            examples = examples,
        )
    }

    private fun placeName(power: Int): String = PLACES.getOrElse(power) { "chữ số đầu tiên khác nhau" }

    private val PLACES = listOf(
        "hàng đơn vị",
        "hàng chục",
        "hàng trăm",
        "hàng nghìn",
        "hàng chục nghìn",
        "hàng trăm nghìn",
        "hàng triệu",
        "hàng chục triệu",
        "hàng trăm triệu",
    )

    // ---------- Fallbacks: no numbers, so they can never show the answer ----------

    private val FALLBACK = Fallback(
        gentle = "Em đọc lại phép tính và tính lại thật chậm nhé.",
        direct = "Em làm lại từng bước. Xong rồi em thử lại bằng phép tính ngược nhé.",
        example = "Em đặt số của em vào phép tính, rồi kiểm tra xem phép tính có đúng không nhé.",
    )

    private val COMPARE_FALLBACK = Fallback(
        gentle = "Em so sánh hai số từ chữ số bên trái nhé.",
        direct = "Số nào có nhiều chữ số hơn thì lớn hơn. Nếu bằng nhau, em so sánh từng hàng từ trái sang phải nhé.",
        example = "Nhớ nhé: đầu nhọn của dấu > hoặc < luôn chỉ vào số bé hơn.",
    )

    // ---------- Worked examples. The first one with no task number in it is used. ----------

    private val PLUS_SMALL = listOf(
        Example("Ví dụ: 8 + 5. Em tách 5 thành 2 và 3. 8 + 2 = 10, rồi 10 + 3 = 13. Vậy 8 + 5 = 13.", 8, 5, 13),
        Example("Ví dụ: 9 + 6. Em tách 6 thành 1 và 5. 9 + 1 = 10, rồi 10 + 5 = 15. Vậy 9 + 6 = 15.", 9, 6, 15),
        Example("Ví dụ: 7 + 4. Em tách 4 thành 3 và 1. 7 + 3 = 10, rồi 10 + 1 = 11. Vậy 7 + 4 = 11.", 7, 4, 11),
        Example(
            "Ví dụ: 5 + 9. Em đổi chỗ thành 9 + 5. Tách 5 thành 1 và 4. 9 + 1 = 10, rồi 10 + 4 = 14. Vậy 5 + 9 = 14.",
            5,
            9,
            14,
        ),
        Example("Ví dụ: 2 + 5. Em bắt đầu từ 5 rồi đếm thêm 2 bước: 6, 7. Vậy 2 + 5 = 7.", 2, 5, 7),
    )

    private val PLUS_TWO_DIGITS = listOf(
        Example(
            "Ví dụ: 36 + 25. Hàng đơn vị: 6 + 5 = 11, viết 1, nhớ 1. " +
                "Hàng chục: 3 + 2 = 5, thêm 1 nhớ là 6. Vậy 36 + 25 = 61.",
            36,
            25,
            61,
        ),
        Example(
            "Ví dụ: 48 + 17. Hàng đơn vị: 8 + 7 = 15, viết 5, nhớ 1. " +
                "Hàng chục: 4 + 1 = 5, thêm 1 nhớ là 6. Vậy 48 + 17 = 65.",
            48,
            17,
            65,
        ),
        Example(
            "Ví dụ: 29 + 34. Hàng đơn vị: 9 + 4 = 13, viết 3, nhớ 1. " +
                "Hàng chục: 2 + 3 = 5, thêm 1 nhớ là 6. Vậy 29 + 34 = 63.",
            29,
            34,
            63,
        ),
    )

    private val PLUS_THREE_DIGITS = listOf(
        Example(
            "Ví dụ: 256 + 137. Hàng đơn vị: 6 + 7 = 13, viết 3, nhớ 1. Hàng chục: 5 + 3 = 8, thêm 1 là 9, viết 9. " +
                "Hàng trăm: 2 + 1 = 3, viết 3. Vậy 256 + 137 = 393.",
            256,
            137,
            393,
        ),
        Example(
            "Ví dụ: 418 + 275. Hàng đơn vị: 8 + 5 = 13, viết 3, nhớ 1. Hàng chục: 1 + 7 = 8, thêm 1 là 9, viết 9. " +
                "Hàng trăm: 4 + 2 = 6, viết 6. Vậy 418 + 275 = 693.",
            418,
            275,
            693,
        ),
    )

    private val MINUS_TEENS = listOf(
        Example("Ví dụ: 13 − 5. Em tách 5 thành 3 và 2. 13 − 3 = 10, rồi 10 − 2 = 8. Vậy 13 − 5 = 8.", 13, 5, 8),
        Example("Ví dụ: 12 − 7. Em tách 7 thành 2 và 5. 12 − 2 = 10, rồi 10 − 5 = 5. Vậy 12 − 7 = 5.", 12, 7, 5),
        Example("Ví dụ: 16 − 9. Em tách 9 thành 6 và 3. 16 − 6 = 10, rồi 10 − 3 = 7. Vậy 16 − 9 = 7.", 16, 9, 7),
        Example("Ví dụ: 14 − 5. Em tách 5 thành 4 và 1. 14 − 4 = 10, rồi 10 − 1 = 9. Vậy 14 − 5 = 9.", 14, 5, 9),
    )

    private val MINUS_COUNT_DOWN = listOf(
        Example("Ví dụ: 9 − 4. Em đếm lùi 4 bước từ 9: 8, 7, 6, 5. Vậy 9 − 4 = 5.", 9, 4, 5),
        Example("Ví dụ: 7 − 3. Em đếm lùi 3 bước từ 7: 6, 5, 4. Vậy 7 − 3 = 4.", 7, 3, 4),
        Example("Ví dụ: 8 − 2. Em đếm lùi 2 bước từ 8: 7, 6. Vậy 8 − 2 = 6.", 8, 2, 6),
    )

    private val MINUS_TWO_DIGITS = listOf(
        Example(
            "Ví dụ: 52 − 17. Hàng đơn vị: 2 không trừ được 7, lấy 12 − 7 = 5, viết 5, nhớ 1. " +
                "Hàng chục: 1 thêm 1 là 2, 5 − 2 = 3, viết 3. Vậy 52 − 17 = 35.",
            52,
            17,
            35,
        ),
        Example(
            "Ví dụ: 71 − 26. Hàng đơn vị: 1 không trừ được 6, lấy 11 − 6 = 5, viết 5, nhớ 1. " +
                "Hàng chục: 2 thêm 1 là 3, 7 − 3 = 4, viết 4. Vậy 71 − 26 = 45.",
            71,
            26,
            45,
        ),
        Example(
            "Ví dụ: 64 − 38. Hàng đơn vị: 4 không trừ được 8, lấy 14 − 8 = 6, viết 6, nhớ 1. " +
                "Hàng chục: 3 thêm 1 là 4, 6 − 4 = 2, viết 2. Vậy 64 − 38 = 26.",
            64,
            38,
            26,
        ),
    )

    private val MINUS_THREE_DIGITS = listOf(
        Example(
            "Ví dụ: 534 − 218. Hàng đơn vị: 4 không trừ được 8, lấy 14 − 8 = 6, viết 6, nhớ 1. " +
                "Hàng chục: 1 thêm 1 là 2, 3 − 2 = 1, viết 1. Hàng trăm: 5 − 2 = 3, viết 3. Vậy 534 − 218 = 316.",
            534,
            218,
            316,
        ),
        Example(
            "Ví dụ: 725 − 341. Hàng đơn vị: 5 − 1 = 4, viết 4. Hàng chục: 2 không trừ được 4, " +
                "lấy 12 − 4 = 8, viết 8, nhớ 1. Hàng trăm: 3 thêm 1 là 4, 7 − 4 = 3, viết 3. Vậy 725 − 341 = 384.",
            725,
            341,
            384,
        ),
    )

    private val TIMES_SMALL = listOf(
        Example("Ví dụ: 4 × 3 là 4 được lấy 3 lần: 4 + 4 + 4 = 12. Vậy 4 × 3 = 12.", 4, 3, 12),
        Example("Ví dụ: 5 × 4 là 5 được lấy 4 lần: 5 + 5 + 5 + 5 = 20. Vậy 5 × 4 = 20.", 5, 4, 20),
        Example("Ví dụ: 3 × 5 là 3 được lấy 5 lần: 3 + 3 + 3 + 3 + 3 = 15. Vậy 3 × 5 = 15.", 3, 5, 15),
        Example("Ví dụ: 7 × 2 là 7 được lấy 2 lần: 7 + 7 = 14. Vậy 7 × 2 = 14.", 7, 2, 14),
    )

    private val TIMES_BIG = listOf(
        Example(
            "Ví dụ: 23 × 4. Hàng đơn vị: 3 × 4 = 12, viết 2, nhớ 1. " +
                "Hàng chục: 2 × 4 = 8, thêm 1 là 9, viết 9. Vậy 23 × 4 = 92.",
            23,
            4,
            92,
        ),
        Example(
            "Ví dụ: 16 × 3. Hàng đơn vị: 6 × 3 = 18, viết 8, nhớ 1. " +
                "Hàng chục: 1 × 3 = 3, thêm 1 là 4, viết 4. Vậy 16 × 3 = 48.",
            16,
            3,
            48,
        ),
        Example(
            "Ví dụ: 127 × 3. Hàng đơn vị: 7 × 3 = 21, viết 1, nhớ 2. Hàng chục: 2 × 3 = 6, thêm 2 là 8, viết 8. " +
                "Hàng trăm: 1 × 3 = 3, viết 3. Vậy 127 × 3 = 381.",
            127,
            3,
            381,
        ),
    )

    private val DIVIDE_SMALL = listOf(
        Example("Ví dụ: 20 : 4. Em nhớ bảng nhân 4: 4 × 5 = 20. Vậy 20 : 4 = 5.", 20, 4, 5),
        Example("Ví dụ: 18 : 3. Em nhớ bảng nhân 3: 3 × 6 = 18. Vậy 18 : 3 = 6.", 18, 3, 6),
        Example("Ví dụ: 14 : 2. Em nhớ bảng nhân 2: 2 × 7 = 14. Vậy 14 : 2 = 7.", 14, 2, 7),
        Example("Ví dụ: 45 : 5. Em nhớ bảng nhân 5: 5 × 9 = 45. Vậy 45 : 5 = 9.", 45, 5, 9),
    )

    private val DIVIDE_BIG = listOf(
        Example("Ví dụ: 84 : 4. Lấy 8 : 4 = 2, viết 2. Hạ 4, lấy 4 : 4 = 1, viết 1. Vậy 84 : 4 = 21.", 84, 4, 21),
        Example("Ví dụ: 96 : 3. Lấy 9 : 3 = 3, viết 3. Hạ 6, lấy 6 : 3 = 2, viết 2. Vậy 96 : 3 = 32.", 96, 3, 32),
        Example(
            "Ví dụ: 72 : 3. Lấy 7 : 3 được 2, viết 2. 2 × 3 = 6, 7 − 6 = 1. " +
                "Hạ 2 được 12, lấy 12 : 3 = 4, viết 4. Vậy 72 : 3 = 24.",
            72,
            3,
            24,
        ),
    )

    /** Number pairs (x, y) for "find the missing number" examples. `x op y` is always a whole number. */
    private val FILL_PAIRS: Map<Op, List<Pair<Int, Int>>> = mapOf(
        Op.PLUS to listOf(20 to 12, 15 to 24, 36 to 17),
        Op.MINUS to listOf(45 to 12, 38 to 15, 60 to 25),
        Op.TIMES to listOf(4 to 6, 3 to 7, 5 to 8),
        Op.DIVIDE to listOf(24 to 4, 35 to 5, 18 to 2),
    )

    private val COMPARE_SMALL = listOf(
        Example("Ví dụ: so sánh 52 và 57. Hàng chục đều là 5. Hàng đơn vị: 2 bé hơn 7. Vậy 52 < 57.", 52, 57),
        Example("Ví dụ: so sánh 63 và 36. Hàng chục: 6 lớn hơn 3. Vậy 63 > 36.", 63, 36),
        Example("Ví dụ: so sánh 105 và 98. Số 105 có 3 chữ số, số 98 có 2 chữ số. Vậy 105 > 98.", 105, 98),
    )

    private val COMPARE_BIG = listOf(
        Example(
            "Ví dụ: so sánh 4512 và 4521. Hàng nghìn và hàng trăm giống nhau. Hàng chục: 1 bé hơn 2. Vậy 4512 < 4521.",
            4512,
            4521,
        ),
        Example("Ví dụ: so sánh 105 và 98. Số 105 có 3 chữ số, số 98 có 2 chữ số. Vậy 105 > 98.", 105, 98),
        Example("Ví dụ: so sánh 63 và 36. Hàng chục: 6 lớn hơn 3. Vậy 63 > 36.", 63, 36),
    )
}
