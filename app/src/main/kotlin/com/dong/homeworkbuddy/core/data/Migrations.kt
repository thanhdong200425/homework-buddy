package com.dong.homeworkbuddy.core.data

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.dong.homeworkbuddy.core.sync.SCHEDULE_COLUMNS
import com.dong.homeworkbuddy.core.sync.SCHEDULE_COLUMNS_V7
import com.dong.homeworkbuddy.core.sync.SYNC_TABLES
import com.dong.homeworkbuddy.core.sync.allTriggerSql
import com.dong.homeworkbuddy.core.sync.backfillSql
import com.dong.homeworkbuddy.core.sync.triggerSql
import java.util.UUID

// Database migrations. Each one keeps every row: the app has no destructive fallback.
// The SQL is the same as in `app/schemas/.../<version>.json`. MigrationTest checks this.

/** Adds the empty table help_requests (M2). The other tables do not change. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `help_requests` (`id` TEXT NOT NULL, `profileId` TEXT NOT NULL, " +
                "`sessionId` TEXT, `questionId` TEXT, `reason` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `notifyResult` TEXT, `notifiedAt` INTEGER, `resolvedAt` INTEGER, " +
                "`parentNote` TEXT NOT NULL, `seenByKid` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`profileId`) REFERENCES `profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`sessionId`) REFERENCES `check_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`questionId`) REFERENCES `questions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        )
        for (column in listOf("profileId", "sessionId", "questionId", "status")) {
            connection.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_help_requests_$column` ON `help_requests` (`$column`)",
            )
        }
    }
}

/**
 * Adds the empty M3 tables: lessons, lesson_pages, review_items, review_sessions, review_attempts.
 * - The tables are made in foreign key order (a table comes after the tables it points to).
 * - The other tables do not change.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `lessons` (`id` TEXT NOT NULL, `profileId` TEXT NOT NULL, " +
                "`subject` TEXT NOT NULL, `title` TEXT NOT NULL, `sourceText` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`extracted` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `submittedAt` INTEGER, " +
                "`reviewedAt` INTEGER, `notifyResult` TEXT, `notifiedAt` INTEGER, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`profileId`) REFERENCES `profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.createIndexes("lessons", "profileId", "status")

        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `lesson_pages` (`id` TEXT NOT NULL, `lessonId` TEXT NOT NULL, " +
                "`path` TEXT NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`lessonId`) REFERENCES `lessons`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.createIndexes("lesson_pages", "lessonId")

        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `review_items` (`id` TEXT NOT NULL, `lessonId` TEXT NOT NULL, " +
                "`profileId` TEXT NOT NULL, `position` INTEGER NOT NULL, `question` TEXT NOT NULL, " +
                "`answer` TEXT NOT NULL, `hint` TEXT NOT NULL, `criteria` TEXT NOT NULL, " +
                "`sourceQuote` TEXT NOT NULL, `origin` TEXT NOT NULL, `box` INTEGER NOT NULL, `dueDate` INTEGER, " +
                "`lastResultCorrect` INTEGER, `createdOrder` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`lessonId`) REFERENCES `lessons`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`profileId`) REFERENCES `profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.createIndexes("review_items", "lessonId", "profileId", "dueDate")

        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `review_sessions` (`id` TEXT NOT NULL, `profileId` TEXT NOT NULL, " +
                "`startedAt` INTEGER NOT NULL, `completedAt` INTEGER, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`profileId`) REFERENCES `profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.createIndexes("review_sessions", "profileId")

        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `review_attempts` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                "`itemId` TEXT NOT NULL, `answer` TEXT NOT NULL, `source` TEXT NOT NULL, `verdict` TEXT, " +
                "`note` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`sessionId`) REFERENCES `review_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`itemId`) REFERENCES `review_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.createIndexes("review_attempts", "sessionId", "itemId")
    }
}

/**
 * v2 sync (P2.1): adds sync_outbox, sync_state, photo_uploads, app_events and sync_notices, the sync
 * triggers, and puts every existing row in the outbox (backfill).
 * - Order: tables → the sync_state row → backfill → triggers. The triggers read sync_state, so the row
 *   must exist first. The backfill writes the outbox directly, so it does not need the triggers.
 * - The other tables do not change.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override suspend fun migrate(connection: SQLiteConnection) {
        createSyncTables(connection)
        insertSyncState(connection, UUID.randomUUID().toString())
        backfillSql().forEach { connection.execSQL(it) }
        allTriggerSql().forEach { connection.execSQL(it) }
    }
}

/**
 * Rewards: adds the empty table reward_grants. The other tables do not change.
 * - No sync triggers and no backfill: the server owns this data (server/CONTRACT.md §15).
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `reward_grants` (`id` TEXT NOT NULL, `profileId` TEXT NOT NULL, " +
                "`emoji` TEXT NOT NULL, `title` TEXT NOT NULL, `streakDays` INTEGER NOT NULL, " +
                "`earnedOn` INTEGER NOT NULL, `earnedAt` INTEGER NOT NULL, `usedAt` INTEGER, " +
                "`seenByKid` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`profileId`) REFERENCES `profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        connection.createIndexes("reward_grants", "profileId")
    }
}

/**
 * v6 (server/CONTRACT.md §16): similar questions and "explain" requests. Only new nullable columns.
 * - review_items.similarOf, help_requests.reviewItemId and help_requests.reviewSessionId.
 * - No foreign keys and no indexes on them, so ADD COLUMN is enough (no table rebuild).
 * - The sync triggers do not change. Why: they name no column of help_requests, and the review_items
 *   trigger fires only on the schedule columns. RoomSyncStore reads the rows with `SELECT *`, so the new
 *   columns are pushed too.
 * - No backfill: old rows keep null, and null means "no group" and "not an explain request".
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `review_items` ADD COLUMN `similarOf` TEXT")
        connection.execSQL("ALTER TABLE `help_requests` ADD COLUMN `reviewItemId` TEXT")
        connection.execSQL("ALTER TABLE `help_requests` ADD COLUMN `reviewSessionId` TEXT")
    }
}

/**
 * Keeps the entire review history. Old box 3 cards get their final review on their existing due date.
 * - The trigger uses the v7 column list on purpose: everWrong and bonusDate do not exist yet here.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE review_items ADD COLUMN retired INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE review_items ADD COLUMN skipRevision INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE review_items ADD COLUMN skippedRevision INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE sync_state ADD COLUMN reviewQueueRestored INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("DROP TRIGGER IF EXISTS sync_review_items_upd")
        triggerSql(reviewItemsTable(), SCHEDULE_COLUMNS_V7).forEach(connection::execSQL)
    }
}

/**
 * v8 (server/CONTRACT.md §18): review variants, the 3-day schedule and bonus cards.
 * - New table review_variants with an index on itemId. No sync trigger: the server owns it.
 * - New columns only (ADD COLUMN, no table rebuild): review_items.everWrong / bonusDate /
 *   retiredByParent, review_attempts.variantId, help_requests.reviewVariantId and
 *   sync_state.reviewVariantsRestored (the next pull asks for `variants=restore`, like reviewQueue in v7).
 * - Backfill: everWrong = 1 for items with an INCORRECT attempt. Inside the migration no trigger
 *   fires on everWrong yet, so the backfill queues nothing (the server runs the same backfill).
 * - Then the review_items update trigger is made again, so it also fires on everWrong and bonusDate.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `review_variants` (`id` TEXT NOT NULL, `itemId` TEXT NOT NULL, " +
                "`position` INTEGER NOT NULL, `question` TEXT NOT NULL, `answer` TEXT NOT NULL, " +
                "`hint` TEXT NOT NULL, `criteria` TEXT NOT NULL, PRIMARY KEY(`id`))",
        )
        connection.createIndexes("review_variants", "itemId")
        connection.execSQL("ALTER TABLE review_items ADD COLUMN everWrong INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE review_items ADD COLUMN bonusDate INTEGER")
        connection.execSQL("ALTER TABLE review_items ADD COLUMN retiredByParent INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE review_attempts ADD COLUMN variantId TEXT")
        connection.execSQL("ALTER TABLE help_requests ADD COLUMN reviewVariantId TEXT")
        connection.execSQL("ALTER TABLE sync_state ADD COLUMN reviewVariantsRestored INTEGER NOT NULL DEFAULT 0")
        connection.execSQL(
            "UPDATE review_items SET everWrong = 1 " +
                "WHERE id IN (SELECT itemId FROM review_attempts WHERE verdict = 'INCORRECT')",
        )
        connection.execSQL("DROP TRIGGER IF EXISTS sync_review_items_upd")
        triggerSql(reviewItemsTable(), SCHEDULE_COLUMNS).forEach(connection::execSQL)
    }
}

/**
 * v9 (server/CONTRACT.md §20): the child's friend and color.
 * - Two nullable columns on profiles (ADD COLUMN, no table rebuild).
 * - The profiles trigger does not change: it queues only new rows, and existing rows keep null.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE profiles ADD COLUMN animal TEXT")
        connection.execSQL("ALTER TABLE profiles ADD COLUMN color TEXT")
    }
}

private fun reviewItemsTable() = SYNC_TABLES.single { it.name == "review_items" }

/** The 5 v2 sync tables. The SQL is the same as in 4.json. */
private fun createSyncTables(connection: SQLiteConnection) {
    connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `sync_outbox` (`tableName` TEXT NOT NULL, `rowId` TEXT NOT NULL, " +
            "`op` TEXT NOT NULL, `seq` INTEGER NOT NULL, PRIMARY KEY(`tableName`, `rowId`))",
    )
    connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `sync_state` (`id` INTEGER NOT NULL, `installId` TEXT NOT NULL, " +
            "`applying` INTEGER NOT NULL, `nextSeq` INTEGER NOT NULL, `pullCursor` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))",
    )
    connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `photo_uploads` (`photoId` TEXT NOT NULL, `uploadedAt` INTEGER NOT NULL, " +
            "PRIMARY KEY(`photoId`))",
    )
    connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `app_events` (`id` TEXT NOT NULL, `profileId` TEXT, `kind` TEXT NOT NULL, " +
            "`detail` TEXT NOT NULL, `appVersion` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    )
    connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `sync_notices` (`id` TEXT NOT NULL, `text` TEXT NOT NULL, " +
            "`at` INTEGER NOT NULL, `seen` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    )
}

/**
 * The one sync_state row (id = 1), only when it is missing. OR IGNORE is fine here: sync_state has no
 * sync trigger. applying = 0, nextSeq = 0, pullCursor = 0.
 */
internal fun insertSyncState(connection: SQLiteConnection, installId: String) {
    connection.prepare(
        "INSERT OR IGNORE INTO sync_state (id, installId, applying, nextSeq, pullCursor) VALUES (1, ?, 0, 0, 0)",
    ).use { statement ->
        statement.bindText(1, installId)
        statement.step()
    }
}

/** One index per column, with the names Room uses: `index_<table>_<column>`. */
private fun SQLiteConnection.createIndexes(table: String, vararg columns: String) {
    for (column in columns) {
        execSQL("CREATE INDEX IF NOT EXISTS `index_${table}_$column` ON `$table` (`$column`)")
    }
}

/** Every migration, oldest first. AppDatabase adds them all. */
internal val ALL_MIGRATIONS =
    arrayOf(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
        MIGRATION_6_7,
        MIGRATION_7_8,
        MIGRATION_8_9,
    )
