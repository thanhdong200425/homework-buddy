package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.common.ErrorReporter
import com.dong.homeworkbuddy.core.data.dao.AppEventDao
import com.dong.homeworkbuddy.core.data.entities.AppEventEntity
import com.dong.homeworkbuddy.core.time.AppClock
import kotlinx.coroutines.CancellationException
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * [ErrorReporter] with the Room table app_events. Its insert trigger sends each event to the server.
 * - Never throws: an error while recording an error is dropped (the contract of ErrorReporter).
 * - [detail] is cut to [MAX_DETAIL] characters. It must hold only a class name and a short code.
 */
class RoomErrorReporter(
    private val dao: AppEventDao,
    private val clock: AppClock,
    private val appVersion: String,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ErrorReporter {
    override suspend fun record(kind: AppEventKind, detail: String, profileId: String?) {
        try {
            dao.insert(
                AppEventEntity(
                    id = newId(),
                    profileId = profileId,
                    kind = kind,
                    detail = detail.take(MAX_DETAIL),
                    appVersion = appVersion,
                    at = clock.now().truncatedTo(ChronoUnit.MILLIS),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Dropped on purpose: see the class comment.
        }
    }

    companion object {
        const val MAX_DETAIL = 200
    }
}
