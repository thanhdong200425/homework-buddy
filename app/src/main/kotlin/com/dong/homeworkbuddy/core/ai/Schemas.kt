package com.dong.homeworkbuddy.core.ai

import kotlinx.serialization.Serializable

// Data shapes that Claude returns (structured outputs), as our server sends them to the tablet.
// Same shapes as `ReadResult` and `GradeResult` in server/src/shared/api.ts. The JSON schemas live on
// the server (server/src/worker/ai/schemas/): every object has additionalProperties = false and lists
// all its fields in "required". So every field is always present, and "not used" is "" or an empty list.

@Serializable
enum class ImageQuality { CLEAR, BLURRY, UNREADABLE }

@Serializable
enum class QuestionType { ARITHMETIC, FILL_BLANK, COMPARE, WORD_PROBLEM, READING, OTHER }

/** Which part of a [MathItem] the student wrote. The other parts are printed in the task. */
@Serializable
enum class MathBlank { LEFT, OP, RIGHT, RESULT, NONE }

/**
 * One short math item, copied exactly as written.
 * - ARITHMETIC: `left op right = result`. The student wrote [result]. [blank] = RESULT.
 * - FILL_BLANK: for example "35 + __ = 50". The student's number is in the blank part, and [blank] names it.
 * - COMPARE: for example "45 __ 38". [op] is the sign the student wrote (">", "<" or "="), [result] is "".
 *   [blank] = OP.
 * - Any other question type: all fields are "" and [blank] = NONE.
 * [op] is one of "+", "-", "×", ":", ">", "<", "=" or "".
 */
@Serializable
data class MathItem(val left: String, val op: String, val right: String, val result: String, val blank: MathBlank)

@Serializable
data class ReadQuestion(
    /** The label printed in the task, for example "Bài 2a". */
    val label: String,
    val type: QuestionType,
    /** The printed task text. */
    val taskText: String,
    /** The student's handwriting, one line per item, copied exactly (mistakes included). */
    val answerLines: List<String>,
    val math: MathItem,
    /** Words or numbers the model is not sure about. */
    val unsure: List<String>,
)

@Serializable
data class ReadResult(
    val imageQuality: ImageQuality,
    /** The reading passage, for reading-comprehension tasks. "" if there is none. */
    val passageText: String,
    val questions: List<ReadQuestion>,
)

@Serializable
enum class Verdict { CORRECT, INCORRECT, CANNOT_GRADE }

@Serializable
data class GradeResult(
    val verdict: Verdict,
    /** Short, specific and kind. Vietnamese, for a child in grade 2 or 4. */
    val messageForKid: String,
    /** Three hint levels: gentle, more direct, then a similar worked example. Empty when CORRECT. */
    val hints: List<String>,
    /** Why the model cannot grade. "" unless verdict = CANNOT_GRADE. */
    val cannotGradeReason: String,
)
