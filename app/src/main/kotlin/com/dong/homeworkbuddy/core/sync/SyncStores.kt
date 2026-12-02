package com.dong.homeworkbuddy.core.sync

/** One batch for POST /sync/push: the install id and the rows, read in one read transaction. */
data class OutboxBatch(val installId: String, val rows: List<PushRow>)

/** The outbox side of the database. [RoomSyncStore] implements it; tests use a fake. */
interface OutboxStore {
    /**
     * Up to [limit] outbox entries (table rank first, then seq) with their rows, in ONE read transaction.
     * - Why one transaction: a change between reading the entry and reading the row would be sent with
     *   the new data but the old seq. Then the newer entry would look acked and be deleted.
     * - An entry whose row is gone is returned as a delete ("D", row null).
     */
    suspend fun readBatch(limit: Int): OutboxBatch

    /** Deletes each entry only when its seq is still the seq of [rows]. */
    suspend fun deleteAcked(rows: List<PushRow>)

    suspend fun outboxSize(): Int
}

/** Applies server changes (pull and decision answers) to the database. */
interface ChangeStore {
    suspend fun pullCursor(): Long

    suspend fun needsReviewQueueRestore(): Boolean

    suspend fun restoreReviewQueue(items: List<ReviewQueueState>)

    /** True until the first full list of READY variants is stored (server/CONTRACT.md §18.2). */
    suspend fun needsReviewVariantsRestore(): Boolean

    /** Replaces every stored variant with [variants] and marks the restore as done, in one transaction. */
    suspend fun restoreReviewVariants(variants: List<ReviewVariantDto>)

    /**
     * Applies [entries] in ONE write transaction with applying = 1 (set and cleared inside it), so the
     * triggers queue nothing. Saves [cursor] in the same transaction when it is not null.
     * - A change that fails is rolled back alone and skipped. Why: one bad change must not stop every
     *   later pull. Returns the kinds of the skipped changes, so the caller can report them.
     */
    suspend fun apply(entries: List<ChangeEntry>, cursor: Long?): List<String>
}

/** The database side of [Bootstrap]. */
interface BootstrapStore {
    suspend fun hasProfiles(): Boolean

    /**
     * Inserts the server's profiles, READY lessons and review items (with their schedule) and saves the
     * cursor, in one write transaction with applying = 1. Returns false and writes nothing when a profile
     * exists already.
     */
    suspend fun restore(answer: BootstrapAnswer): Boolean
}
