package com.dong.homeworkbuddy.feature.parent

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.Base64

sealed interface PinCheck {
    data object Ok : PinCheck

    data object Wrong : PinCheck

    /** Too many wrong tries. Every try before [until] returns Locked, even the right PIN. */
    data class Locked(val until: Instant) : PinCheck

    /** No PIN was set yet. */
    data object NoPin : PinCheck
}

/**
 * Keeps the parent PIN as salt + PBKDF2 hash + iteration count (Base64). Never the PIN itself.
 *
 * - 5 wrong tries in a row lock the PIN for 1 minute.
 * - A right PIN resets the wrong counter.
 * - If the store cannot be read, it fails closed: verify() returns Wrong and hasPin() returns true,
 *   so the UI does not offer "create a new PIN".
 * - set() always replaces the PIN. The UI must call it only inside parent mode.
 */
class PinStore(
    private val dataStore: DataStore<Preferences>,
    private val now: () -> Instant,
    private val iterations: Int = PinHasher.DEFAULT_ITERATIONS,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
) {
    /** Returns true when the store cannot be read, so the UI asks for the PIN (fail closed). */
    suspend fun hasPin(): Boolean = try {
        dataStore.data.first()[HASH] != null
    } catch (e: IOException) {
        true
    }

    /** Saves a new PIN. Also clears the wrong counter and the lock. */
    suspend fun set(pin: String): AppResult<Unit> {
        if (!PinHasher.isValidPin(pin)) return AppResult.Error(AppError.Unexpected("invalid pin"))
        val salt = PinHasher.newSalt()
        val hash = withContext(cpu) { PinHasher.hash(pin, salt, iterations) }
        return try {
            dataStore.edit { prefs ->
                prefs[SALT] = base64(salt)
                prefs[HASH] = base64(hash)
                prefs[ITERATIONS] = iterations
                prefs.remove(FAILED_TRIES)
                prefs.remove(LOCKED_UNTIL)
            }
            AppResult.Ok(Unit)
        } catch (e: IOException) {
            AppResult.Error(AppError.Unexpected("pin store write failed"))
        }
    }

    /**
     * v2: a PIN set on the web (the PIN_SET change). The browser made [salt] and [hash] (Base64) with the
     * same PBKDF2 as [PinHasher], so the tablet never sees the PIN.
     * - Writes the three values in one edit, and clears the wrong counter and the lock.
     * - Bad Base64, an empty value or [iterations] outside 100 000..1 000 000 → error, nothing changes.
     *   Why: a broken hash would lock the parent out of parent mode.
     */
    suspend fun setHash(salt: String, hash: String, iterations: Int): AppResult<Unit> {
        val valid = iterations in WEB_ITERATIONS &&
            try {
                unbase64(salt).isNotEmpty() && unbase64(hash).isNotEmpty()
            } catch (e: IllegalArgumentException) {
                false
            }
        if (!valid) return AppResult.Error(AppError.Unexpected("invalid pin hash"))
        return try {
            dataStore.edit { prefs ->
                prefs[SALT] = salt
                prefs[HASH] = hash
                prefs[ITERATIONS] = iterations
                prefs.remove(FAILED_TRIES)
                prefs.remove(LOCKED_UNTIL)
            }
            AppResult.Ok(Unit)
        } catch (e: IOException) {
            AppResult.Error(AppError.Unexpected("pin store write failed"))
        }
    }

    /** Returns Wrong when the store cannot be read or written (fail closed). */
    suspend fun verify(pin: String): PinCheck {
        var result: PinCheck = PinCheck.Wrong
        try {
            // Read, check, and update the counter in one edit, so two fast tries cannot both
            // read the same counter value.
            dataStore.edit { prefs -> result = check(prefs, pin) }
        } catch (e: IOException) {
            return PinCheck.Wrong
        } catch (e: IllegalArgumentException) {
            // Broken Base64 in the store.
            return PinCheck.Wrong
        }
        return result
    }

    private suspend fun check(prefs: MutablePreferences, pin: String): PinCheck {
        val salt = prefs[SALT]
        val hash = prefs[HASH]
        val storedIterations = prefs[ITERATIONS]
        if (salt == null || hash == null || storedIterations == null) return PinCheck.NoPin

        val current = now()
        val lockedUntil = prefs[LOCKED_UNTIL]?.let(Instant::ofEpochMilli)
        if (lockedUntil != null && current.isBefore(lockedUntil)) return PinCheck.Locked(lockedUntil)

        // Use the stored iteration count, not this.iterations: old PINs still work after we
        // raise the default.
        val right = PinHasher.isValidPin(pin) &&
            withContext(cpu) { PinHasher.matches(pin, unbase64(salt), unbase64(hash), storedIterations) }
        if (right) {
            prefs.remove(FAILED_TRIES)
            prefs.remove(LOCKED_UNTIL)
            return PinCheck.Ok
        }

        val failed = (prefs[FAILED_TRIES] ?: 0) + 1
        if (failed >= MAX_WRONG_TRIES) {
            val until = current.plus(LOCK_TIME)
            prefs[LOCKED_UNTIL] = until.toEpochMilli()
            // Start again from 0, so after the lock ends there are 5 new tries.
            prefs.remove(FAILED_TRIES)
            return PinCheck.Locked(until)
        }
        prefs[FAILED_TRIES] = failed
        return PinCheck.Wrong
    }

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun unbase64(text: String): ByteArray = Base64.getDecoder().decode(text)

    private companion object {
        const val MAX_WRONG_TRIES = 5
        val LOCK_TIME: Duration = Duration.ofMinutes(1)

        /** The iteration range the server accepts for pin.set (server/src/shared/api.ts). */
        val WEB_ITERATIONS = 100_000..1_000_000

        val SALT = stringPreferencesKey("pin_salt")
        val HASH = stringPreferencesKey("pin_hash")
        val ITERATIONS = intPreferencesKey("pin_iterations")
        val FAILED_TRIES = intPreferencesKey("pin_failed_tries")
        val LOCKED_UNTIL = longPreferencesKey("pin_locked_until_ms")
    }
}
