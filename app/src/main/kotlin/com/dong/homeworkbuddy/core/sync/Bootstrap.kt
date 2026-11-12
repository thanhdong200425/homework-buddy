package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppResult

/**
 * Runs before the sample profiles are made (server/CONTRACT.md §9, plan P2.2 "Cài lại app").
 *
 * - Profiles on the tablet already → nothing to do (no request).
 * - The server has profiles (a reinstall) → they come back with the READY lessons, their review items and
 *   the schedule, and the pull cursor. No sample profiles.
 *   Why: otherwise the web would show 4 children and the review schedule would be lost.
 * - The server has no profile (the very first install) → [seed] runs, as before v2.
 * - Any error (no network, no token, server down) → [seed] runs too, so the app always has profiles.
 */
class Bootstrap(private val remote: BootstrapRemote, private val store: BootstrapStore) {
    suspend fun ensureProfiles(seed: suspend () -> Unit) {
        if (store.hasProfiles()) return
        val answer = remote.bootstrap()
        if (answer is AppResult.Ok && answer.value.profiles.isNotEmpty()) {
            // False: profiles were added meanwhile. Then the table is not empty and seeding is not needed.
            store.restore(answer.value)
            return
        }
        seed()
    }
}
