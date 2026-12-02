package com.dong.homeworkbuddy.core.sync

// The tables the tablet pushes to the server, and the SQLite triggers that fill sync_outbox.
// MIGRATION_3_4 and AppDatabase's onCreate callback both run [allTriggerSql], so an upgraded install
// and a fresh install have the same triggers. Room's schema JSON has no triggers, so MigrationTest and
// SyncTriggersTest check sqlite_master.
//
// Rules (server/CONTRACT.md §13):
// - DELETE + plain INSERT in the trigger body, never INSERT OR REPLACE.
//   Why: Room writes with "UPDATE OR ABORT", and SQLite uses the outer statement's conflict rule
//   inside a trigger. With OR REPLACE written in the trigger, the outer ABORT wins, so the second change
//   of the same row would fail with a UNIQUE error.
// - nextSeq only grows. Each trigger adds 1 first, then uses the new value.
// - Every trigger has `WHEN applying = 0`: data from the server (pull, decisions, bootstrap) is not
//   pushed back.
// - No delete entries for lesson_pages and review_items. Why: when CASCADE deletes them, the parent
//   lesson row is already gone, so the trigger cannot check whether it was a DRAFT. The server ignores
//   those deletes anyway.

/** Which changes of a table go into the outbox. */
enum class SyncOps {
    /** Insert, update and delete. */
    ALL,

    /** Only new rows. profiles: edits go through the profile.update decision. lesson_pages: never changed. */
    INSERT_ONLY,

    /**
     * review_items: only a local schedule, retirement, skip consumption, everWrong or bonusDate update.
     * The server makes the items.
     * The push still sends the whole row (RoomSyncStore), so the server can adopt v1 items.
     */
    SCHEDULE_ONLY,
}

/**
 * One synced table.
 * - [rank]: the push order. A table comes after the tables it points to (lower rank first).
 * - [skipWhen]: SQL that is true for a row that must not be synced. `{row}` becomes NEW, OLD, or the table
 *   name (for the backfill in MIGRATION_3_4).
 */
data class SyncTable(val name: String, val rank: Int, val ops: SyncOps = SyncOps.ALL, val skipWhen: String? = null)

/** The columns of a review_items row that the tablet changes. Only an update of these queues the row. */
val SCHEDULE_COLUMNS =
    listOf("box", "dueDate", "lastResultCorrect", "retired", "skippedRevision", "everWrong", "bonusDate")

/** The list of v7. MIGRATION_6_7 must use it: the v8 columns do not exist at that point. */
val SCHEDULE_COLUMNS_V7 = listOf("box", "dueDate", "lastResultCorrect", "retired", "skippedRevision")

/** Only the server decides about lessons; a DRAFT is still on the child's screen and is never sent. */
private const val LESSON_IS_DRAFT = "{row}.status = 'DRAFT'"

/** A page of a DRAFT lesson waits: [lessonPagesTriggerSql] sends it when the lesson leaves DRAFT. */
private const val PAGE_OF_DRAFT = "COALESCE((SELECT status FROM lessons WHERE id = {row}.lessonId), 'DRAFT') = 'DRAFT'"

/** ai_call_logs is not here: the server writes its own AI log. */
val SYNC_TABLES: List<SyncTable> = listOf(
    SyncTable("profiles", 0, SyncOps.INSERT_ONLY),
    SyncTable("check_sessions", 1),
    SyncTable("photos", 2),
    SyncTable("questions", 2),
    SyncTable("attempts", 3),
    SyncTable("help_requests", 4),
    SyncTable("lessons", 1, skipWhen = LESSON_IS_DRAFT),
    SyncTable("lesson_pages", 2, SyncOps.INSERT_ONLY, skipWhen = PAGE_OF_DRAFT),
    SyncTable("review_items", 2, SyncOps.SCHEDULE_ONLY),
    SyncTable("review_sessions", 1),
    SyncTable("review_attempts", 3),
    SyncTable("app_events", 1),
)

val SYNC_TABLE_NAMES: Set<String> = SYNC_TABLES.map { it.name }.toSet()

/** True only outside a PullApplier / decision / bootstrap transaction. */
private const val NOT_APPLYING = "(SELECT applying FROM sync_state WHERE id = 1) = 0"
private const val BUMP_SEQ = "UPDATE sync_state SET nextSeq = nextSeq + 1 WHERE id = 1;"
private const val CURRENT_SEQ = "(SELECT nextSeq FROM sync_state WHERE id = 1)"

/** The trigger names of [table], in the order [triggerSql] creates them. */
fun triggerNames(table: SyncTable): List<String> = buildList {
    if (table.ops != SyncOps.SCHEDULE_ONLY) add("sync_${table.name}_ins")
    if (table.ops != SyncOps.INSERT_ONLY) add("sync_${table.name}_upd")
    if (table.ops == SyncOps.ALL) add("sync_${table.name}_del")
}

