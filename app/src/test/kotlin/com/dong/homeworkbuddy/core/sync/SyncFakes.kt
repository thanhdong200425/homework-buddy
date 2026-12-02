package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.common.ErrorReporter
import com.dong.homeworkbuddy.core.remote.PhotoUploads
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** An outbox in memory, with the same order and delete rule as RoomSyncStore. */
class FakeOutboxStore(val installId: String = "install-1") : OutboxStore {
    data class Entry(val table: String, val id: String, val op: String, val seq: Long, val row: JsonElement)

    val entries = mutableListOf<Entry>()
    val readLimits = mutableListOf<Int>()
    private var nextSeq = 0L

    /** Adds or replaces the entry of (table, id) with a new seq, like the triggers. */
    fun change(table: String, id: String, row: JsonElement = rowOf(id), op: String = "U"): Long {
        nextSeq += 1
        entries.removeAll { it.table == table && it.id == id }
        entries += Entry(table, id, op, nextSeq, if (op == "D") JsonNull else row)
        return nextSeq
    }

    override suspend fun readBatch(limit: Int): OutboxBatch {
        readLimits += limit
        val rank = SYNC_TABLES.associate { it.name to it.rank }
        val rows = entries.sortedWith(compareBy({ rank.getValue(it.table) }, { it.seq })).take(limit)
            .map { PushRow(it.table, it.id, it.op, it.seq, it.row) }
        return OutboxBatch(installId, rows)
    }

    override suspend fun deleteAcked(rows: List<PushRow>) {
        rows.forEach { row -> entries.removeAll { it.table == row.table && it.id == row.id && it.seq == row.seq } }
    }

    override suspend fun outboxSize(): Int = entries.size

    companion object {
        fun rowOf(id: String, vararg values: Pair<String, Any?>): JsonObject = JsonObject(
            mapOf("_rowid" to JsonPrimitive(1), "id" to JsonPrimitive(id)) +
                values.associate { (key, value) ->
                    key to when (value) {
                        null -> JsonNull
                        is Number -> JsonPrimitive(value)
                        else -> JsonPrimitive(value.toString())
                    }
                },
        )
    }
}

/** A server: records every call in [events] ("photo:<id>", "push", "pull:<after>") and answers from queues. */
class FakeSyncRemote : SyncRemote {
    val events = mutableListOf<String>()
    val pushes = mutableListOf<PushRequest>()
    val photoErrors = mutableMapOf<String, AppError>()

    /** null = ack every row. */
    var pushAnswer: ((PushRequest) -> AppResult<PushAnswer>)? = null

    /** Runs during each push, before the answer. Tests change the outbox here. */
    var duringPush: (PushRequest) -> Unit = {}

    val pulls = ArrayDeque<AppResult<PullAnswer>>()

    override suspend fun putPhoto(photoId: String, jpeg: ByteArray): AppResult<Unit> {
        events += "photo:$photoId"
        return photoErrors[photoId]?.let { AppResult.Error(it) } ?: AppResult.Ok(Unit)
    }

    override suspend fun push(request: PushRequest): AppResult<PushAnswer> {
        events += "push"
        pushes += request
        duringPush(request)
        return pushAnswer?.invoke(request)
            ?: AppResult.Ok(PushAnswer(request.rows.map { ackKey(it.table, it.id, it.seq) }))
    }

    /** The restoreReviewQueue value of each pull, in order. */
    val restoreFlags = mutableListOf<Boolean>()

    /** The restoreVariants value of each pull, in order. */
    val variantRestoreFlags = mutableListOf<Boolean>()

    override suspend fun pull(
        after: Long,
        restoreReviewQueue: Boolean,
        restoreVariants: Boolean,
    ): AppResult<PullAnswer> {
        events += "pull:$after"
        restoreFlags += restoreReviewQueue
        variantRestoreFlags += restoreVariants
        return pulls.removeFirstOrNull() ?: AppResult.Ok(PullAnswer(emptyList(), after))
    }
}

class FakePhotoUploads(vararg uploaded: String) : PhotoUploads {
    val uploaded = uploaded.toMutableSet()

    override suspend fun isUploaded(photoId: String): Boolean = photoId in uploaded

    override suspend fun markUploaded(photoId: String) {
        uploaded += photoId
    }
}

/** Records every reported event as "<kind>:<detail>". */
class FakeReporter : ErrorReporter {
    val events = mutableListOf<String>()

    override suspend fun record(kind: AppEventKind, detail: String, profileId: String?) {
        events += "$kind:$detail"
    }
}

/** A database for changes in memory: the cursor and the applied changes. */
class FakeChangeStore(var cursor: Long = 0) : ChangeStore {
    data class Applied(val entries: List<ChangeEntry>, val cursor: Long?)

    val applied = mutableListOf<Applied>()

    /** The kinds that "fail" in the transaction. */
    var failingKinds: List<String> = emptyList()

    override suspend fun pullCursor(): Long = cursor

    var reviewQueue: List<ReviewQueueState>? = null

    override suspend fun needsReviewQueueRestore(): Boolean = reviewQueue == null

    override suspend fun restoreReviewQueue(items: List<ReviewQueueState>) {
        reviewQueue = items
    }

    var reviewVariants: List<ReviewVariantDto>? = null

    override suspend fun needsReviewVariantsRestore(): Boolean = reviewVariants == null

    override suspend fun restoreReviewVariants(variants: List<ReviewVariantDto>) {
        reviewVariants = variants
    }

    override suspend fun apply(entries: List<ChangeEntry>, cursor: Long?): List<String> {
        applied += Applied(entries, cursor)
        if (cursor != null) this.cursor = cursor
        return failingKinds
    }
}

class FakePinSink(var answer: AppResult<Unit> = AppResult.Ok(Unit)) : PinSink {
    data class Call(val salt: String, val hash: String, val iterations: Int)

    val calls = mutableListOf<Call>()
    var onSet: () -> Unit = {}

    override suspend fun setHash(salt: String, hash: String, iterations: Int): AppResult<Unit> {
        onSet()
        calls += Call(salt, hash, iterations)
        return answer
    }
}

/** A JPEG for each file: its name as bytes. Missing files in [broken] fail. */
class FakeJpegSource(private val broken: Set<String> = emptySet()) : JpegSource {
    val files = mutableListOf<File>()

    override suspend fun jpeg(file: File): AppResult<ByteArray> {
        files += file
        if (file.name in broken) return AppResult.Error(AppError.Unexpected("cannot prepare photo"))
        return AppResult.Ok(file.name.toByteArray())
    }
}

fun entry(seq: Long, change: Change, decisionId: String = "d$seq") = ChangeEntry(seq, decisionId, change)
