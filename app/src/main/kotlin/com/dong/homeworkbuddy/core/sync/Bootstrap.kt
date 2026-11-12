package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult

/**
 * Runs before the sample profiles are made (server/CONTRACT.md §9, plan P2.2 "Cài lại app").
 *
 * - Profiles on the tablet already → nothing to do (no request).
 * - The server has profiles (a reinstall) → they come back with the READY lessons, their review items and
 *   the schedule, and the pull cursor. No sample profiles.
 *   Why: otherwise the web would show 4 children and the review schedule would be lost.
 * - The server has no profile (the very first install) → [seed] runs, as before v2.
 * - No server configured (empty URL or token: MissingConfig) → [seed] runs: there is nothing to clash with.
 * - Any other error (no network, server down) → an error and NO seed. The caller tries again later.
 *   Why: seeding here made new profile ids, and when the network came back the server had 4 children
 *   (found in the v2 P2 test: first start of a reinstalled app without network).
 */
class Bootstrap(private val remote: BootstrapRemote, private val store: BootstrapStore) {
    suspend fun ensureProfiles(seed: suspend () -> Unit): AppResult<Unit> {
        if (store.hasProfiles()) return AppResult.Ok(Unit)
        return when (val answer = remote.bootstrap()) {
            is AppResult.Ok -> {
                // restore() returns false when profiles were added meanwhile: then nothing else is needed.
                if (answer.value.profiles.isNotEmpty()) store.restore(answer.value) else seed()
                AppResult.Ok(Unit)
            }

            is AppResult.Error -> if (answer.error == AppError.MissingConfig) {
                seed()
                AppResult.Ok(Unit)
            } else {
                answer
            }
        }
    }
}
