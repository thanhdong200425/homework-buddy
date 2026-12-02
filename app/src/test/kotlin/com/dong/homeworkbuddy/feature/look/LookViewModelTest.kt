package com.dong.homeworkbuddy.feature.look

import app.cash.turbine.test
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.KidLook
import com.dong.homeworkbuddy.core.sync.Change
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.ChangeSink
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.parent.FakeDecisionSender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

// FakeDecisionSender answers profile.look with PROFILE_LOOK_SET. Main is an UnconfinedTestDispatcher, so each
// action has finished when the call returns (except where a test holds the sender on purpose).
@OptIn(ExperimentalCoroutinesApi::class)
class LookViewModelTest {
    private val sender = FakeDecisionSender(now = { Instant.EPOCH })
    private val applied = mutableListOf<ChangeEntry>()
    private val changes = ChangeSink { applied += it }
    private var ids = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(profile: KidProfile? = KidProfile(KID, "Na", 2)) =
        LookViewModel(KID, loadProfile = { profile }, decisions = sender, changes = changes, newId = { "d${++ids}" })

    @Test
    fun noLookYet_nothingPicked_blueColor_cannotSave() {
        val vm = viewModel()

        val state = vm.uiState.value
        assertFalse(state.loading)
        assertEquals("Na", state.nickname)
        assertNull(state.animal)
        assertEquals(KidColor.BLUE, state.color)
        assertFalse(state.canSave)
        vm.onSave()
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun savedLookIsPreselected() {
        val vm = viewModel(KidProfile(KID, "Na", 2, KidLook(KidAnimal.DRAGON, KidColor.PINK)))

        assertEquals(KidAnimal.DRAGON, vm.uiState.value.animal)
        assertEquals(KidColor.PINK, vm.uiState.value.color)
        assertTrue(vm.uiState.value.canSave)
    }

    @Test
    fun save_sendsProfileLook_appliesTheAnswer_andClosesThePicker() = runTest {
        val vm = viewModel()
        vm.onPickAnimal(KidAnimal.TIGER)
        vm.onPickColor(KidColor.ORANGE)

        vm.events.test {
            vm.onSave()
            assertEquals(LookEvent.Saved, awaitItem())
        }

        assertEquals(listOf(Decision.ProfileLook("d1", KID, KidAnimal.TIGER, KidColor.ORANGE)), sender.sent)
        assertEquals(Change.ProfileLookSet(KID, KidAnimal.TIGER, KidColor.ORANGE), applied.single().change)
        assertFalse(vm.uiState.value.busy)
        assertNull(vm.uiState.value.message)
    }

    @Test
    fun noAnswer_showsWifiMessage_staysOpen_andTheRetryKeepsTheDecisionId() {
        val vm = viewModel()
        vm.onPickAnimal(KidAnimal.PIG)
        sender.answers += AppResult.Error(AppError.Network)

        vm.onSave()

        assertEquals(LookTexts.NOT_SENT, vm.uiState.value.message)
        assertTrue(applied.isEmpty())
        vm.onSave()
        assertEquals(listOf("d1", "d1"), sender.sent.map { it.decisionId })
        assertEquals(1, applied.size)
    }

    @Test
    fun aNewChoiceAfterAFailedSendGetsANewDecisionId() {
        // Why: the server answers a known decisionId with its first answer, so the new choice needs a new id.
        val vm = viewModel()
        vm.onPickAnimal(KidAnimal.PIG)
        sender.answers += AppResult.Error(AppError.Network)
        vm.onSave()

        vm.onPickAnimal(KidAnimal.DOG)
        vm.onSave()

        assertEquals(listOf("d1", "d2"), sender.sent.map { it.decisionId })
        assertEquals(KidAnimal.DOG, (applied.single().change as Change.ProfileLookSet).animal)
    }

    @Test
    fun goingBackToAnOlderFailedChoiceGetsANewDecisionId() {
        // A fails (the server may have saved it), B is saved, then A again. A must not reuse its old id:
        // the server would answer "A" but keep B.
        val vm = viewModel()
        vm.onPickAnimal(KidAnimal.TIGER)
        sender.answers += AppResult.Error(AppError.Network)
        vm.onSave()
        vm.onPickAnimal(KidAnimal.DOG)
        vm.onSave()

        vm.onPickAnimal(KidAnimal.TIGER)
        vm.onSave()

        assertEquals(listOf("d1", "d2", "d3"), sender.sent.map { it.decisionId })
    }

    @Test
    fun twoFailuresThenTheFirstChoiceAgainGetsANewDecisionId() {
        val vm = viewModel()
        vm.onPickAnimal(KidAnimal.TIGER)
        sender.answers += AppResult.Error(AppError.Network)
        vm.onSave()
        vm.onPickAnimal(KidAnimal.DOG)
        sender.answers += AppResult.Error(AppError.Network)
        vm.onSave()

        vm.onPickAnimal(KidAnimal.TIGER)
        vm.onSave()

        assertEquals(listOf("d1", "d2", "d3"), sender.sent.map { it.decisionId })
    }

    @Test
    fun rejected_showsTheError_andTheNextTapIsANewDecision() {
        val vm = viewModel()
        vm.onPickAnimal(KidAnimal.RAT)
        sender.answers += AppResult.Error(AppError.Rejected(code = "NOT_FOUND", body = "{}"))

        vm.onSave()
        vm.onSave()

        assertEquals(listOf("d1", "d2"), sender.sent.map { it.decisionId })
        assertTrue(applied.size == 1)
    }

    @Test
    fun doubleTap_sendsOnce() {
        val gate = CompletableDeferred<Unit>()
        val slow = FakeDecisionSender(now = { Instant.EPOCH })
        val vm = LookViewModel(
            KID,
            loadProfile = { KidProfile(KID, "Na", 2) },
            decisions = { decision ->
                gate.await()
                slow.decide(decision)
            },
            changes = changes,
            newId = { "d${++ids}" },
        )
        vm.onPickAnimal(KidAnimal.OX)

        vm.onSave()
        vm.onSave()
        assertTrue(vm.uiState.value.busy)
        gate.complete(Unit)

        assertEquals(1, slow.sent.size)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun picksAreIgnoredWhileBusy() {
        val gate = CompletableDeferred<Unit>()
        val vm = LookViewModel(
            KID,
            loadProfile = { KidProfile(KID, "Na", 2) },
            decisions = { decision ->
                gate.await()
                sender.decide(decision)
            },
            changes = changes,
        )
        vm.onPickAnimal(KidAnimal.OX)
        vm.onSave()

        vm.onPickAnimal(KidAnimal.HORSE)
        vm.onPickColor(KidColor.YELLOW)
        gate.complete(Unit)

        assertEquals(KidAnimal.OX, (sender.sent.single() as Decision.ProfileLook).animal)
        assertEquals(KidColor.BLUE, (sender.sent.single() as Decision.ProfileLook).color)
    }

    @Test
    fun loadFails_showsTheError_andStillLetsTheChildPick() {
        val vm = LookViewModel(KID, loadProfile = { error("db") }, decisions = sender, changes = changes)

        assertEquals(LookTexts.ERROR, vm.uiState.value.message)
        assertFalse(vm.uiState.value.loading)
        vm.onPickAnimal(KidAnimal.CAT)
        assertTrue(vm.uiState.value.canSave)
    }

    private companion object {
        const val KID = "p1"
    }
}
