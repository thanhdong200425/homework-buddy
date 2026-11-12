package com.dong.homeworkbuddy.feature.parent

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Hashes the parent PIN with PBKDF2. The PIN itself is never stored. */
object PinHasher {
    const val DEFAULT_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"

    fun newSalt(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(SALT_BYTES).also(random::nextBytes)

    fun hash(pin: String, salt: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** Constant-time compare, so the time does not show how many bytes match. */
    fun matches(pin: String, salt: ByteArray, expected: ByteArray, iterations: Int): Boolean =
        MessageDigest.isEqual(hash(pin, salt, iterations), expected)

    /**
     * 4 to 6 ASCII digits. We check '0'..'9' and not Char.isDigit(): isDigit() also accepts
     * other digits like "٣", which the number pad cannot type.
     */
    fun isValidPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it in '0'..'9' }
}
