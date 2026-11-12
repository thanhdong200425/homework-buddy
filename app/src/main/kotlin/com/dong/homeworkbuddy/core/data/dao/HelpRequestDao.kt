package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import com.dong.homeworkbuddy.core.data.entities.HelpRequestEntity
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.help.NotifyResult
import java.time.Instant

/**
 * Help requests. Every update with a missing id changes nothing (no error).
 * - rowid breaks ties when two requests have the same time. SQLite gives each new row a larger rowid.
 * - 'OPEN' and 'RESOLVED' in the SQL are [HelpStatus] names: Room saves enums by name.
 */
@Dao
interface HelpRequestDao {
    @Insert
    suspend fun insert(request: HelpRequestEntity)

    @Query("SELECT * FROM help_requests WHERE id = :id")
    suspend fun byId(id: String): HelpRequestEntity?

    @Query("SELECT COUNT(*) FROM check_sessions WHERE id = :id")
    suspend fun sessionCount(id: String): Int

    @Query("SELECT COUNT(*) FROM questions WHERE id = :id")
    suspend fun questionCount(id: String): Int

    /**
     * Inserts [request]. A sessionId or questionId that does not exist (any more) is saved as null.
     * - Why: the screen can hold an old question id after a new read replaced the questions.
     *   The foreign key would then fail. A null link is the same result as SET NULL a moment later.
     * - Why one transaction: the check and the insert cannot be split by a delete.
     * - A missing profileId still fails (foreign key): a request without a child has no meaning.
     */
    @Transaction
    suspend fun insertWithExistingLinks(request: HelpRequestEntity): HelpRequestEntity {
        val saved = request.copy(
            sessionId = request.sessionId?.takeIf { sessionCount(it) > 0 },
            questionId = request.questionId?.takeIf { questionCount(it) > 0 },
        )
        insert(saved)
        return saved
    }

    @Query("UPDATE help_requests SET notifyResult = :result, notifiedAt = :at WHERE id = :id")
    suspend fun markNotified(id: String, result: NotifyResult, at: Instant)

    @Query("SELECT * FROM help_requests WHERE status = :status ORDER BY createdAt DESC, rowid DESC")
    suspend fun withStatusNewestFirst(status: HelpStatus): List<HelpRequestEntity>

    /**
     * OPEN → RESOLVED with the note. A request that is already RESOLVED does not change.
     * Why: a second tap must not move resolvedAt or replace a note the child may have seen already.
     */
    @Query(
        """
        UPDATE help_requests SET status = 'RESOLVED', parentNote = :note, resolvedAt = :at
        WHERE id = :id AND status = 'OPEN'
        """,
    )
    suspend fun resolve(id: String, note: String, at: Instant)

    /**
     * Same as [resolve], but returns the number of changed rows: 1 when the request was OPEN, else 0.
     * v2 sync (core/sync/RoomSyncStore) uses it in the transaction that also changes the question.
     */
    @Query(
        """
        UPDATE help_requests SET status = 'RESOLVED', parentNote = :note, resolvedAt = :at
        WHERE id = :id AND status = 'OPEN'
        """,
    )
    suspend fun resolveIfOpen(id: String, note: String, at: Instant): Int

    /** In the order the child asked (createdAt), so the answers follow the homework order. */
    @Query(
        """
        SELECT * FROM help_requests
        WHERE profileId = :profileId AND status = 'RESOLVED' AND seenByKid = 0
        ORDER BY createdAt ASC, rowid ASC
        """,
    )
    suspend fun unseenResolved(profileId: String): List<HelpRequestEntity>

    /**
     * Only RESOLVED requests change.
     * Why: an OPEN request marked "seen" would never show its answer to the child after it is resolved.
     */
    @Query("UPDATE help_requests SET seenByKid = 1 WHERE id IN (:ids) AND status = 'RESOLVED'")
    suspend fun markSeen(ids: List<String>)
}
