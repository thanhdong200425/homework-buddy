package com.dong.homeworkbuddy.core.text

import java.text.Normalizer

/**
 * Markup for English lessons (server/CONTRACT.md §19). Pure Kotlin, so unit tests can run it.
 *
 * - `{en:text}`: English text. The screen shows it in another color, the speaker reads it in en-US.
 * - `{nghe:text}`: listen only. Not shown. A "🎧 Nghe" button reads it in en-US.
 * - `{chon:a|b|c}`: 2 to 4 options. The screen shows big buttons. Not shown as text, not spoken.
 * - Text outside braces is Vietnamese.
 * - A brace that does not match this format stays plain text. It never throws.
 *
 * The server has a copy of [englishLevel] in TypeScript (`server/src/shared/english-level.ts`).
 * Both sides use the same test examples, so they give the same order.
 */
enum class SpokenLang { VI, EN }

/** One piece of text for the speaker, with its language. */
data class SpeechPart(val text: String, val lang: SpokenLang)

sealed interface TextPart {
    data class Plain(val text: String) : TextPart

    data class English(val text: String) : TextPart

    data class Listen(val text: String) : TextPart

    data class Choice(val options: List<String>) : TextPart
}

/** `{en:…}`, `{nghe:…}` or `{chon:…}`. The content has no other brace. */
private val MARKUP = Regex("""\{(en|nghe|chon):([^{}]*)\}""")

private const val MIN_OPTIONS = 2
private const val MAX_OPTIONS = 4

/** An English answer with this many words or more is a sentence (level 4). */
private const val SENTENCE_WORDS = 3

/** Any run of spaces, also no-break and other Unicode spaces. The server splits words the same way. */
private val WORD_SPACES = Regex("""[\s\p{Z}]+""")

/** Splits [text] into parts. Plain parts next to each other are joined. */
fun parseSpoken(text: String): List<TextPart> {
    val parts = mutableListOf<TextPart>()
    val plain = StringBuilder()
    var last = 0
    for (match in MARKUP.findAll(text)) {
        val part = markupPart(match.groupValues[1], match.groupValues[2]) ?: continue
        plain.append(text, last, match.range.first)
        if (plain.isNotEmpty()) parts += TextPart.Plain(plain.toString())
        plain.clear()
        parts += part
        last = match.range.last + 1
    }
    plain.append(text, last, text.length)
    if (plain.isNotEmpty()) parts += TextPart.Plain(plain.toString())
    return parts
}

/** Null when the content does not match the format: then the brace stays plain text. */
private fun markupPart(kind: String, content: String): TextPart? {
    val value = content.trim()
    if (value.isEmpty()) return null
    return when (kind) {
        "en" -> TextPart.English(value)

        "nghe" -> TextPart.Listen(value)

        else -> {
            val options = value.split('|').map { it.trim() }
            val valid = options.size in MIN_OPTIONS..MAX_OPTIONS && options.none { it.isEmpty() }
            if (valid) TextPart.Choice(options) else null
        }
    }
}

/** The text the child reads: Plain and English parts. Listen and Choice parts are left out. */
fun displayText(parts: List<TextPart>): String = parts
    .joinToString("") { part ->
        when (part) {
            is TextPart.Plain -> part.text
            is TextPart.English -> part.text
            is TextPart.Listen, is TextPart.Choice -> " "
        }
    }
    .lines()
    .joinToString("\n") { it.replace(Regex("""[ \t]+"""), " ").trim() }
    .trim()

/** What the 🔊 button reads: Plain → vi-VN, English and Listen → en-US. Choice options are not read. */
fun speechParts(parts: List<TextPart>): List<SpeechPart> = parts.mapNotNull { part ->
    when (part) {
        is TextPart.Plain -> part.text.trim().takeIf { it.isNotEmpty() }?.let { SpeechPart(it, SpokenLang.VI) }
        is TextPart.English -> SpeechPart(part.text, SpokenLang.EN)
        is TextPart.Listen -> SpeechPart(part.text, SpokenLang.EN)
        is TextPart.Choice -> null
    }
}

/**
 * Blanks for the child to fill: "___", "M _ _ _", "......", "…", and the " / " between words to put in order.
 * A run of them, with spaces between, is one blank.
 */
private val BLANKS =
    Regex("""(?:[\s\p{Z}]*(?:_+|…+|\.{3,})|[\s\p{Z}]+/(?=[\s\p{Z}]))(?:[\s\p{Z}]*(?:_+|…+|\.{3,}|/))*""")

private val SPACES = Regex("""[\s\p{Z}]+""")

/**
 * The text a voice should read. Each blank becomes a short pause (", "), so the voice never reads
 * "underscore underscore …" or "slash". Returns "" when nothing is left to read.
 */
fun speakableText(text: String): String {
    val spoken = text.replace(BLANKS, ", ").replace(SPACES, " ").trim().trimStart(',', ' ')
    return if (spoken.any { it.isLetterOrDigit() }) spoken else ""
}

/** The options of the first `{chon:}`, or null when the text has none. */
fun choiceOptions(parts: List<TextPart>): List<String>? =
    parts.firstNotNullOfOrNull { (it as? TextPart.Choice)?.options }

/** Combining marks of Vietnamese letters after NFD: tones, circumflex, breve and horn. */
private val VIETNAMESE_MARKS = setOf(
    '̀', // grave (à)
    '́', // acute (á)
    '̂', // circumflex (â, ê, ô)
    '̃', // tilde (ã)
    '̆', // breve (ă)
    '̉', // hook above (ả)
    '̛', // horn (ơ, ư)
    '̣', // dot below (ạ)
)

/**
 * VI when [answer] has any Vietnamese letter (đ, ă, â, ê, ô, ơ, ư) or tone mark. Else EN.
 * - Vietnamese without tone marks ("ba") counts as EN. The prompts ask Claude for full tone marks.
 */
fun answerLang(answer: String): SpokenLang {
    val decomposed = Normalizer.normalize(answer, Normalizer.Form.NFD)
    val vietnamese = decomposed.any { it in VIETNAMESE_MARKS || it == 'đ' || it == 'Đ' }
    return if (vietnamese) SpokenLang.VI else SpokenLang.EN
}

/**
 * How hard an English item is, 1 (easiest) to 4. Review sessions show easy cards first.
 * 1. The question has a valid `{chon:}` (2–4 options): the child taps a button.
 * 2. The answer is Vietnamese: the child says the meaning.
 * 3. The answer is English with 1 or 2 words.
 * 4. The answer is English with 3 words or more (a sentence).
 * A word is a piece of the trimmed answer between spaces.
 */
fun englishLevel(question: String, answer: String): Int = when {
    choiceOptions(parseSpoken(question)) != null -> 1
    answerLang(answer) == SpokenLang.VI -> 2
    answer.split(WORD_SPACES).count { it.isNotEmpty() } >= SENTENCE_WORDS -> 4
    else -> 3
}
