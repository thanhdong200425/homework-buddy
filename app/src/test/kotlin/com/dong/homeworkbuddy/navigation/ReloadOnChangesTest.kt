package com.dong.homeworkbuddy.navigation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

// The reload rule of Home and KidMenu in AppNavigation, without Compose.
@OptIn(ExperimentalCoroutinesApi::class)
class ReloadOnChangesTest {
    // PullApplier.appliedBatches in the app.
    private val changes = MutableStateFlow(0L)
    private var loads = 0
    private var reloads = 0

    /** Starts the helper like a produceState of a screen that is on top. */
    private fun TestScope.screenOnTop(
        load: suspend () -> Unit = { loads++ },
        reload: suspend () -> Unit = { reloads++ },
    ) = backgroundScope.launch { loadAndReloadOnChanges(changes, load, reload) }

    @Test
    fun firstLoadRunsOnceAndEachChangeGivesOneReload() = runTest {
        screenOnTop()
        runCurrent()
        assertEquals(1, loads)
        assertEquals(0, reloads)

        changes.value = 1
        runCurrent()
        changes.value = 2
        runCurrent()

        // Home: the first load (with the wait for the server) never runs again on a reload.
        assertEquals(1, loads)
        assertEquals(2, reloads)
    }

    @Test
    fun noChangeMeansNoReload() = runTest {
        // A count from earlier pulls is not a new change for this screen.
        changes.value = 7

        screenOnTop()
        runCurrent()

        assertEquals(1, loads)
        assertEquals(0, reloads)
    }

    @Test
    fun changesWhileTheFirstLoadWaitsGiveOneReloadAfterIt() = runTest {
        // Home on the first start: the load waits for the server. A pull applies changes meanwhile.
        val serverAnswers = CompletableDeferred<Unit>()
        screenOnTop(load = {
            serverAnswers.await()
            loads++
        })
        runCurrent()
        changes.value = 1
        changes.value = 2
        runCurrent()
        // No reload while the first load still waits: it would replace the spinner with an empty list.
        assertEquals(0, reloads)

        serverAnswers.complete(Unit)
        runCurrent()

        assertEquals(1, loads)
        assertEquals(1, reloads)
    }

    @Test
    fun manyChangesDuringOneReloadGiveOnlyOneMoreReload() = runTest {
        var slow: CompletableDeferred<Unit>? = CompletableDeferred()
        screenOnTop(reload = {
            slow?.await()
            reloads++
        })
        runCurrent()
        changes.value = 1
        runCurrent()

        // Three more pulls with changes while the first reload still reads the database.
        changes.value = 2
        changes.value = 3
        changes.value = 4
        val gate = slow!!
        slow = null
        gate.complete(Unit)
        runCurrent()

        assertEquals(2, reloads)
    }

    @Test
    fun withoutAReloadTheLoadRunsAgain() = runTest {
        // KidMenu: the due count and the streak use the same function for both.
        backgroundScope.launch { loadAndReloadOnChanges(changes, load = { loads++ }) }
        runCurrent()

        changes.value = 1
        runCurrent()

        assertEquals(2, loads)
    }

    @Test
    fun noReloadAfterTheScreenLeftTheTop() = runTest {
        val screen = screenOnTop()
        runCurrent()

        // produceState cancels the helper when its key onTop changes.
        screen.cancel()
        changes.value = 1
        runCurrent()

        assertEquals(0, reloads)
    }
}
