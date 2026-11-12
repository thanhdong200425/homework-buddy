package com.dong.homeworkbuddy.core.data

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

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

/** One index per column, with the names Room uses: `index_<table>_<column>`. */
private fun SQLiteConnection.createIndexes(table: String, vararg columns: String) {
    for (column in columns) {
        execSQL("CREATE INDEX IF NOT EXISTS `index_${table}_$column` ON `$table` (`$column`)")
    }
}

/** Every migration, oldest first. AppDatabase adds them all. */
internal val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
