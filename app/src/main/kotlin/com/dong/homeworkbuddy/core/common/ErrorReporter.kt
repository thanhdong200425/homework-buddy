package com.dong.homeworkbuddy.core.common

// Contract (v2). android-sync implements it with the Room table `app_events` (synced to the server).
// android-ai calls it (AI client errors, crash files). Change this file only with the integrator.

/** Kinds of app errors. Same names as `AppEventKind` in server/src/shared/api.ts. */
enum class AppEventKind { CRASH, NETWORK, PHOTO_SAVE, AI_CLIENT, OTHER }

/**
 * Records one app error for the dashboard.
 * [detail]: an error class name and a short code only. Never child text, never a token or a key.
 * Must not throw: an error while recording an error is dropped.
 */
fun interface ErrorReporter {
    suspend fun record(kind: AppEventKind, detail: String, profileId: String?)
}
