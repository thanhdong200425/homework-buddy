package com.dong.homeworkbuddy.feature.reward

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.sync.ChangeSink
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.core.sync.DecisionSender
import com.dong.homeworkbuddy.core.sync.SyncApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * The rewards screen of one child: the earned rewards, and "Dùng" (use one).
 *
 * - Using a reward is the reward.use decision. It is POSTed first ([decisions]). The tablet changes its
 *   data only from the answer, through [changes] (the same code as a pull). Same idea as ParentViewModel.
 *   - No answer (network, server busy) → "Chưa gửi được…" and nothing changes. The decisionId is kept,
 *     so a retry is the same decision for the server (it may have arrived before the error).
 *   - ALREADY_DECIDED → the winning change is applied, then "Phần thưởng này đã được dùng rồi."
 *   - NOT_FOUND → "Không tìm thấy phần thưởng này."
 * - One send at a time: [RewardsUiState.busy] is set at once on the tap, and [mutex] runs the work.
 *   So a double tap sends only one decision.
 * - Nothing throws out of this class. Errors become [RewardsUiState.message].
 */
class RewardsViewModel(
    private val profileId: String,
    private val repo: RewardRepository,
    private val decisions: DecisionSender,
    private val changes: ChangeSink,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel(),
    RewardsActions {
    private val _uiState = MutableStateFlow(RewardsUiState())
    val uiState: StateFlow<RewardsUiState> = _uiState.asStateFlow()

    private val mutex = Mutex()

    /**
     * The decisionId of each grant whose reward.use has no answer yet. Only read and written inside [mutex].
     * Why: if the first try reached the server but its answer was lost, the retry with the same id gets
     * the same result back. A new id would get ALREADY_DECIDED.
     */
    private val unanswered = mutableMapOf<String, String>()

    private val state: RewardsUiState get() = _uiState.value

    init {
        viewModelScope.launch {
            try {
                mutex.withLock { load() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(loading = false, message = RewardTexts.ERROR) }
            }
        }
    }

    override fun onUse(grant: RewardGrant) {
        if (state.busy || grant.usedAt != null) return
        _uiState.update { it.copy(confirm = grant, message = null) }
    }

    /**
     * Closes the dialog. It also works while busy: the send goes on, and its message shows after the answer.
     * Why: a slow network must not keep the child in the dialog.
     */
    override fun onCancel() {
        _uiState.update { it.copy(confirm = null) }
    }

    override fun onConfirm() {
        val grant = state.confirm ?: return
        if (state.busy) return
        // Set before the coroutine starts, so a second tap in the same frame sees it.
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                mutex.withLock {
                    val message = use(grant)
                    _uiState.update { it.copy(confirm = null, message = message) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(confirm = null, message = RewardTexts.ERROR) }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    /** Sends reward.use for [grant], applies the answer, and returns the message to show. */
    private suspend fun use(grant: RewardGrant): String {
        val decisionId = unanswered.getOrPut(grant.id, newId)
        return when (val result = decisions.decide(Decision.RewardUse(decisionId, grant.id))) {
            is AppResult.Ok -> {
                unanswered.remove(grant.id)
                val change = result.value.change
                if (!result.value.applied || change == null) return RewardTexts.ERROR
                changes.apply(change)
                load()
                rewardUsedMessage(grant)
            }

            is AppResult.Error -> when (val error = result.error) {
                // The server said no on purpose: the decision is finished, a new tap is a new decision.
                is AppError.Rejected -> {
                    unanswered.remove(grant.id)
                    when (error.code) {
                        ALREADY_DECIDED -> {
                            val winner = SyncApi.winnerOf(error) ?: return RewardTexts.ERROR
                            changes.apply(winner)
                            load()
                            RewardTexts.ALREADY_USED
                        }

                        NOT_FOUND -> RewardTexts.NOT_FOUND

                        else -> RewardTexts.ERROR
                    }
                }

                // No answer: the server may have it. Keep the id for the retry.
                else -> RewardTexts.NOT_SENT
            }
        }
    }

    private suspend fun load() {
        val all = repo.grants(profileId)
        _uiState.update { current ->
            current.copy(
                loading = false,
                unused = all.filter { it.usedAt == null },
                used = all.filter { it.usedAt != null }.sortedByDescending { it.usedAt },
            )
        }
    }

    private companion object {
        const val ALREADY_DECIDED = "ALREADY_DECIDED"
        const val NOT_FOUND = "NOT_FOUND"
    }
}
