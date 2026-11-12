package com.dong.homeworkbuddy.shared

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.character.StreakCalculator
import com.dong.homeworkbuddy.feature.check.ArithmeticChecker
import com.dong.homeworkbuddy.feature.check.MathHints
import com.dong.homeworkbuddy.feature.check.MathVerdict
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * Runs the test cases that the server (TypeScript) also runs, so both versions give the same results.
 *
 * - The files live in `server/test/fixtures/`. The unit-test working directory is the `app/` module.
 * - streak-cases.json → [StreakCalculator]. arithmetic-cases.json → [ArithmeticChecker].
 *   math-hints-cases.json → [MathHints].
 * - Each case has a "note". A failure message starts with it.
 */
class SharedFixturesTest {
    private fun fixture(name: String): JsonObject {
        val file = File("../server/test/fixtures/$name")
        assertTrue("Missing ${file.path}", file.exists())
        return Json.parseToJsonElement(file.readText()).jsonObject
    }

    private fun JsonElement.string(key: String): String = jsonObject.getValue(key).jsonPrimitive.content

    private fun JsonElement.strings(key: String): List<String> =
        jsonObject.getValue(key).jsonArray.map { it.jsonPrimitive.content }

    private fun JsonElement.cases(key: String): List<JsonElement> = jsonObject.getValue(key).jsonArray

    private fun JsonElement.mathItem(): MathItem = MathItem(
        left = string("left"),
        op = string("op"),
        right = string("right"),
        result = string("result"),
        blank = MathBlank.valueOf(string("blank")),
    )

    @Test
    fun streakCurrent() {
        val cases = fixture("streak-cases.json").cases("current")
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val doneDays = case.strings("doneDays").map(LocalDate::parse).toSet()
            val today = LocalDate.parse(case.string("today"))
            val expected = case.jsonObject.getValue("expected").jsonPrimitive.int

            assertEquals(case.string("note"), expected, StreakCalculator.current(doneDays, today))
        }
    }

    @Test
    fun streakDoneDays() {
        val cases = fixture("streak-cases.json").cases("doneDays")
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val note = case.string("note")
            val clock = FixedAppClock(Instant.parse(case.string("now")))
            val completedAt = case.strings("completedAt").map(Instant::parse)

            val doneDays = StreakCalculator.doneDays(completedAt, clock)

            assertEquals(note, case.strings("expected").map(LocalDate::parse).toSet(), doneDays)
            val expectedStreak = case.jsonObject.getValue("expectedStreak").jsonPrimitive.int
            assertEquals(note, expectedStreak, StreakCalculator.current(doneDays, clock.today()))
        }
    }

    @Test
    fun arithmeticCheck() {
        val cases = fixture("arithmetic-cases.json").cases("check")
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val item = case.jsonObject.getValue("item").mathItem()
            val type = QuestionType.valueOf(case.string("type"))
            val expected = case.jsonObject.getValue("expected")
            val verdict = when (expected.string("kind")) {
                "CORRECT" -> MathVerdict.Correct
                "INCORRECT" -> MathVerdict.Incorrect(expected.string("expected"))
                "CANNOT_PARSE" -> MathVerdict.CannotParse
                else -> error("Unknown kind in '${case.string("note")}'")
            }

            assertEquals(case.string("note"), verdict, ArithmeticChecker.check(item, type))
        }
    }

    @Test
    fun arithmeticParseNumber() {
        val cases = fixture("arithmetic-cases.json").cases("parseNumber")
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val expected = case.jsonObject.getValue("expected")
            val value = if (expected is JsonNull) null else expected.jsonPrimitive.content

            val parsed = ArithmeticChecker.parseNumber(case.string("text"))

            assertEquals(case.string("note"), value, parsed?.toString())
        }
    }

    @Test
    fun mathHints() {
        val cases = fixture("math-hints-cases.json").cases("cases")
        assertTrue(cases.isNotEmpty())
        for (case in cases) {
            val item = case.jsonObject.getValue("item").mathItem()
            val type = QuestionType.valueOf(case.string("type"))

            assertEquals(case.string("note"), case.strings("expected"), MathHints.hintsFor(item, type))
        }
    }
}
