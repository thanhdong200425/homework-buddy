package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.common.ErrorReporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Applies one server change on the tablet. ParentViewModel uses it for decision answers. */
fun interface ChangeSink {
    suspend fun apply(entry: ChangeEntry)
}

/** Where a new PIN from the web goes. PinStore.setHash in the app. */
fun interface PinSink {
    suspend fun setHash(salt: String, hash: String, iterations: Int): AppResult<Unit>
}

/**
 * Applies server changes: the pull answers, and the answers of the tablet's own decisions (the same code).
 *
 * - The database part is one write transaction with applying = 1 ([ChangeStore.apply]).
 * - PIN_SET goes to [pins] after the commit, once per decisionId, and only when salt and hash are there.
 *   Why after the commit: if the transaction fails, the cursor is not saved and the same PIN comes again
 *   in the next pull. The PIN then changes only once, together with the rest.
 *   Why null is skipped: the server removes salt and hash after this tablet pulled past the row once.
 * - Skipped changes (see [ChangeStore.apply]) are reported to [reporter] after the commit. Why after:
 *   inside the transaction applying = 1, so the app_events row would not be synced.
 * - [appliedBatches] goes up after the commit, so the open screen can read the new data.
 */
class PullApplier(private val store: ChangeStore, private val pins: PinSink, private val reporter: ErrorReporter) :
    ChangeSink {
    private val pinLock = Mutex()
    private val appliedPins = mutableSetOf<String>()
    private val batches = MutableStateFlow(0L)

    /**
     * Goes up by 1 after each pull page or decision answer that applied at least one change.
     * Home and KidMenu read their data again when it changes (AppNavigation).
     * - It does not change for an empty pull, or when every change was skipped.
     * - Why a counter and not an event: a screen reads the count before it loads. Then it can see a
     *   change that came during the load. An event sent at that time would be lost.
     */
    val appliedBatches: StateFlow<Long> = batches.asStateFlow()

    suspend fun cursor(): Long = store.pullCursor()

    suspend fun needsReviewQueueRestore(): Boolean = store.needsReviewQueueRestore()

    suspend fun needsReviewVariantsRestore(): Boolean = store.needsReviewVariantsRestore()

    /**
     * Applies the changes and saves [PullAnswer.cursor] in the same transaction.
     * The restore lists come after the changes: the server made them at the end of the pull, so they are newer.
     */
    suspend fun applyPull(answer: PullAnswer) {
        afterCommit(answer.changes, store.apply(answer.changes, answer.cursor))
        answer.reviewQueue?.let {
            store.restoreReviewQueue(it)
            if (it.isNotEmpty()) batches.update { count -> count + 1 }
        }
        answer.reviewVariants?.let {
            store.restoreReviewVariants(it)
            if (it.isNotEmpty()) batches.update { count -> count + 1 }
        }
    }

    /** A decision answer: the change only, the pull cursor stays. */
    override suspend fun apply(entry: ChangeEntry) {
        afterCommit(listOf(entry), store.apply(listOf(entry), cursor = null))
    }

    private suspend fun afterCommit(entries: List<ChangeEntry>, skipped: List<String>) {
        // [ChangeStore.apply] returns one kind for each skipped change.
        if (entries.size > skipped.size) batches.update { it + 1 }
        skipped.forEach { kind -> reporter.record(AppEventKind.OTHER, "PullApplier:SKIPPED_$kind", null) }
        // Only the newest PIN counts. The older ones are replaced by it anyway.
        val pin = entries.lastOrNull { it.change is Change.PinSet } ?: return
        val change = pin.change as Change.PinSet
        val salt = change.salt ?: return
        val hash = change.hash ?: return
        pinLock.withLock {
            if (pin.decisionId in appliedPins) return
            if (pins.setHash(salt, hash, change.iterations) is AppResult.Ok) {
                appliedPins += pin.decisionId
            } else {
                reporter.record(AppEventKind.OTHER, "PullApplier:PIN_NOT_SAVED", null)
            }
        }
    }
}
