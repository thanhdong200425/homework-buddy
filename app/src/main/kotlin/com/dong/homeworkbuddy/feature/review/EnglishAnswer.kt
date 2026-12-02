package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.text.SpokenLang
import com.dong.homeworkbuddy.core.text.answerLang
import java.text.Normalizer
import java.util.Locale

/**
 * Local grading of English lesson answers (server/CONTRACT.md §19). A match needs no AI call.
 *
 * - The expected answer can list alternatives with `|`: "Monday|On Monday".
 * - `*` in the expected answer matches one or more words. Only personal answers use it
 *   ("I'm * years old"). Such items never go to the AI. A word taken by `*` must have a letter or a
 *   digit, so the template blanks ("___") do not count as an answer.
 * - Short forms are the same as long forms: "I'm" = "I am", "it's" = "it is" (see [CONTRACTIONS]).
 * - TYPED and CHOICE: exact match after [normalize]. One wrong letter is no match.
 * - VOICE: "a", "an" and "the" are ignored on both sides, and an answer without `*` also matches when
 *   only the spaces differ ("o clock" = "o'clock"). Why: the recognizer often drops these short words
 *   or splits a word. Any other missing or wrong word is no match, so the AI decides.
 * - A Vietnamese expected answer ("quả táo"): "nghĩa là" or "là" at the start is dropped on both sides.
 *   No exact match → the AI decides, because "táo" or "trái táo" are right too.
 */
object EnglishAnswer {
    /** Dropped by [normalize]: end marks, commas, quotes, apostrophes and the blank sign `_`. */
    private val DROPPED = Regex("""[.,!?;:"'“”‘’_]""")

    /** Any run of spaces, also no-break and other Unicode spaces (same rule as SpokenText). */
    private val SPACES = Regex("""[\s\p{Z}]+""")
    private val APOSTROPHES = Regex("""[‘’ʼ`´]""")
    private val VIETNAMESE_PREFIXES = listOf("nghĩa là ", "là ")
    private const val WILDCARD = "*"

    /** Words the recognizer often drops. Ignored in VOICE answers only. */
    private val VOICE_IGNORED = setOf("a", "an", "the")

    /** Words with a letter or a digit. `*` can only take such words. */
    private val HAS_LETTER_OR_DIGIT = Regex("""[\p{L}\p{N}]""")

    /**
     * Short forms → long forms, matched as whole words after lower case. The forms without the
     * apostrophe are here too, because children type "im" and "dont". "its" is not here: it is
     * also a real word.
     */
    private val CONTRACTIONS = mapOf(
        "i'm" to "i am", "im" to "i am",
        "it's" to "it is",
        "what's" to "what is", "whats" to "what is",
        "that's" to "that is", "thats" to "that is",
        "there's" to "there is",
        "he's" to "he is", "she's" to "she is",
        "let's" to "let us", "lets" to "let us",
        "you're" to "you are", "we're" to "we are", "they're" to "they are",
        "i've" to "i have",
        "don't" to "do not", "dont" to "do not",
        "doesn't" to "does not", "doesnt" to "does not",
        "isn't" to "is not", "isnt" to "is not",
        "aren't" to "are not", "arent" to "are not",
        "can't" to "can not", "cant" to "can not", "cannot" to "can not",
    )
    private val CONTRACTION_WORD = Regex("""(?<![\p{L}'])[\p{L}]+(?:'[\p{L}]+)?(?![\p{L}'])""")

    /**
     * Lower case, short forms made long, no end marks or quotes, single spaces, trimmed. NFC first:
     * some keyboards type Vietnamese tone marks as separate characters.
     */
    fun normalize(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)
        .lowercase(Locale.ROOT)
        .replace(APOSTROPHES, "'")
        .replace(CONTRACTION_WORD) { CONTRACTIONS[it.value] ?: it.value }
        .replace(DROPPED, "")
        .replace(SPACES, " ")
        .trim()

    /** True when the expected answer has a `*`: the child's own answer, graded only on the tablet. */
    fun isPersonal(expected: String): Boolean = expected.contains(WILDCARD)

    /**
     * True when the expected answer is English and the answer has Vietnamese letters. Such an
     * answer is wrong, even with the right meaning: the child must say or type the English words.
     * Why on the tablet: in the real API test (2026-12-02) Haiku once graded a Vietnamese answer to
     * a read-aloud item as CORRECT.
     */
    fun isWrongLanguage(answer: String, expected: String): Boolean =
        answerLang(expected) == SpokenLang.EN && answerLang(answer) == SpokenLang.VI

    fun matches(answer: String, expected: String, source: AnswerSource): Boolean {
        val given = words(answer)
        if (given.isEmpty()) return false
        return expected.split('|').map { it.trim() }.filter { it.isNotEmpty() }.any { alternative ->
            matchesOne(given, alternative, source)
        }
    }

    private fun matchesOne(given: List<String>, expected: String, source: AnswerSource): Boolean {
        if (answerLang(expected) == SpokenLang.VI) {
            return dropVietnamesePrefix(given.joinToString(" ")) == dropVietnamesePrefix(normalize(expected))
        }
        val pattern = words(expected.replace(WILDCARD, " $WILDCARD "))
        if (pattern.isEmpty()) return false
        if (wildcardMatch(pattern, 0, given, 0)) return true
        if (source != AnswerSource.VOICE) return false
        val heard = given.filter { it !in VOICE_IGNORED }
        val wanted = pattern.filter { it !in VOICE_IGNORED }
        if (heard.isEmpty() || wanted.isEmpty()) return false
        if (wildcardMatch(wanted, 0, heard, 0)) return true
        return WILDCARD !in wanted && heard.joinToString("") == wanted.joinToString("")
    }

    private fun words(s: String): List<String> = normalize(s).split(' ').filter { it.isNotEmpty() }

    private fun dropVietnamesePrefix(s: String): String =
        VIETNAMESE_PREFIXES.firstOrNull { s.startsWith(it) }?.let { s.removePrefix(it).trim() } ?: s

    /** `*` matches one or more words that have a letter or a digit. Other words must be equal. */
    private fun wildcardMatch(pattern: List<String>, p: Int, given: List<String>, g: Int): Boolean {
        if (p == pattern.size) return g == given.size
        if (pattern[p] == WILDCARD) {
            // Take 1, 2, … words for this `*`, and leave the rest to the next pattern words.
            var next = g
            while (next < given.size && HAS_LETTER_OR_DIGIT.containsMatchIn(given[next])) {
                next++
                if (wildcardMatch(pattern, p + 1, given, next)) return true
            }
            return false
        }
        return g < given.size && pattern[p] == given[g] && wildcardMatch(pattern, p + 1, given, g + 1)
    }
}
