package com.dong.homeworkbuddy.core.sync

import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.AttemptEntity
import com.dong.homeworkbuddy.core.data.entities.CheckSessionEntity
import com.dong.homeworkbuddy.core.data.entities.HelpRequestEntity
import com.dong.homeworkbuddy.core.data.entities.LessonEntity
import com.dong.homeworkbuddy.core.data.entities.LessonPageEntity
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.QuestionEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewItemEntity
import com.dong.homeworkbuddy.core.data.entities.RewardGrantEntity
import com.dong.homeworkbuddy.core.data.entities.SyncOutboxEntity
import com.dong.homeworkbuddy.feature.check.AttemptSource
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.review.LessonStatus
import java.time.Instant
import java.time.LocalDate

// Rows and raw SQL helpers for the sync instrumented tests. The values are the same kind the app writes.

const val MATH_JSON = """{"left":"27","op":"+","right":"18","result":"44","blank":"RESULT"}"""

fun profile(id: String = "p1") = ProfileEntity(id = id, nickname = "Na", grade = 2)

fun session(id: String = "s1", profileId: String = "p1") =
    CheckSessionEntity(id = id, profileId = profileId, startedAt = Instant.ofEpochMilli(1_000), completedAt = null)

fun question(id: String = "q1", sessionId: String = "s1", label: String = "Bài 1a") = QuestionEntity(
    id = id,
    sessionId = sessionId,
    index = 0,
    label = label,
    type = QuestionType.ARITHMETIC,
    taskText = "Tính:",
    passageText = "",
    readAnswer = "27 + 18 = 44",
    mathJson = MATH_JSON,
    unsureJson = "[]",
    confirmedAnswer = "27 + 18 = 44",
    confirmedMathJson = null,
    readFixedByKid = false,
    status = QuestionStatus.NEEDS_HELP,
    outcome = null,
    helpLevel = 0,
    hintsJson = """["a"]""",
    messageForKid = "",
    wrongAttempts = 1,
)

fun attempt(id: String = "a1", questionId: String = "q1", correct: Boolean? = null) = AttemptEntity(
    id = id,
    questionId = questionId,
    answer = "44",
    source = AttemptSource.KEYPAD,
    correct = correct,
    at = Instant.ofEpochMilli(1_500),
)

fun helpRequest(id: String = "h1", questionId: String? = "q1", status: HelpStatus = HelpStatus.OPEN) =
    HelpRequestEntity(
        id = id,
        profileId = "p1",
        sessionId = "s1",
        questionId = questionId,
        reason = HelpReason.CANNOT_GRADE,
        status = status,
        createdAt = Instant.ofEpochMilli(2_000),
        notifyResult = null,
        notifiedAt = null,
        resolvedAt = null,
        parentNote = "",
        seenByKid = false,
        reviewItemId = null,
        reviewSessionId = null,
    )

/** A REVIEW_EXPLAIN request ("Nhờ anh/chị giải thích"): no check session, no question. */
fun explainRequest(id: String = "h9", itemId: String = "i1", status: HelpStatus = HelpStatus.OPEN) =
    helpRequest(id = id, questionId = null, status = status).copy(
        sessionId = null,
        reason = HelpReason.REVIEW_EXPLAIN,
        reviewItemId = itemId,
        reviewSessionId = "rs1",
    )

fun lesson(id: String = "l1", status: LessonStatus = LessonStatus.DRAFT) = LessonEntity(
    id = id,
    profileId = "p1",
    subject = Subject.TIENG_VIET,
    title = "",
    sourceText = "",
    status = status,
    extracted = false,
    createdAt = Instant.ofEpochMilli(3_000),
    submittedAt = null,
    reviewedAt = null,
    notifyResult = null,
    notifiedAt = null,
)

fun page(id: String, lessonId: String = "l1") =
    LessonPageEntity(id = id, lessonId = lessonId, path = "lessons/$lessonId/$id.jpg")

fun item(id: String, lessonId: String = "l1", position: Int = 0, similarOf: String? = null) = ReviewItemEntity(
    id = id,
    lessonId = lessonId,
    profileId = "p1",
    position = position,
    question = "Hỏi",
    answer = "Đáp",
    hint = "",
    criteria = "",
    sourceQuote = "",
    origin = ReviewOrigin.BOOK,
    box = 1,
    dueDate = null,
    lastResultCorrect = null,
    createdOrder = 0,
    similarOf = similarOf,
)

fun rewardGrant(
    id: String,
    profileId: String = "p1",
    earnedAt: Long = 9_000,
    streakDays: Int = 3,
    usedAt: Long? = null,
    seenByKid: Boolean = false,
) = RewardGrantEntity(
    id = id,
    profileId = profileId,
    emoji = "🍦",
    title = "Ăn kem",
    streakDays = streakDays,
    earnedOn = LocalDate.of(2026, 11, 12),
    earnedAt = Instant.ofEpochMilli(earnedAt),
    usedAt = usedAt?.let(Instant::ofEpochMilli),
    seenByKid = seenByKid,
)

/** The outbox as (table, id, op), in seq order. */
suspend fun AppDatabase.outboxKeys(): List<Triple<String, String, String>> =
    syncDao().outbox().map { Triple(it.tableName, it.rowId, it.op) }

suspend fun AppDatabase.outboxEntry(table: String, id: String): SyncOutboxEntity? =
    syncDao().outbox().firstOrNull { it.tableName == table && it.rowId == id }

/** Runs one SQL statement on the writer connection (no Room DAO: for deletes the app has no DAO for). */
suspend fun AppDatabase.exec(sql: String) {
    useWriterConnection { connection -> connection.usePrepared(sql) { it.step() } }
}

/** Every row of [sql]: INTEGER → Long, REAL → Double, TEXT → String, NULL → null. */
suspend fun AppDatabase.rows(sql: String): List<List<Any?>> = useReaderConnection { connection ->
    connection.usePrepared(sql) { st ->
        buildList {
            while (st.step()) {
                add(
                    List(st.getColumnCount()) { index ->
                        when (st.getColumnType(index)) {
                            5 -> null
                            1 -> st.getLong(index)
                            2 -> st.getDouble(index)
                            else -> st.getText(index)
                        }
                    },
                )
            }
        }
    }
}

/** Names of the sync triggers in sqlite_master. */
suspend fun AppDatabase.syncTriggerNames(): Set<String> =
    rows("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'").map { it[0] as String }.toSet()
