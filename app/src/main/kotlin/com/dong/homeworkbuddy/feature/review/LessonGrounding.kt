package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.ExtractedItem
import com.dong.homeworkbuddy.core.ai.LessonExtract
import java.text.Normalizer

/**
 * Keeps only the review items that the lesson text supports (plan M3.1: "Câu không có căn cứ thì bỏ").
 *
 * - Drops an item with a blank question, answer or sourceQuote.
 * - Drops an item whose sourceQuote is not inside sourceText, after both are normalized.
 * - Keeps at most [MAX_ITEMS] items, in Claude's order.
 * - Why in code and not only in the prompt: Claude sometimes writes a quote that is not in the text.
 *   A question without support could teach the child something the book does not say.
 */
object LessonGrounding {
    const val MAX_ITEMS = 8

    fun ground(extract: LessonExtract): LessonExtract = extract.copy(items = groundedItems(extract))

    fun groundedItems(extract: LessonExtract): List<ExtractedItem> {
        val source = " ${normalize(extract.sourceText)} "
        return extract.items
            .filter { item ->
                val quote = normalize(item.sourceQuote)
                item.question.isNotBlank() &&
                    item.answer.isNotBlank() &&
                    quote.isNotEmpty() &&
                    // Spaces on both sides: the quote must start and end at a whole word.
                    source.contains(" $quote ")
            }
            .take(MAX_ITEMS)
    }

    /**
     * NFC, lowercase, every character that is not a letter or a digit becomes a space, then one space
     * between words. So "Mùa thu,  lá bàng" and "mùa thu lá bàng" are the same.
     * Combining marks stay. Why: a tone mark that NFC cannot join to its letter must not split the word.
     */
    fun normalize(text: String): String {
        val nfc = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
        val out = StringBuilder(nfc.length)
        var lastWasSpace = true
        var i = 0
        while (i < nfc.length) {
            val cp = nfc.codePointAt(i)
            if (Character.isLetterOrDigit(cp) || isMark(cp)) {
                out.appendCodePoint(cp)
                lastWasSpace = false
            } else if (!lastWasSpace) {
                out.append(' ')
                lastWasSpace = true
            }
            i += Character.charCount(cp)
        }
        return out.toString().trimEnd()
    }

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
        -> true

        else -> false
    }
}
