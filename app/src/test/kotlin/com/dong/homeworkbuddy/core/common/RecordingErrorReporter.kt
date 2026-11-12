package com.dong.homeworkbuddy.core.common

/** A fake [ErrorReporter] that keeps every event. [error] makes it throw (it should not, but may). */
class RecordingErrorReporter : ErrorReporter {
    data class Event(val kind: AppEventKind, val detail: String, val profileId: String?)

    val events = mutableListOf<Event>()
    var error: Exception? = null

    override suspend fun record(kind: AppEventKind, detail: String, profileId: String?) {
        error?.let { throw it }
        events += Event(kind, detail, profileId)
    }
}