/** The extra trigger that queues the pages of a lesson when it leaves DRAFT. */
const val LESSON_PAGES_TRIGGER = "sync_lessons_pages"

/** Every sync trigger name. MigrationTest and SyncTriggersTest look for them in sqlite_master. */
val ALL_TRIGGER_NAMES: List<String> = SYNC_TABLES.flatMap(::triggerNames) + LESSON_PAGES_TRIGGER

/**
 * The CREATE TRIGGER statements of [table]. IF NOT EXISTS: safe to run on a database that has them.
 * [scheduleColumns]: only for SCHEDULE_ONLY tables. A migration passes the list of its own version.
 */
fun triggerSql(table: SyncTable, scheduleColumns: List<String> = SCHEDULE_COLUMNS): List<String> {
    val name = table.name
    val names = triggerNames(table).iterator()
    return buildList {
        if (table.ops != SyncOps.SCHEDULE_ONLY) {
            add(trigger(names.next(), "AFTER INSERT ON $name", whenClause(table, "NEW"), queue(name, "NEW.id", "U")))
        }
        if (table.ops != SyncOps.INSERT_ONLY) {
            val event = if (table.ops == SyncOps.SCHEDULE_ONLY) {
                "AFTER UPDATE OF ${scheduleColumns.joinToString(", ")} ON $name"
            } else {
                "AFTER UPDATE ON $name"
            }
            add(trigger(names.next(), event, whenClause(table, "NEW"), queue(name, "NEW.id", "U")))
        }
        if (table.ops == SyncOps.ALL) {
            add(trigger(names.next(), "AFTER DELETE ON $name", whenClause(table, "OLD"), queue(name, "OLD.id", "D")))
        }
    }
}

/**
 * DRAFT → any other status: the lesson's pages go into the outbox (one seq for all of them).
 * Why: the pages were added while the lesson was a DRAFT, so their insert trigger skipped them.
 */
fun lessonPagesTriggerSql(): String = trigger(
    LESSON_PAGES_TRIGGER,
    "AFTER UPDATE OF status ON lessons",
    "$NOT_APPLYING AND OLD.status = 'DRAFT' AND NEW.status != 'DRAFT'",
    BUMP_SEQ +
        " DELETE FROM sync_outbox WHERE tableName = 'lesson_pages'" +
        " AND rowId IN (SELECT id FROM lesson_pages WHERE lessonId = NEW.id);" +
        " INSERT INTO sync_outbox (tableName, rowId, op, seq)" +
        " SELECT 'lesson_pages', id, 'U', $CURRENT_SEQ FROM lesson_pages WHERE lessonId = NEW.id;",
)

/** All CREATE TRIGGER statements: one call for MIGRATION_3_4 and one for a fresh install. */
fun allTriggerSql(): List<String> = SYNC_TABLES.flatMap(::triggerSql) + lessonPagesTriggerSql()

/**
 * MIGRATION_3_4: every existing row (except DRAFT lessons and their pages) goes into the outbox, so the
 * history since v1 reaches the server too. One seq per table. Run it after sync_state has its row.
 */
fun backfillSql(): List<String> = SYNC_TABLES.flatMap { table ->
    val skip = table.skipWhen?.replace("{row}", table.name)
    val where = if (skip == null) "" else " WHERE NOT ($skip)"
    listOf(
        BUMP_SEQ,
        "INSERT INTO sync_outbox (tableName, rowId, op, seq) " +
            "SELECT '${table.name}', id, 'U', $CURRENT_SEQ FROM ${table.name}$where",
    )
}

/** The push order: table rank first, then seq. SQL for ORDER BY. */
val OUTBOX_ORDER_SQL: String = SYNC_TABLES.joinToString(" ", prefix = "CASE tableName ", postfix = " ELSE 99 END") {
    "WHEN '${it.name}' THEN ${it.rank}"
}

private fun whenClause(table: SyncTable, row: String): String {
    val skip = table.skipWhen?.replace("{row}", row) ?: return NOT_APPLYING
    return "$NOT_APPLYING AND NOT ($skip)"
}

/** DELETE + plain INSERT (see the rules at the top of this file). */
private fun queue(table: String, idExpr: String, op: String): String = BUMP_SEQ +
    " DELETE FROM sync_outbox WHERE tableName = '$table' AND rowId = $idExpr;" +
    " INSERT INTO sync_outbox (tableName, rowId, op, seq) VALUES ('$table', $idExpr, '$op', $CURRENT_SEQ);"

private fun trigger(name: String, event: String, condition: String, body: String): String =
    "CREATE TRIGGER IF NOT EXISTS $name $event WHEN $condition BEGIN $body END"
