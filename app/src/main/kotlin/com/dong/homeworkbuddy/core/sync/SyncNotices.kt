package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.data.dao.SyncNoticeDao
import com.dong.homeworkbuddy.core.data.entities.SyncNoticeEntity
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** A short note for the parent, for example "Bài này đã được xử lý trên web". */
data class SyncNotice(val id: String, val text: String, val at: Instant)

/** The notes that parent mode shows until the parent closes them. */
interface SyncNoticeStore {
    suspend fun add(text: String, at: Instant)

    /** Oldest first. */
    suspend fun unseen(): List<SyncNotice>

    suspend fun markSeen(id: String)
}

/** [SyncNoticeStore] with the Room table sync_notices. */
class RoomSyncNotices(
    private val dao: SyncNoticeDao,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : SyncNoticeStore {
    override suspend fun add(text: String, at: Instant) {
        dao.insert(SyncNoticeEntity(id = newId(), text = text, at = at.truncatedTo(ChronoUnit.MILLIS), seen = false))
    }

    override suspend fun unseen(): List<SyncNotice> = dao.unseen().map { SyncNotice(it.id, it.text, it.at) }

    override suspend fun markSeen(id: String) {
        dao.markSeen(id)
    }
}
