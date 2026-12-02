package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppEventKind
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.common.ErrorReporter
import com.dong.homeworkbuddy.core.remote.PhotoUploads
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** The JPEG to upload for a photo file. In the app: `ImagePreparer.prepare(file).jpeg`. */
fun interface JpegSource {
    suspend fun jpeg(file: File): AppResult<ByteArray>
}

/** Push and pull, used by SyncWorker, SyncScheduler and parent mode. */
interface SyncRunner {
    /** Push everything in the outbox (photos first), then pull. */
    suspend fun sync(): AppResult<Unit>

    /** Pull only. */
    suspend fun pull(): AppResult<Unit>
}

/**
 * The sync logic (server/CONTRACT.md §6, §8, §13). SyncWorker runs it; it has no Android parts, so JVM
 * tests can run it with fakes.
 *
 * - One run at a time ([mutex]): WorkManager can start the one-time and the periodic work together,
 *   and the foreground pull loop runs too. Keep ONE instance per process (AppContainer).
 * - Push, per batch:
 *   1. [OutboxStore.readBatch]: ≤ [MAX_ROWS] entries with their rows, in one read transaction.
 *   2. Keep the first rows that fit in [MAX_BODY_BYTES]. A row that is too big alone is skipped (reported).
 *   3. Upload each photo of the batch that is not in photo_uploads. Why first: the server shows the
 *      photo of a row, and the AI reads photos by id.
 *   4. POST the batch. 5. Delete only the acked entries whose seq did not change.
 * - Then pull: GET /sync/pull?after=cursor, applied by [PullApplier] (cursor saved in the same transaction).
 */
