package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.help.NotifyResult
import java.time.Instant

/**
 * One "call the older sibling" request. Same fields as [com.dong.homeworkbuddy.feature.help.HelpRequest].
 * - profile deleted → the request is deleted (CASCADE).
 * - session deleted → the request is deleted (CASCADE).
 *   Why: the request only makes sense with the session's photos and questions, and those go with the
 *   session too. With SET NULL, an OPEN request with nothing to show would stay in parent mode forever.
 *   Today a session is only deleted with its profile, so this changes nothing yet.
 * - question deleted → questionId becomes null (SET NULL). The request stays as a page-level request.
 *   Why: a new read of the page replaces all questions of the session (QuestionDao.replaceForSession),
 *   but the child still asked for help and the parent must still see it.
 * - v6: REVIEW_EXPLAIN requests ("Nhờ anh/chị giải thích" in a review session) have [reviewItemId] and
 *   [reviewSessionId], and sessionId = questionId = null. Why not sessionId: it points to check_sessions.
 *   The two new columns have no foreign key (server/CONTRACT.md §16.2), so MIGRATION_5_6 only adds columns.
 */
@Entity(
    tableName = "help_requests",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CheckSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = QuestionEntity::class,
            parentColumns = ["id"],
            childColumns = ["questionId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    // One index per foreign key: without it, SQLite reads the whole table on each parent delete.
    // status: parent mode lists the OPEN requests, the child sees the RESOLVED ones.
    indices = [
        Index(value = ["profileId"]),
        Index(value = ["sessionId"]),
        Index(value = ["questionId"]),
        Index(value = ["status"]),
    ],
)
data class HelpRequestEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    val profileId: String,
    // Null only when there was no session yet.
    val sessionId: String?,
    // Null for a page-level request, or after the question was replaced.
    val questionId: String?,
    // Saved by name, for example "CANNOT_GRADE".
    val reason: HelpReason,
    // Saved by name: "OPEN" or "RESOLVED".
    val status: HelpStatus,
    val createdAt: Instant,
    // Null until the Telegram worker has tried once.
    val notifyResult: NotifyResult?,
    val notifiedAt: Instant?,
    val resolvedAt: Instant?,
    // "" when the parent wrote no note. REVIEW_EXPLAIN: the explanation, or "" (explained in person).
    val parentNote: String,
    val seenByKid: Boolean,
    // v6, REVIEW_EXPLAIN only: the review item the child asked about. Null for other reasons.
    // The last two columns, because MIGRATION_5_6 adds them at the end of the table.
    val reviewItemId: String?,
    // v6, REVIEW_EXPLAIN only: the review session of that tap. Null for other reasons.
    val reviewSessionId: String?,
    // v8, REVIEW_EXPLAIN only: the variant the child saw (server/CONTRACT.md §18). Null = the root question.
    val reviewVariantId: String? = null,
)
