package com.dong.homeworkbuddy.feature.parent

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Duration
import java.time.Instant
import java.util.Base64

class PinStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var dataStore: DataStore<Preferences>
    private var clock: Instant = Instant.parse("2026-11-11T08:00:00Z")

    @Before
    fun setUp() {
        dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            tmp.newFolder().resolve("parent_pin.preferences_pb")
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    // Low iteration count so the tests run fast.
    private fun store(iterations: Int = 1_000) = PinStore(dataStore, now = { clock }, iterations = iterations)

    private suspend fun PinStore.wrongTimes(count: Int) = List(count) { verify("0000") }

    @Test
    fun noPinBeforeSet() = runTest {
        val store = store()

        assertFalse(store.hasPin())
        assertEquals(PinCheck.NoPin, store.verify("1234"))
    }

    @Test
    fun rightPinIsOkAndWrongPinIsWrong() = runTest {
        val store = store()

        assertEquals(AppResult.Ok(Unit), store.set("1234"))

        assertTrue(store.hasPin())
        assertEquals(PinCheck.Ok, store.verify("1234"))
        assertEquals(PinCheck.Wrong, store.verify("4321"))
        assertEquals(PinCheck.Wrong, store.verify("12"))
    }

    @Test
    fun invalidPinIsRejected() = runTest {
        val store = store()

        assertEquals(AppResult.Error(AppError.Unexpected("invalid pin")), store.set("12a4"))
        assertEquals(AppResult.Error(AppError.Unexpected("invalid pin")), store.set("1234567"))
        assertFalse(store.hasPin())
    }

    @Test
    fun pinIsNotStored() = runTest {
        store().set("135790")

        val values = dataStore.data.first().asMap().values.map { it.toString() }
        assertFalse(values.toString(), values.any { it.contains("135790") })
    }

    @Test
    fun fifthWrongTryLocksForOneMinute() = runTest {
        val store = store()
        store.set("1234")

        assertEquals(List(4) { PinCheck.Wrong }, store.wrongTimes(4))

        val until = clock.plus(Duration.ofMinutes(1))
        assertEquals(PinCheck.Locked(until), store.verify("0000"))
    }

    @Test
    fun rightPinIsLockedDuringLock() = runTest {
        val store = store()
        store.set("1234")
        store.wrongTimes(5)
        val until = clock.plus(Duration.ofMinutes(1))

        clock = clock.plusSeconds(59)

        assertEquals(PinCheck.Locked(until), store.verify("1234"))
        assertEquals(PinCheck.Locked(until), store.verify("0000"))
    }

    @Test
    fun unlocksAfterOneMinute() = runTest {
        val store = store()
        store.set("1234")
        store.wrongTimes(5)

        clock = clock.plus(Duration.ofMinutes(1))

        assertEquals(PinCheck.Ok, store.verify("1234"))
    }

    @Test
    fun afterLockEndsThereAreFiveNewTries() = runTest {
        val store = store()
        store.set("1234")
        store.wrongTimes(5)
        clock = clock.plus(Duration.ofMinutes(1))

        assertEquals(List(4) { PinCheck.Wrong }, store.wrongTimes(4))
        assertEquals(PinCheck.Locked(clock.plus(Duration.ofMinutes(1))), store.verify("0000"))
    }

    @Test
    fun rightPinResetsWrongCounter() = runTest {
        val store = store()
        store.set("1234")

        store.wrongTimes(4)
        assertEquals(PinCheck.Ok, store.verify("1234"))

        assertEquals(List(4) { PinCheck.Wrong }, store.wrongTimes(4))
    }

    @Test
    fun lockIsKeptForNewPinStoreObject() = runTest {
        store().set("1234")
        store().wrongTimes(5)

        assertTrue(store().verify("1234") is PinCheck.Locked)
    }

    @Test
    fun storedIterationsAreUsedForVerify() = runTest {
        store(iterations = 1_000).set("1234")

        assertEquals(PinCheck.Ok, store(iterations = 2_000).verify("1234"))
    }

    @Test
    fun newPinReplacesOldPinAndClearsLock() = runTest {
        val store = store()
        store.set("1234")
        store.wrongTimes(5)

        store.set("5678")

        assertEquals(PinCheck.Ok, store.verify("5678"))
        assertEquals(PinCheck.Wrong, store.verify("1234"))
    }

    // ---------- v2: setHash (a PIN set on the web) ----------

    /** What the browser sends for [pin]: Base64 salt and PBKDF2 hash, like PinHasher. */
    private fun webHash(pin: String, iterations: Int = 100_000): Triple<String, String, Int> {
        val salt = PinHasher.newSalt()
        val hash = PinHasher.hash(pin, salt, iterations)
        return Triple(Base64.getEncoder().encodeToString(salt), Base64.getEncoder().encodeToString(hash), iterations)
    }

    @Test
    fun setHashReplacesThePinWithTheWebOne() = runTest {
        val store = store()
        store.set("1234")
        val (salt, hash, iterations) = webHash("8642")

        assertEquals(AppResult.Ok(Unit), store.setHash(salt, hash, iterations))

        assertEquals(PinCheck.Ok, store.verify("8642"))
        assertEquals(PinCheck.Wrong, store.verify("1234"))
    }

    @Test
    fun setHashClearsTheWrongCounterAndTheLock() = runTest {
        val store = store()
        store.set("1234")
        store.wrongTimes(5)
        assertTrue(store.verify("1234") is PinCheck.Locked)
        val (salt, hash, iterations) = webHash("8642")

        store.setHash(salt, hash, iterations)

        assertEquals(PinCheck.Ok, store.verify("8642"))
        // A fresh counter: 4 wrong tries do not lock.
        assertEquals(List(4) { PinCheck.Wrong }, store.wrongTimes(4))
    }

    @Test
    fun setHashWithoutAnOldPinWorks() = runTest {
        val store = store()
        val (salt, hash, iterations) = webHash("8642")

        store.setHash(salt, hash, iterations)

        assertTrue(store.hasPin())
        assertEquals(PinCheck.Ok, store.verify("8642"))
    }

    @Test
    fun badHashChangesNothing() = runTest {
        val store = store()
        store.set("1234")
        val (salt, hash, _) = webHash("8642")

        val bad = AppResult.Error(AppError.Unexpected("invalid pin hash"))
        assertEquals(bad, store.setHash("not base64!", hash, 120_000))
        assertEquals(bad, store.setHash(salt, "", 120_000))
        assertEquals(bad, store.setHash(salt, hash, 99_999))
        assertEquals(bad, store.setHash(salt, hash, 1_000_001))

        assertEquals(PinCheck.Ok, store.verify("1234"))
    }
}
