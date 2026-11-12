package com.dong.homeworkbuddy.feature.reward

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.sync.Change
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.core.sync.DecisionAnswer
import com.dong.homeworkbuddy.core.sync.DecisionSender
import com.dong.homeworkbuddy.core.sync.SyncJson
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.parent.FakeDecisionSender
import com.dong.homeworkbuddy.feature.reward.FakeRewardRepository.Companion.KID
import com.dong.homeworkbuddy.feature.reward.FakeRewardRepository.Companion.grant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

// The decision "server" is FakeDecisionSender (it answers reward.use with REWARD_USED at clock time).
// FakeRewardChangeSink applies the answers like RoomSyncStore. Every fake answers at once, and Main is
// an UnconfinedTestDispatcher, so each action has finished when the call returns.
@OptIn(ExperimentalCoroutinesApi::class)
class RewardsViewModelTest {
    private val clock = FixedAppClock(Instant.parse("2026-11-12T03:00:00Z"))
    private val repo = FakeRewardRepository()
    private val sender = FakeDecisionSender(now = { clock.now() })
    private val changes = FakeRewardChangeSink(repo)
    private var ids = 0

    private val iceCream = grant("g1")
    private val pizza = grant("g2", emoji = "🍕", title = "Ăn pizza", streakDays = 5)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(decisions: DecisionSender = sender) =
        RewardsViewModel(KID, repo, decisions, changes, newId = { "d${++ids}" })

    /** Opens the dialog for [grant] and taps [Dùng] in it. */
    private fun RewardsViewModel.use(grant: RewardGrant) {
        onUse(grant)
        onConfirm()
    }

    private fun rejected(code: String, body: String = """{"code":"$code","message":"x"}""") =
        AppResult.Error(AppError.Rejected(code, body))

    /** The 409 body: the error envelope plus the winner (server/src/shared/api.ts AlreadyDecidedBody). */
    private fun alreadyDecided(winner: ChangeEntry) = rejected(
        "ALREADY_DECIDED",
        buildJsonObject {
            put("code", "ALREADY_DECIDED")
            put("message", "already decided")
            put("winner", SyncJson.encodeToJsonElement(ChangeEntry.serializer(), winner))
        }.toString(),
    )

    @Test
    fun loadSplitsUnusedAndUsed_lastUsedFirst() = runTest {
        val usedEarly = grant("g3", title = "Xem phim", usedAt = Instant.parse("2026-11-05T10:00:00Z"))
        val usedLate = grant("g4", title = "Đi công viên", usedAt = Instant.parse("2026-11-09T10:00:00Z"))
        repo.add(pizza)
        repo.add(usedEarly)
        repo.add(iceCream)
        repo.add(usedLate)
        repo.add(grant("other"), profileId = "kid-4")

        val state = viewModel().uiState.value

        assertFalse(state.loading)
        assertEquals(listOf(pizza, iceCream), state.unused)
        assertEquals(listOf(usedLate, usedEarly), state.used)
        assertNull(state.message)
    }

    @Test
    fun noGrants_isEmptyAndNotLoading() = runTest {
        val state = viewModel().uiState.value

        assertFalse(state.loading)
        assertTrue(state.unused.isEmpty() && state.used.isEmpty())
    }

    @Test
    fun loadError_showsTheErrorMessage() = runTest {
        repo.failure = IllegalStateException("db")

        val state = viewModel().uiState.value

        assertFalse(state.loading)
        assertEquals(RewardTexts.ERROR, state.message)
    }

