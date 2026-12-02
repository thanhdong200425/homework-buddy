package com.dong.homeworkbuddy.feature.look

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.sync.ChangeSink
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.core.sync.DecisionSender
import com.dong.homeworkbuddy.feature.check.KidProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * The friend picker of one child (server/CONTRACT.md §20).
 *
 * - "Xong!" sends the profile.look decision first ([decisions]). The tablet changes its data only from the
 *   answer, through [changes] (the same code as a pull). Same idea as RewardsViewModel.
 *   - 200 → apply the change, then [LookEvent.Saved].
 *   - No answer (network, server busy) → [LookTexts.NOT_SENT], the picker stays open. The decisionId of
 *     this choice is kept, so a retry of the same choice is the same decision for the server.
 *   - Any other answer → [LookTexts.ERROR].
 * - The decisionId belongs to the last failed choice (animal + color), not to the screen.
 *   - Why: the server answers a known decisionId with its first answer and writes nothing.
 *   - A retry of the same choice reuses the id. Any other choice gets a new id.
 *   - Only the last failed choice keeps its id. Why: A fails, B is saved, then A again. If A reused its old id,
 *     the server would answer "A" but keep B, and the next pull would bring B back.
 * - One send at a time: [LookUiState.busy] is set at once on the tap, and [mutex] runs the work.
 * - Nothing throws out of this class. Errors become [LookUiState.message].
 */
class LookViewModel(
    private val profileId: String,
    private val loadProfile: suspend (String) -> KidProfile?,
    private val decisions: DecisionSender,
    private val changes: ChangeSink,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel(),
    LookActions {
    private val _uiState = MutableStateFlow(LookUiState())
    val uiState: StateFlow<LookUiState> = _uiState.asStateFlow()

    private val _events = Channel<LookEvent>(Channel.BUFFERED)
    val events: Flow<LookEvent> = _events.receiveAsFlow()

    private val mutex = Mutex()

    /** The last choice ("ANIMAL:COLOR") that got no answer, and its decisionId. Only used inside [mutex]. */
    private var unanswered: Pair<String, String>? = null

    private val state: LookUiState get() = _uiState.value

    init {
        viewModelScope.launch {
            try {
                val profile = loadProfile(profileId)
                _uiState.update {
                    it.copy(
                        loading = false,
                        nickname = profile?.nickname.orEmpty(),
                        animal = profile?.look?.animal,
                        color = profile?.look?.color ?: KidColor.BLUE,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(loading = false, message = LookTexts.ERROR) }
            }
        }
    }

    override fun onPickAnimal(animal: KidAnimal) {
        if (state.busy) return
        _uiState.update { it.copy(animal = animal, message = null) }
    }

    override fun onPickColor(color: KidColor) {
        if (state.busy) return
        _uiState.update { it.copy(color = color, message = null) }
    }

    override fun onSave() {
        if (!state.canSave) return
        val animal = state.animal ?: return
        val color = state.color
        // Set before the coroutine starts, so a second tap in the same frame sees it.
        _uiState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                mutex.withLock {
                    val message = save(animal, color)
                    if (message == null) {
                        _events.send(LookEvent.Saved)
                    } else {
                        _uiState.update { it.copy(message = message) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = LookTexts.ERROR) }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    /** Sends profile.look and applies the answer. Returns the message to show, or null when it was saved. */
    private suspend fun save(animal: KidAnimal, color: KidColor): String? {
        val key = "${animal.name}:${color.name}"
        val decisionId = unanswered?.takeIf { it.first == key }?.second ?: newId()
        unanswered = null
        return when (val result = decisions.decide(Decision.ProfileLook(decisionId, profileId, animal, color))) {
            is AppResult.Ok -> {
                val change = result.value.change
                if (!result.value.applied || change == null) return LookTexts.ERROR
                changes.apply(change)
                null
            }

            is AppResult.Error -> when (result.error) {
                // The server said no on purpose (unknown profile, bad body): a new tap is a new decision.
                is AppError.Rejected -> LookTexts.ERROR

                // No answer: the server may have it. Keep the id for a retry of the same choice.
                else -> {
                    unanswered = key to decisionId
                    LookTexts.NOT_SENT
                }
            }
        }
    }
}
