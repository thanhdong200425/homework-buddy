package com.dong.homeworkbuddy.navigation

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter

/**
 * Runs [load] now, then [reload] each time [changes] goes up. It never returns: the screen's
 * produceState cancels it when the screen leaves the top.
 * - [changes] counts the server changes that the tablet applied (PullApplier.appliedBatches).
 * - The count is read before [load]. So a change that comes during [load] still gives one reload.
 * - Many changes during one slow reload give only one more reload: a StateFlow keeps only the newest value.
 * - Home passes a [reload] that only reads the local profiles. So the "wait for the server" loop runs
 *   only in [load], never again on a reload.
 */
internal suspend fun loadAndReloadOnChanges(
    changes: StateFlow<Long>,
    load: suspend () -> Unit,
    reload: suspend () -> Unit = load,
) {
    val seen = changes.value
    load()
    changes.filter { it != seen }.collect { reload() }
}