    @Test
    fun onUse_opensTheDialog_andCancelClosesItWithoutSending() = runTest {
        repo.add(iceCream)
        val vm = viewModel()

        vm.onUse(iceCream)
        assertEquals(iceCream, vm.uiState.value.confirm)
        vm.onCancel()

        assertNull(vm.uiState.value.confirm)
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun usedGrant_cannotBeOpened() = runTest {
        val used = grant("g3", usedAt = Instant.parse("2026-11-05T10:00:00Z"))
        repo.add(used)
        val vm = viewModel()

        vm.onUse(used)
        vm.onConfirm()

        assertNull(vm.uiState.value.confirm)
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun ok_appliesTheChange_movesTheGrantToUsed_andSaysSo() = runTest {
        repo.add(pizza)
        repo.add(iceCream)
        val vm = viewModel()

        vm.use(iceCream)

        assertEquals(listOf<Decision>(Decision.RewardUse("d1", "g1")), sender.sent)
        assertEquals(listOf(Change.RewardUsed("g1", clock.now().toEpochMilli())), changes.applied.map { it.change })
        val state = vm.uiState.value
        assertEquals(listOf(pizza), state.unused)
        assertEquals(listOf(iceCream.copy(usedAt = clock.now())), state.used)
        assertEquals("Em đã dùng 🍦 Ăn kem!", state.message)
        assertNull(state.confirm)
        assertFalse(state.busy)
    }

    @Test
    fun noAnswer_keepsTheGrant_andTheRetrySendsTheSameDecisionId() = runTest {
        repo.add(iceCream)
        sender.answers += AppResult.Error(AppError.Network)
        sender.answers += AppResult.Error(AppError.ServerBusy)
        val vm = viewModel()

        vm.use(iceCream)
        assertEquals(RewardTexts.NOT_SENT, vm.uiState.value.message)
        assertEquals(listOf(iceCream), vm.uiState.value.unused)
        assertTrue(changes.applied.isEmpty())
        assertNull(vm.uiState.value.confirm)

        vm.use(iceCream) // server busy
        assertEquals(RewardTexts.NOT_SENT, vm.uiState.value.message)

        vm.use(iceCream) // now the server answers

        assertEquals(listOf("d1", "d1", "d1"), sender.sent.map { it.decisionId })
        assertEquals("Em đã dùng 🍦 Ăn kem!", vm.uiState.value.message)
        assertTrue(vm.uiState.value.unused.isEmpty())
    }

    @Test
    fun alreadyDecided_appliesTheWinner_andSaysItWasUsed() = runTest {
        repo.add(iceCream)
        val usedAt = Instant.parse("2026-11-11T12:00:00Z")
        sender.answers += alreadyDecided(ChangeEntry(9, "web-or-old", Change.RewardUsed("g1", usedAt.toEpochMilli())))
        val vm = viewModel()

        vm.use(iceCream)

        assertEquals(listOf(9L), changes.applied.map { it.seq })
        val state = vm.uiState.value
        assertEquals(RewardTexts.ALREADY_USED, state.message)
        assertTrue(state.unused.isEmpty())
        assertEquals(listOf(iceCream.copy(usedAt = usedAt)), state.used)
    }

    @Test
    fun alreadyDecidedWithoutAWinner_isAnError_andChangesNothing() = runTest {
        repo.add(iceCream)
        sender.answers += rejected("ALREADY_DECIDED")
        val vm = viewModel()

        vm.use(iceCream)

        assertEquals(RewardTexts.ERROR, vm.uiState.value.message)
        assertTrue(changes.applied.isEmpty())
        assertEquals(listOf(iceCream), vm.uiState.value.unused)
    }

    @Test
    fun notFound_saysSo_andTheNextTapIsANewDecision() = runTest {
        repo.add(iceCream)
        sender.answers += rejected("NOT_FOUND")
        val vm = viewModel()

        vm.use(iceCream)
        assertEquals(RewardTexts.NOT_FOUND, vm.uiState.value.message)
        assertEquals(listOf(iceCream), vm.uiState.value.unused)
        assertTrue(changes.applied.isEmpty())

        vm.use(iceCream)

        // The server said no on purpose, so the first decision is finished.
        assertNotEquals(sender.sent[0].decisionId, sender.sent[1].decisionId)
    }

    @Test
    fun otherRejected_isTheGeneralError() = runTest {
        repo.add(iceCream)
        sender.answers += rejected("INVALID_BODY")
        val vm = viewModel()

        vm.use(iceCream)

        assertEquals(RewardTexts.ERROR, vm.uiState.value.message)
        assertEquals(listOf(iceCream), vm.uiState.value.unused)
    }

    @Test
    fun answerWithoutAChange_isAnError() = runTest {
        repo.add(iceCream)
        sender.answers += AppResult.Ok(DecisionAnswer(applied = true, change = null, message = null))
        val vm = viewModel()

        vm.use(iceCream)

        assertEquals(RewardTexts.ERROR, vm.uiState.value.message)
        assertTrue(changes.applied.isEmpty())
    }

    @Test
    fun doubleTap_sendsOnce_andTheButtonIsBusyUntilTheAnswer() = runTest {
        repo.add(iceCream)
        val gate = CompletableDeferred<Unit>()
        val slow = DecisionSender { decision ->
            gate.await()
            sender.decide(decision)
        }
        val vm = viewModel(slow)

        vm.onUse(iceCream)
        vm.onConfirm()
        vm.onConfirm()
        assertTrue(vm.uiState.value.busy)
        // The cards are disabled too: a tap on a card does nothing while busy.
        vm.onUse(pizza)
        assertEquals(iceCream, vm.uiState.value.confirm)

        gate.complete(Unit)

        assertEquals(1, sender.sent.size)
        assertFalse(vm.uiState.value.busy)
        assertEquals("Em đã dùng 🍦 Ăn kem!", vm.uiState.value.message)
    }

    @Test
    fun cancelWhileBusy_closesTheDialog_andTheAnswerStillShows() = runTest {
        repo.add(iceCream)
        val gate = CompletableDeferred<Unit>()
        val vm = viewModel(
            DecisionSender { decision ->
                gate.await()
                sender.decide(decision)
            },
        )

        vm.use(iceCream)
        vm.onCancel()
        assertNull(vm.uiState.value.confirm)

        gate.complete(Unit)

        assertEquals("Em đã dùng 🍦 Ăn kem!", vm.uiState.value.message)
        assertTrue(vm.uiState.value.unused.isEmpty())
    }
}