class SyncEngine(
    private val store: OutboxStore,
    private val remote: SyncRemote,
    private val uploads: PhotoUploads,
    private val jpegs: JpegSource,
    private val filesDir: File,
    private val applier: PullApplier,
    private val reporter: ErrorReporter,
    private val appVersion: String,
) : SyncRunner {
    private val mutex = Mutex()

    override suspend fun sync(): AppResult<Unit> = mutex.withLock {
        val pushed = pushAll()
        if (pushed is AppResult.Error && pushed.error.isConnectionProblem()) return@withLock pushed
        val pulled = pullAll()
        // Rows the child saved during the pull would otherwise wait for the next change. Only when the
        // first push emptied the outbox: rows the server did not take would just be sent a second time.
        val drained = pushed is AppResult.Ok && pushed.value
        val again = if (drained && store.outboxSize() > 0) pushAll() else AppResult.Ok(true)
        listOf(pushed, pulled, again).filterIsInstance<AppResult.Error>().firstOrNull() ?: AppResult.Ok(Unit)
    }

    override suspend fun pull(): AppResult<Unit> = mutex.withLock { pullAll() }

    /** Ok(true) when it stopped because the outbox was empty, Ok(false) when rows are left (not acked, too big). */
    private suspend fun pushAll(): AppResult<Boolean> {
        repeat(MAX_BATCHES_PER_RUN) {
            val batch = store.readBatch(MAX_ROWS)
            if (batch.rows.isEmpty()) return AppResult.Ok(true)
            val rows = fitToSize(batch)
            if (rows.isEmpty()) return AppResult.Ok(false)

            uploadPhotos(rows)?.let { return it }

            val answer = when (val result = remote.push(PushRequest(batch.installId, appVersion, rows))) {
                is AppResult.Ok -> result.value
                is AppResult.Error -> return result
            }
            val acked = answer.acked.toSet()
            val done = rows.filter { ackKey(it.table, it.id, it.seq) in acked }
            store.deleteAcked(done)
            // No progress: the server did not take any row of this batch. Stop, or we would loop.
            if (done.isEmpty()) return AppResult.Ok(false)
        }
        return AppResult.Ok(false)
    }

    /**
     * The first rows of [batch] whose request body fits in [MAX_BODY_BYTES] (UTF-8).
     * The size is the exact JSON that SyncApi sends: the envelope, plus each row and its comma.
     */
    private suspend fun fitToSize(batch: OutboxBatch): List<PushRow> {
        val empty = PushRequest(batch.installId, appVersion, emptyList())
        val envelope = utf8Size(SyncJson.encodeToString(PushRequest.serializer(), empty))
        var size = envelope
        val kept = mutableListOf<PushRow>()
        for (row in batch.rows) {
            val rowSize = utf8Size(SyncJson.encodeToString(PushRow.serializer(), row))
            if (envelope + rowSize > MAX_BODY_BYTES) {
                // Too big even alone. It stays in the outbox; report it so we can fix the limit.
                reporter.record(AppEventKind.OTHER, "SyncEngine:ROW_TOO_BIG_${row.table}", null)
                continue
            }
            // A comma before every row but the first.
            val added = rowSize + if (kept.isEmpty()) 0 else 1
            if (size + added > MAX_BODY_BYTES) break
            size += added
            kept += row
        }
        return kept
    }

    /**
     * Uploads the photos of [rows] (photos and lesson_pages, op "U") that are not in photo_uploads.
     * Returns an error when an upload failed and may work later (network, server busy, no token): then
     * nothing is pushed, and the run stops.
     * A photo file that cannot be prepared (missing or broken), or that the server rejects, is reported and
     * its row is pushed anyway. Why: it will never get better, and keeping the row would block the outbox.
     */
    private suspend fun uploadPhotos(rows: List<PushRow>): AppResult.Error? {
        for (row in rows) {
            if (row.op != "U" || row.table !in PHOTO_TABLES) continue
            if (uploads.isUploaded(row.id)) continue
            val path = ((row.row as? JsonObject)?.get("path") as? JsonPrimitive)?.content ?: continue
            val jpeg = when (val prepared = jpegs.jpeg(File(filesDir, path))) {
                is AppResult.Ok -> prepared.value

                is AppResult.Error -> {
                    reporter.record(AppEventKind.PHOTO_SAVE, "SyncEngine:PHOTO_UNREADABLE", null)
                    continue
                }
            }
            when (val put = remote.putPhoto(row.id, jpeg)) {
                is AppResult.Ok -> uploads.markUploaded(row.id)

                // The server said no to this photo (for example 400): a new try gets the same answer.
                is AppResult.Error -> if (put.error is AppError.Rejected) {
                    reporter.record(AppEventKind.PHOTO_SAVE, "SyncEngine:PHOTO_REJECTED", null)
                } else {
                    return put
                }
            }
        }
        return null
    }

    /** Pages of 200 changes (the server's limit): pull again while a page is full. */
    private suspend fun pullAll(): AppResult<Unit> {
        repeat(MAX_PULL_PAGES) {
            val after = applier.cursor()
            val restoreQueue = applier.needsReviewQueueRestore()
            val restoreVariants = applier.needsReviewVariantsRestore()
            val answer = when (val result = remote.pull(after, restoreQueue, restoreVariants)) {
                is AppResult.Ok -> result.value
                is AppResult.Error -> return result
            }
            applier.applyPull(answer)
            if (answer.changes.size < PULL_PAGE || answer.cursor <= after) return AppResult.Ok(Unit)
        }
        return AppResult.Ok(Unit)
    }

    private fun utf8Size(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    companion object {
        /** server/CONTRACT.md §6: ≤ 100 rows and ≤ 128 KB per push. */
        const val MAX_ROWS = 100
        const val MAX_BODY_BYTES = 128 * 1024

        /** The server answers at most 200 changes per pull. */
        const val PULL_PAGE = 200

        /** Limits for one run, so a bug can never loop forever. 50 × 100 rows is far more than a day. */
        const val MAX_BATCHES_PER_RUN = 50
        const val MAX_PULL_PAGES = 20

        val PHOTO_TABLES = setOf("photos", "lesson_pages")
    }
}

/** Errors where the server may be fine, but we could not reach it. A later try can work. */
internal fun AppError.isConnectionProblem(): Boolean =
    this == AppError.Network || this == AppError.ServerBusy || this == AppError.RateLimited
