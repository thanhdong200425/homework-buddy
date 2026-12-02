package com.dong.homeworkbuddy.core.sync

import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import androidx.sqlite.SQLiteStatement
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.LessonEntity
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewItemEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.data.entities.RewardGrantEntity
import com.dong.homeworkbuddy.core.data.entities.kidLookOf
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.check.toCheckQuestion
import com.dong.homeworkbuddy.feature.check.toEntity
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.review.LessonStatus
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate

/**
 * [OutboxStore], [ChangeStore] and [BootstrapStore] with Room.
 * - [json] reads and writes the JSON columns of questions, the same way as RoomCheckRepository.
 * - Server data is written with applying = 1 inside the same write transaction (see SyncTables.kt).
 */
class RoomSyncStore(private val db: AppDatabase, private val json: Json) :
    OutboxStore,
    ChangeStore,
    BootstrapStore {
    private val syncDao = db.syncDao()

    // ---------- OutboxStore ----------

    override suspend fun readBatch(limit: Int): OutboxBatch = db.withReadTransaction {
        val installId = usePrepared("SELECT installId FROM sync_state WHERE id = 1") { st ->
            if (st.step()) st.getText(0) else ""
        }
        val entries = usePrepared(
            "SELECT tableName, rowId, op, seq FROM sync_outbox ORDER BY $OUTBOX_ORDER_SQL, seq, rowid LIMIT ?",
        ) { st ->
            st.bindLong(1, limit.toLong())
            buildList {
                while (st.step()) add(Entry(st.getText(0), st.getText(1), st.getText(2), st.getLong(3)))
            }
        }.filter { it.table in SYNC_TABLE_NAMES }

        val rows = HashMap<String, JsonObject>()
        for ((table, group) in entries.filter { it.op == OP_UPSERT }.groupBy { it.table }) {
            val marks = group.joinToString(", ") { "?" }
            usePrepared("SELECT $ROW_COLUMNS FROM $table WHERE id IN ($marks)") { st ->
                group.forEachIndexed { index, entry -> st.bindText(index + 1, entry.rowId) }
                while (st.step()) {
                    val row = readRow(st)
                    val id = (row["id"] as? JsonPrimitive)?.content ?: continue
                    rows["$table:$id"] = row
                }
            }
        }
        OutboxBatch(
            installId = installId,
            rows = entries.map { entry ->
                val row = if (entry.op == OP_UPSERT) rows["${entry.table}:${entry.rowId}"] else null
                PushRow(
                    table = entry.table,
                    id = entry.rowId,
                    op = if (row == null) OP_DELETE else OP_UPSERT,
                    seq = entry.seq,
                    row = row ?: JsonNull,
                )
            },
        )
    }

    override suspend fun deleteAcked(rows: List<PushRow>) {
        if (rows.isEmpty()) return
        db.withWriteTransaction {
            rows.forEach { syncDao.deleteEntry(it.table, it.id, it.seq) }
        }
    }

    override suspend fun outboxSize(): Int = syncDao.outboxCount()

    // ---------- ChangeStore ----------

    override suspend fun pullCursor(): Long = syncDao.pullCursor() ?: 0

    override suspend fun needsReviewQueueRestore(): Boolean = syncDao.state()?.reviewQueueRestored != true

    override suspend fun restoreReviewQueue(items: List<ReviewQueueState>) {
        db.withWriteTransaction {
            syncDao.setApplying(true)
            items.forEach { applyQueue(it) }
            syncDao.markReviewQueueRestored()
            syncDao.setApplying(false)
        }
    }

    private suspend fun applyQueue(queue: ReviewQueueState) {
        db.reviewItemDao().applyQueue(
            queue.itemId,
            queue.retired,
            queue.skipRevision,
            queue.skippedRevision,
            queue.retiredByParent,
        )
    }

    override suspend fun needsReviewVariantsRestore(): Boolean = syncDao.state()?.reviewVariantsRestored != true

    /** review_variants has no trigger, but applying = 1 keeps the rule "server data never queues". */
    override suspend fun restoreReviewVariants(variants: List<ReviewVariantDto>) {
        db.withWriteTransaction {
            syncDao.setApplying(true)
            db.reviewVariantDao().replaceAll(variants.map { it.toEntity() })
            syncDao.markReviewVariantsRestored()
            syncDao.setApplying(false)
        }
    }

    /**
     * One write transaction per change (applying = 1 set and cleared inside it), then one for the cursor.
     * - Why not one transaction with a nested one per change: with the Android SQLite driver, a failed
     *   nested transaction marks the outer one for rollback. One bad change then rolled back the whole
     *   pull, the cursor never moved, and the tablet would fail on the same change forever.
     * - Safe to repeat: if the app dies before the cursor is saved, the same changes come again, and
     *   each apply checks the state first (lesson PENDING_REVIEW, request OPEN, a reward grant only once,
     *   a used reward keeps its first time; a profile update is the same both times).
     */
    override suspend fun apply(entries: List<ChangeEntry>, cursor: Long?): List<String> {
        if (entries.isEmpty() && (cursor == null || cursor == pullCursor())) return emptyList()
        val skipped = mutableListOf<String>()
        for (entry in entries) {
            try {
                db.withWriteTransaction {
                    syncDao.setApplying(true)
                    applyOne(entry.change)
                    syncDao.setApplying(false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The transaction rolled back, so applying is 0 again.
                skipped += kindOf(entry.change)
            }
        }
        if (cursor != null) db.withWriteTransaction { syncDao.setPullCursor(cursor) }
        return skipped
    }

    private suspend fun applyOne(change: Change) {
        when (change) {
            is Change.LessonDecided -> applyLesson(change)

            is Change.HelpResolved -> applyHelp(change)

            is Change.ProfileUpdated -> db.profileDao().update(change.profileId, change.nickname, change.grade)

            // A profile that is not on this tablet changes nothing.
            is Change.ProfileLookSet -> db.profileDao().updateLook(change.profileId, change.animal, change.color)

            // The PIN is not in the database. PullApplier writes it to PinStore after the commit.
            is Change.PinSet -> Unit

            // A grant that is already here stays as it is, so its seenByKid does not change.
            // A grant of a profile that is not on this tablet fails (foreign key), so it is skipped.
            is Change.RewardEarned -> db.rewardGrantDao().insertIfNew(change.toEntity())

            // A grant that is not here, or that is already used, does not change.
            is Change.RewardUsed -> db.rewardGrantDao().markUsed(change.grantId, Instant.ofEpochMilli(change.usedAt))

            is Change.ReviewItemManaged -> applyQueue(change.queue)

            // Only the variants of this item change. A variant for another item in the list is still
            // saved under its own itemId (the server never sends that).
            is Change.ReviewVariantsChanged ->
                db.reviewVariantDao().replaceForItem(change.itemId, change.variants.map { it.toEntity() })
        }
    }

    /**
     * Only a PENDING_REVIEW lesson changes. Why: a lesson that is READY already has review attempts, and
     * replacing its items would delete them (CASCADE). A lesson that is not on this tablet is skipped.
     */
    private suspend fun applyLesson(change: Change.LessonDecided) {
        val lessonDao = db.lessonDao()
        val lesson = lessonDao.byId(change.lessonId)?.takeIf { it.status == LessonStatus.PENDING_REVIEW } ?: return
        val ready = change.status == DecidedStatus.READY
        lessonDao.update(
            lesson.copy(
                status = if (ready) LessonStatus.READY else LessonStatus.REJECTED,
                title = change.title,
                subject = change.subject,
                reviewedAt = Instant.ofEpochMilli(change.reviewedAt),
            ),
        )
        // REJECTED keeps the draft items, like v1: they never show up in reviews.
        if (ready) {
            db.reviewItemDao().replaceForLesson(lesson.id, change.items.map { it.toEntity(lesson.profileId) })
        }
    }

    /**
     * The question patch and RESOLVED together, and only while the request is OPEN.
     * Why: the old v1 code saved the question and then resolved in two steps. A request that was
     * resolved meanwhile (for example from the web) then got its question changed a second time.
     * A page-level request and a REVIEW_EXPLAIN request have no question and no patch: only the status and
     * the note change (for REVIEW_EXPLAIN the note is the explanation, or "" after IN_PERSON).
     */
    private suspend fun applyHelp(change: Change.HelpResolved) {
        val helpDao = db.helpRequestDao()
        if (helpDao.byId(change.helpId)?.status != HelpStatus.OPEN) return
        val patch = change.questionPatch
        val questionId = change.questionId
        if (patch != null && questionId != null) {
            val questionDao = db.questionDao()
            // A question that a new read replaced is gone: then only the request is resolved.
            questionDao.byId(questionId)?.let { entity ->
                questionDao.update(entity.toCheckQuestion(json).patched(patch).toEntity(json))
            }
        }
        helpDao.resolveIfOpen(change.helpId, change.note, Instant.ofEpochMilli(change.resolvedAt))
    }

    // ---------- BootstrapStore ----------

    override suspend fun hasProfiles(): Boolean = db.profileDao().count() > 0

    override suspend fun restore(answer: BootstrapAnswer): Boolean = db.withWriteTransaction {
        val profileDao = db.profileDao()
        if (profileDao.count() > 0) return@withWriteTransaction false
        syncDao.setApplying(true)
        profileDao.insertAll(
            answer.profiles.map {
                // Both or none (server/CONTRACT.md §20).
                val look = kidLookOf(it.animal, it.color)
                ProfileEntity(
                    id = it.id,
                    nickname = it.nickname,
                    grade = it.grade,
                    animal = look?.animal,
                    color = look?.color,
                )
            },
        )
        // Only rows whose parent is here: a foreign key error would stop the whole restore.
        val profileIds = answer.profiles.map { it.id }.toSet()
        val lessons = answer.lessons.filter { it.profileId in profileIds }
        lessons.forEach { db.lessonDao().insert(it.toEntity()) }
        val lessonProfile = lessons.associate { it.id to it.profileId }
        val items = answer.items.mapNotNull { item -> lessonProfile[item.lessonId]?.let { item.toEntity(it) } }
        if (items.isNotEmpty()) db.reviewItemDao().insertAll(items)
        // seenByKid = true: after a reinstall, the child must not get a popup for old rewards.
        val grants = answer.grants.filter { it.profileId in profileIds }.map { it.toEntity(seenByKid = true) }
        if (grants.isNotEmpty()) db.rewardGrantDao().insertAllIfNew(grants)
        // §18: the READY variants. The pull still asks for `variants=restore` once (the marker stays 0),
        // like reviewQueue: the restore list is the newest state anyway.
        answer.reviewVariants?.let { variants -> db.reviewVariantDao().replaceAll(variants.map { it.toEntity() }) }
        syncDao.setPullCursor(answer.cursor)
        syncDao.setApplying(false)
        true
    }

    // ---------- Helpers ----------

    private data class Entry(val table: String, val rowId: String, val op: String, val seq: Long)

    /** Values exactly as SQLite stores them: INTEGER, REAL, TEXT or null. */
    private fun readRow(st: SQLiteStatement): JsonObject {
        val values = LinkedHashMap<String, JsonPrimitive>()
        for (index in 0 until st.getColumnCount()) {
            values[st.getColumnName(index)] = when (st.getColumnType(index)) {
                SQLITE_INTEGER -> JsonPrimitive(st.getLong(index))

                SQLITE_FLOAT -> JsonPrimitive(st.getDouble(index))

                SQLITE_TEXT -> JsonPrimitive(st.getText(index))

                // No synced column holds a BLOB.
                else -> JsonNull
            }
        }
        return JsonObject(values)
    }

    private fun kindOf(change: Change): String = when (change) {
        is Change.LessonDecided -> "LESSON_DECIDED"
        is Change.HelpResolved -> "HELP_RESOLVED"
        is Change.ProfileUpdated -> "PROFILE_UPDATED"
        is Change.ProfileLookSet -> "PROFILE_LOOK_SET"
        is Change.PinSet -> "PIN_SET"
        is Change.RewardEarned -> "REWARD_EARNED"
        is Change.RewardUsed -> "REWARD_USED"
        is Change.ReviewItemManaged -> "REVIEW_ITEM_MANAGED"
        is Change.ReviewVariantsChanged -> "REVIEW_VARIANTS_CHANGED"
    }

    private companion object {
        const val OP_UPSERT = "U"
        const val OP_DELETE = "D"

        /**
         * The whole row of every table, also review_items.
         * Why review_items too: the server owns the items of v2 lessons and uses only the schedule of
         * an id it knows. But items made on a v1 tablet are unknown to it; with the whole row, the server
         * can keep them (server/CONTRACT.md §6 "Adopt v1 data"). The trigger still queues only schedule
         * updates (SyncOps.SCHEDULE_ONLY); the MIGRATION_3_4 backfill queues every item.
         */
        const val ROW_COLUMNS = "rowid AS _rowid, *"

        // Column type codes from SQLite (sqlite3_column_type).
        const val SQLITE_INTEGER = 1
        const val SQLITE_FLOAT = 2
        const val SQLITE_TEXT = 3
    }
}

/**
 * [patch] on a question: the same fields as v1 ParentViewModel.markCorrect / onMarkWrong / graded.
 * Null confirmedAnswer / confirmedMath keep the question's values.
 */
internal fun CheckQuestion.patched(patch: QuestionPatch): CheckQuestion = copy(
    status = when (patch.status) {
        PatchStatus.CORRECT -> QuestionStatus.CORRECT
        PatchStatus.INCORRECT -> QuestionStatus.INCORRECT
    },
    outcome = patch.outcome,
    confirmedAnswer = patch.confirmedAnswer ?: confirmedAnswer,
    confirmedMath = patch.confirmedMath ?: confirmedMath,
    messageForKid = patch.messageForKid,
    hints = patch.hints,
)

/**
 * The lesson's [profileId], not the DTO's: the item must point to the same child as its lesson.
 * Used by LESSON_DECIDED (pull and decision answers) and by bootstrap, so both keep [ReviewItemDto.similarOf].
 */
internal fun ReviewItemDto.toEntity(profileId: String) = ReviewItemEntity(
    id = id,
    lessonId = lessonId,
    profileId = profileId,
    position = position,
    question = question,
    answer = answer,
    hint = hint,
    criteria = criteria,
    sourceQuote = sourceQuote,
    origin = origin,
    box = box,
    dueDate = dueDate?.let(LocalDate::ofEpochDay),
    lastResultCorrect = lastResultCorrect,
    createdOrder = createdOrder,
    similarOf = similarOf,
    retired = queue?.retired ?: false,
    skipRevision = queue?.skipRevision ?: 0,
    skippedRevision = queue?.skippedRevision ?: 0,
    everWrong = everWrong,
    bonusDate = bonusDate?.let(LocalDate::ofEpochDay),
    retiredByParent = queue?.retiredByParent ?: false,
)

/** A READY variant from a pull or bootstrap. */
internal fun ReviewVariantDto.toEntity() = ReviewVariantEntity(
    id = id,
    itemId = itemId,
    position = position,
    question = question,
    answer = answer,
    hint = hint,
    criteria = criteria,
)

/** A new grant from a pull or a decision answer: not used yet, and not seen by the child yet. */
private fun Change.RewardEarned.toEntity() = RewardGrantEntity(
    id = grantId,
    profileId = profileId,
    emoji = emoji,
    title = title,
    streakDays = streakDays,
    earnedOn = LocalDate.ofEpochDay(earnedOn),
    earnedAt = Instant.ofEpochMilli(earnedAt),
    usedAt = null,
    seenByKid = false,
)

private fun RewardGrantDto.toEntity(seenByKid: Boolean) = RewardGrantEntity(
    id = grantId,
    profileId = profileId,
    emoji = emoji,
    title = title,
    streakDays = streakDays,
    earnedOn = LocalDate.ofEpochDay(earnedOn),
    earnedAt = Instant.ofEpochMilli(earnedAt),
    usedAt = usedAt?.let(Instant::ofEpochMilli),
    seenByKid = seenByKid,
)

private fun BootstrapLesson.toEntity() = LessonEntity(
    id = id,
    profileId = profileId,
    subject = subject,
    title = title,
    sourceText = sourceText,
    status = LessonStatus.READY,
    extracted = extracted,
    createdAt = Instant.ofEpochMilli(createdAt),
    submittedAt = submittedAt?.let(Instant::ofEpochMilli),
    reviewedAt = reviewedAt?.let(Instant::ofEpochMilli),
    notifyResult = null,
    notifiedAt = null,
)
