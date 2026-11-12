package com.dong.homeworkbuddy.feature.parent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {
    // Low count in tests for speed. The real default is checked once below.
    private val iterations = 1_000

    @Test
    fun saltIs16RandomBytes() {
        val first = PinHasher.newSalt()
        val second = PinHasher.newSalt()

        assertEquals(16, first.size)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun samePinAndSaltGiveSameHash() {
        val salt = PinHasher.newSalt()

        assertArrayEquals(PinHasher.hash("1234", salt, iterations), PinHasher.hash("1234", salt, iterations))
    }

    @Test
    fun hashIs256Bits() {
        assertEquals(32, PinHasher.hash("1234", PinHasher.newSalt()).size)
    }

    @Test
    fun differentSaltGivesDifferentHash() {
        val first = PinHasher.hash("1234", PinHasher.newSalt(), iterations)
        val second = PinHasher.hash("1234", PinHasher.newSalt(), iterations)

        assertFalse(first.contentEquals(second))
    }

    @Test
    fun differentPinGivesDifferentHash() {
        val salt = PinHasher.newSalt()

        assertFalse(PinHasher.hash("1234", salt, iterations).contentEquals(PinHasher.hash("1235", salt, iterations)))
    }

    @Test
    fun matchesOnlyRightPinAndIterations() {
        val salt = PinHasher.newSalt()
        val expected = PinHasher.hash("2468", salt, iterations)

        assertTrue(PinHasher.matches("2468", salt, expected, iterations))
        assertFalse(PinHasher.matches("2469", salt, expected, iterations))
        assertFalse(PinHasher.matches("2468", PinHasher.newSalt(), expected, iterations))
        assertFalse(PinHasher.matches("2468", salt, expected, iterations + 1))
    }

    @Test
    fun validPinIs4To6AsciiDigits() {
        listOf("1234", "00000", "123456").forEach { assertTrue(it, PinHasher.isValidPin(it)) }
        listOf("", "123", "1234567", "12a4", " 1234", "12 34", "-123", "١٢٣٤").forEach {
            assertFalse(it, PinHasher.isValidPin(it))
        }
    }
}
