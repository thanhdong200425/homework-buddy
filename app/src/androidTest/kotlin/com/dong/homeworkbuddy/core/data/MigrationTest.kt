package com.dong.homeworkbuddy.core.data

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.ExtractedItem
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.sync.ALL_TRIGGER_NAMES
import com.dong.homeworkbuddy.core.sync.Change
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.RoomSyncStore
import com.dong.homeworkbuddy.core.sync.SCHEDULE_COLUMNS_V7
import com.dong.homeworkbuddy.core.sync.SYNC_TABLES
import com.dong.homeworkbuddy.core.sync.allTriggerSql
import com.dong.homeworkbuddy.core.sync.syncTriggerNames
import com.dong.homeworkbuddy.core.sync.triggerSql
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.PhotoKind
import com.dong.homeworkbuddy.feature.check.RoomCheckRepository
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.help.ReviewHelpInfo
import com.dong.homeworkbuddy.feature.help.RoomHelpRepository
import com.dong.homeworkbuddy.feature.review.LessonStatus
import com.dong.homeworkbuddy.feature.review.RoomLessonRepository
import com.dong.homeworkbuddy.feature.reward.RewardMenuInfo
import com.dong.homeworkbuddy.feature.reward.RoomRewardRepository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Tests migrations with the schema files in `app/schemas`.
 * - [MigrationTestHelper] builds the old database from `<old version>.json`.
 * - After the migration it compares the tables with `<new version>.json`. A different column, index,
 *   foreign key or default value fails the test.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dbFile = context.getDatabasePath(TEST_DB)
    private val json = Json { ignoreUnknownKeys = true }

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = instrumentation,
        file = dbFile,
        driver = AndroidSQLiteDriver(),
        databaseClass = AppDatabase::class,
    )

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        context.deleteDatabase(TEST_DB)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun migrate1To2_keepsEveryRowAndMatchesSchema2() = runBlocking {
        helper.createDatabase(1).use { connection -> insertVersion1Rows(connection) }

        // Runs MIGRATION_1_2 and compares the result with 2.json.
        helper.runMigrationsAndValidate(2, listOf(MIGRATION_1_2)).use { connection ->
            assertVersion1Rows(connection)

            // The new table is empty and takes rows with links to the old tables.
            assertEquals(listOf(listOf(0L)), connection.rows("SELECT COUNT(*) FROM help_requests"))
            connection.execSQL(
                "INSERT INTO help_requests (id, profileId, sessionId, questionId, reason, status, createdAt, " +
                    "notifyResult, notifiedAt, resolvedAt, parentNote, seenByKid) " +
                    "VALUES ('h1', 'p1', 's1', 'q1', 'CANNOT_GRADE', 'OPEN', 4000, NULL, NULL, NULL, '', 0)",
            )
            assertEquals(emptyList<List<Any?>>(), connection.rows("PRAGMA foreign_key_check"))
        }
    }

    @Test
    fun appDatabase_opensAVersion1File_andHelpRequestsWork() = runBlocking {
        helper.createDatabase(1).use { connection -> insertVersion1Rows(connection) }

        // The app opens the version 1 file. AppDatabase.build() must run MIGRATION_1_2 by itself.
        val db = AppDatabase.build(context, TEST_DB)
        try {
            val filesDir = tmp.newFolder("files")
            val check = RoomCheckRepository(db, filesDir, json)
            val help = RoomHelpRepository(db, filesDir, json)

            // The old rows still read through the repositories.
            assertEquals(listOf(KidProfile("p1", "Mèo", 2)), check.profiles())
            val question = check.questions("s1").single()
            assertEquals("27 + 18 = 45", question.confirmedAnswer)
            assertEquals(MathItem("27", "+", "18", "35", MathBlank.RESULT), question.math)
            assertEquals(listOf(File(filesDir, "photos/s1/ph1.jpg")), check.photos("s1", PhotoKind.ANSWER))

            val request = help.create("p1", "s1", "q1", HelpReason.CANNOT_GRADE, Instant.ofEpochMilli(4_000))
            val detail = help.detail(request.id)!!
            assertEquals(HelpStatus.OPEN, detail.request.status)
            assertEquals(question, detail.question)
            assertEquals(1, detail.attempts.size)
            assertEquals(listOf(File(filesDir, "photos/s1/ph1.jpg")), detail.answerPhotos)

            // Foreign keys are on in the migrated file too: a new read sets questionId to null.
            check.saveReadResult("s1", ReadResult(ImageQuality.CLEAR, "", emptyList()))
            assertNull(help.get(request.id)!!.questionId)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate2To3_keepsEveryRow_addsEmptyUsableTables_andMatchesSchema3() = runBlocking {
        helper.createDatabase(2).use { connection ->
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
        }

        // Runs MIGRATION_2_3 and compares the result with 3.json.
        helper.runMigrationsAndValidate(3, listOf(MIGRATION_2_3)).use { connection ->
            assertVersion1Rows(connection)
            assertEquals(
                listOf(listOf("h1", "p1", "s1", "q1", "CANNOT_GRADE", "OPEN", 4_000L, "SENT", 4_100L, null, "", 0L)),
                connection.rows("SELECT * FROM help_requests"),
            )

            // The new tables are empty.
            for (table in M3_TABLES) {
                assertEquals(listOf(listOf(0L)), connection.rows("SELECT COUNT(*) FROM $table"))
            }

            // They take rows with links to the old tables and to each other.
            connection.execSQL(
                "INSERT INTO lessons (id, profileId, subject, title, sourceText, status, extracted, createdAt, " +
                    "submittedAt, reviewedAt, notifyResult, notifiedAt) VALUES " +
                    "('les1', 'p1', 'TIENG_VIET', 'Bài 5', 'Voi con', 'READY', 1, 5000, 5100, 5200, NULL, NULL)",
            )
            connection.execSQL(
                "INSERT INTO lesson_pages (id, lessonId, path) VALUES ('pg1', 'les1', 'lessons/les1/pg1.jpg')",
            )
            // dueDate is an epoch day: 20403 is 2025-11-11.
            connection.execSQL(
                "INSERT INTO review_items (id, lessonId, profileId, position, question, answer, hint, criteria, " +
                    "sourceQuote, origin, box, dueDate, lastResultCorrect, createdOrder) VALUES " +
                    "('i1', 'les1', 'p1', 0, 'Hỏi', 'Đáp', 'Gợi ý', 'Tiêu chí', 'Trích', 'BOOK', 1, 20403, 0, 5200000)",
            )
            connection.execSQL(
                "INSERT INTO review_sessions (id, profileId, startedAt, completedAt) VALUES ('rs1', 'p1', 6000, NULL)",
            )
            connection.execSQL(
                "INSERT INTO review_attempts (id, sessionId, itemId, answer, source, verdict, note, at) VALUES " +
                    "('ra1', 'rs1', 'i1', 'con voi', 'VOICE', 'CORRECT', '', 6100)",
            )
            assertEquals(emptyList<List<Any?>>(), connection.rows("PRAGMA foreign_key_check"))

            // CASCADE: deleting the profile deletes the rows of every new table.
            connection.execSQL("PRAGMA foreign_keys = ON")
            connection.execSQL("DELETE FROM profiles WHERE id = 'p1'")
            for (table in M3_TABLES) {
                assertEquals(listOf(listOf(0L)), connection.rows("SELECT COUNT(*) FROM $table"))
            }
        }
    }

    @Test
    fun appDatabase_opensAVersion2File_andLessonsWork() = runBlocking {
        helper.createDatabase(2).use { connection ->
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
        }

        // The app opens the version 2 file. AppDatabase.build() must run MIGRATION_2_3 by itself.
        val db = AppDatabase.build(context, TEST_DB)
        try {
            val filesDir = tmp.newFolder("files")
            val lessons = RoomLessonRepository(db, filesDir, FixedAppClock(Instant.ofEpochMilli(10_000)))
            val help = RoomHelpRepository(db, filesDir, json)

            // The old rows still read through the repositories.
            assertEquals(KidProfile("p1", "Mèo", 2), lessons.profile("p1"))
            assertEquals(HelpStatus.OPEN, help.get("h1")!!.status)

            // The full lesson flow works on the migrated file.
            val draft = lessons.createDraft("p1", Instant.ofEpochMilli(10_000))
            val source = tmp.newFile("page.jpg").apply { writeText("page") }
            assertTrue(lessons.savePage(draft.id, source) is AppResult.Ok)
            val extract = LessonExtract(
                imageQuality = ImageQuality.CLEAR,
                subject = Subject.TIENG_VIET,
                title = "Bài 5",
                sourceText = "Voi con",
                items = listOf(ExtractedItem("Hỏi", "Đáp", "Gợi ý", "Tiêu chí", "Trích", ReviewOrigin.BOOK)),
            )
            assertEquals(
                LessonStatus.PENDING_REVIEW,
                lessons.saveExtraction(draft.id, extract, Instant.ofEpochMilli(11_000))!!.status,
            )
            assertEquals("Mèo", lessons.pendingReview().single().nickname)
            val items = lessons.draftItems(draft.id)
            assertTrue(lessons.approve(draft.id, "Bài 5", Subject.TIENG_VIET, items, Instant.ofEpochMilli(12_000)))
            assertEquals(listOf("Hỏi"), lessons.entries("p1").map { it.item.question })
            assertEquals(1, lessons.availability("p1", LocalDate.of(2026, 11, 11)).count)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate3To4_addsSyncTablesBackfillAndTriggers_andMatchesSchema4() = runBlocking {
        helper.createDatabase(3).use { connection ->
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
            insertVersion3Rows(connection)
        }

        // Runs MIGRATION_3_4 and compares the tables with 4.json.
        helper.runMigrationsAndValidate(4, listOf(MIGRATION_3_4)).use { connection ->
            assertVersion1Rows(connection)
            for (table in listOf("photo_uploads", "app_events", "sync_notices")) {
                assertEquals(listOf(listOf(0L)), connection.rows("SELECT COUNT(*) FROM $table"))
            }

            // One sync_state row: a new UUID, not applying, one seq per synced table (12), cursor 0.
            val state = connection.rows("SELECT id, installId, applying, nextSeq, pullCursor FROM sync_state").single()
            assertEquals(1L, state[0])
            assertEquals(state[1], UUID.fromString(state[1] as String).toString())
            assertEquals(listOf(0L, 12L, 0L), state.drop(2))

            // Backfill: every old row, but not the DRAFT lesson, its page, or the AI log.
            assertEquals(
                setOf(
                    listOf("profiles", "p1", "U"),
                    listOf("check_sessions", "s1", "U"),
                    listOf("check_sessions", "s2", "U"),
                    listOf("photos", "ph1", "U"),
                    listOf("questions", "q1", "U"),
                    listOf("attempts", "a1", "U"),
                    listOf("help_requests", "h1", "U"),
                    listOf("lessons", "les1", "U"),
                    listOf("lesson_pages", "pg1", "U"),
                    listOf("review_items", "i1", "U"),
                    listOf("review_sessions", "rs1", "U"),
                    listOf("review_attempts", "ra1", "U"),
                ),
                connection.rows("SELECT tableName, rowId, op FROM sync_outbox").toSet(),
            )

            // The triggers are there (Room's JSON does not know them, so check sqlite_master).
            assertEquals(
                ALL_TRIGGER_NAMES.toSet(),
                connection.rows("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'")
                    .map { it[0] }.toSet(),
            )

            // They work on the migrated file, also for two "UPDATE OR ABORT" of one row (what Room writes).
            connection.execSQL("UPDATE OR ABORT questions SET label = 'x' WHERE id = 'q1'")
            connection.execSQL("UPDATE OR ABORT questions SET label = 'y' WHERE id = 'q1'")
            assertEquals(
                listOf(listOf("U", 14L)),
                connection.rows("SELECT op, seq FROM sync_outbox WHERE tableName = 'questions' AND rowId = 'q1'"),
            )
        }
    }

    @Test
    fun appDatabase_opensAVersion3File_andSyncWorks() = runBlocking {
        helper.createDatabase(3).use { connection ->
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
            insertVersion3Rows(connection)
        }

        // The app opens the version 3 file. AppDatabase.build() must run MIGRATION_3_4 by itself.
        val db = AppDatabase.build(context, TEST_DB)
        try {
            assertEquals(ALL_TRIGGER_NAMES.toSet(), db.syncTriggerNames())
            val batch = RoomSyncStore(db, json).readBatch(100)
            assertEquals(12, batch.rows.size)
            assertEquals(db.syncDao().state()!!.installId, batch.installId)

            // A new write of the app is queued.
            val check = RoomCheckRepository(db, tmp.newFolder("files"), json)
            val started = check.startSession("p1")
            assertTrue(db.syncDao().outbox().any { it.tableName == "check_sessions" && it.rowId == started.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate4To5_addsAnEmptyRewardTable_withoutSyncTriggers_andMatchesSchema5() = runBlocking {
        val outboxSql = "SELECT tableName, rowId, op, seq FROM sync_outbox ORDER BY tableName, rowId"
        val stateSql = "SELECT installId, applying, nextSeq, pullCursor FROM sync_state"
        val before = helper.createDatabase(4).use { connection ->
            // 4.json has no triggers and no sync_state row: add them like a real version 4 install.
            connection.execSQL(
                "INSERT INTO sync_state (id, installId, applying, nextSeq, pullCursor) VALUES (1, 'i-1', 0, 0, 33)",
            )
            allTriggerSql().forEach { connection.execSQL(it) }
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
            insertVersion3Rows(connection)
            connection.rows(outboxSql) to connection.rows(stateSql)
        }

        // Runs MIGRATION_4_5 and compares the tables with 5.json.
        helper.runMigrationsAndValidate(5, listOf(MIGRATION_4_5)).use { connection ->
            assertVersion1Rows(connection)
            assertEquals(listOf(listOf(0L)), connection.rows("SELECT COUNT(*) FROM reward_grants"))

            // Nothing new in the outbox, the same seq and cursor, and the same triggers as before.
            assertEquals(before.first, connection.rows(outboxSql))
            assertEquals(before.second, connection.rows(stateSql))
            assertEquals(
                ALL_TRIGGER_NAMES.toSet(),
                connection.rows("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'")
                    .map { it[0] }.toSet(),
            )

            // A grant is not queued, and its foreign key points to profiles.
            connection.execSQL(
                "INSERT INTO reward_grants (id, profileId, emoji, title, streakDays, earnedOn, earnedAt, usedAt, " +
                    "seenByKid) VALUES ('g1', 'p1', '🍦', 'Ăn kem', 3, 20404, 9000, NULL, 0)",
            )
            assertEquals(before.first, connection.rows(outboxSql))
            assertEquals(before.second, connection.rows(stateSql))
            assertEquals(emptyList<List<Any?>>(), connection.rows("PRAGMA foreign_key_check"))

            // CASCADE: deleting the profile deletes its grants.
            connection.execSQL("PRAGMA foreign_keys = ON")
            connection.execSQL("DELETE FROM profiles WHERE id = 'p1'")
            assertEquals(listOf(listOf(0L)), connection.rows("SELECT COUNT(*) FROM reward_grants"))
        }
    }

    @Test
    fun appDatabase_opensAVersion4File_andRewardsWork() = runBlocking {
        helper.createDatabase(4).use { connection ->
            connection.execSQL(
                "INSERT INTO sync_state (id, installId, applying, nextSeq, pullCursor) VALUES (1, 'i-1', 0, 0, 0)",
            )
            allTriggerSql().forEach { connection.execSQL(it) }
            insertVersion1Rows(connection)
        }

        // The app opens the version 4 file. AppDatabase.build() must run MIGRATION_4_5 by itself.
        val db = AppDatabase.build(context, TEST_DB)
        try {
            val store = RoomSyncStore(db, json)
            val earned = Change.RewardEarned("g1", "p1", "🍦", "Ăn kem", 3, 20_404, 9_000)
            assertTrue(store.apply(listOf(ChangeEntry(1, "a", earned)), cursor = 1).isEmpty())

            val rewards = RoomRewardRepository(db)
            assertEquals(1, rewards.menuInfo("p1").newOnes.size)
            rewards.markSeen(listOf("g1"))
            assertEquals(RewardMenuInfo(unused = 1, total = 1, newOnes = emptyList()), rewards.menuInfo("p1"))
            assertEquals(ALL_TRIGGER_NAMES.toSet(), db.syncTriggerNames())
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate5To6_addsNullableColumns_keepsTriggersAndOutbox_andMatchesSchema6() = runBlocking {
        val outboxSql = "SELECT tableName, rowId, op, seq FROM sync_outbox ORDER BY tableName, rowId"
        val stateSql = "SELECT installId, applying, nextSeq, pullCursor FROM sync_state"
        val triggerSql = "SELECT name, sql FROM sqlite_master WHERE type = 'trigger' ORDER BY name"
        val before = helper.createDatabase(5).use { connection ->
            // 5.json has no triggers and no sync_state row: add them like a real version 5 install.
            connection.execSQL(
                "INSERT INTO sync_state (id, installId, applying, nextSeq, pullCursor) VALUES (1, 'i-1', 0, 0, 40)",
            )
            allTriggerSql().forEach { connection.execSQL(it) }
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
            insertVersion3Rows(connection)
            Triple(connection.rows(outboxSql), connection.rows(stateSql), connection.rows(triggerSql))
        }

        // Runs MIGRATION_5_6 and compares the tables with 6.json.
        helper.runMigrationsAndValidate(6, listOf(MIGRATION_5_6)).use { connection ->
            assertVersion1Rows(connection)
            // Old rows keep their values, and the new columns are null.
            assertEquals(
                listOf(listOf("i1", "Hỏi", "BOOK", 1L, 20_403L, null)),
                connection.rows("SELECT id, question, origin, box, dueDate, similarOf FROM review_items"),
            )
            assertEquals(
                listOf(listOf("h1", "s1", "q1", "CANNOT_GRADE", "OPEN", "SENT", null, null)),
                connection.rows(
                    "SELECT id, sessionId, questionId, reason, status, notifyResult, reviewItemId, reviewSessionId " +
                        "FROM help_requests",
                ),
            )

            // The migration queues nothing, and the triggers are exactly the same.
            assertEquals(before.first, connection.rows(outboxSql))
            assertEquals(before.second, connection.rows(stateSql))
            assertEquals(before.third, connection.rows(triggerSql))
            assertEquals(
                ALL_TRIGGER_NAMES.toSet(),
                connection.rows("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'")
                    .map { it[0] }.toSet(),
            )

            // A REVIEW_EXPLAIN request: no check session, no question, no foreign key on the new columns.
            connection.execSQL(
                "INSERT INTO help_requests (id, profileId, sessionId, questionId, reason, status, createdAt, " +
                    "notifyResult, notifiedAt, resolvedAt, parentNote, seenByKid, reviewItemId, reviewSessionId) " +
                    "VALUES ('h2', 'p1', NULL, NULL, 'REVIEW_EXPLAIN', 'OPEN', 9000, NULL, NULL, NULL, '', 0, " +
                    "'i1', 'rs1')",
            )
            assertEquals(emptyList<List<Any?>>(), connection.rows("PRAGMA foreign_key_check"))
            // The old help_requests trigger queues it (the push reads the row with SELECT *).
            assertEquals(
                listOf(listOf("U")),
                connection.rows("SELECT op FROM sync_outbox WHERE tableName = 'help_requests' AND rowId = 'h2'"),
            )
            // similarOf is not a schedule column: changing it queues nothing.
            val outboxBefore = connection.rows(outboxSql)
            connection.execSQL("UPDATE review_items SET similarOf = 'root' WHERE id = 'i1'")
            assertEquals(outboxBefore, connection.rows(outboxSql))
        }
    }

    @Test
    fun migrate6To7_preservesReviewHistoryAndQueuesSkipConsumption() = runBlocking {
        helper.createDatabase(6).use { connection ->
            connection.execSQL(
                "INSERT INTO sync_state (id, installId, applying, nextSeq, pullCursor) VALUES (1, 'i-1', 0, 0, 40)",
            )
            insertVersion1Rows(connection)
            insertVersion3Rows(connection)
            connection.execSQL("UPDATE review_items SET box = 3 WHERE id = 'i1'")
        }

        helper.runMigrationsAndValidate(7, listOf(MIGRATION_6_7)).use { connection ->
            assertEquals(
                listOf(listOf(3L, 20_403L, 0L, 0L, 0L)),
                connection.rows("SELECT box, dueDate, retired, skipRevision, skippedRevision FROM review_items"),
            )
            assertEquals(listOf(listOf("ra1", "con voi")), connection.rows("SELECT id, answer FROM review_attempts"))
            assertEquals(
                listOf(listOf(40L, 0L)),
                connection.rows("SELECT pullCursor, reviewQueueRestored FROM sync_state"),
            )
            assertTrue(connection.rows("SELECT rowId FROM sync_outbox").isEmpty())

            connection.execSQL("UPDATE review_items SET skippedRevision = 1 WHERE id = 'i1'")
            assertEquals(
                listOf(listOf("i1")),
                connection.rows("SELECT rowId FROM sync_outbox WHERE tableName = 'review_items'"),
            )
        }
    }

    @Test
    fun migrate7To8_addsVariantsAndColumns_backfillsEverWrong_andRecreatesTheTrigger() = runBlocking {
        val triggerSql = "SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'"
        helper.createDatabase(7).use { connection ->
            insertVersion7State(connection)
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
            insertVersion3Rows(connection)
            insertWrongItem(connection)
            connection.execSQL("DELETE FROM sync_outbox")
        }

        // Runs MIGRATION_7_8 and compares the tables with 8.json.
        helper.runMigrationsAndValidate(8, listOf(MIGRATION_7_8)).use { connection ->
            assertVersion1Rows(connection)
            // Old rows keep their values. everWrong comes from the INCORRECT attempt (i2 only).
            assertEquals(
                listOf(
                    listOf("i1", 1L, 20_403L, 0L, 0L, null, 0L),
                    listOf("i2", 3L, 20_404L, 0L, 1L, null, 0L),
                ),
                connection.rows(
                    "SELECT id, box, dueDate, retired, everWrong, bonusDate, retiredByParent FROM review_items " +
                        "ORDER BY id",
                ),
            )
            assertEquals(
                listOf(listOf("ra1", null), listOf("ra2", null)),
                connection.rows("SELECT id, variantId FROM review_attempts ORDER BY id"),
            )
            assertEquals(listOf(listOf("h1", null)), connection.rows("SELECT id, reviewVariantId FROM help_requests"))
            // The next pull asks for variants=restore once. The other state stays.
            assertEquals(
                listOf(listOf(40L, 1L, 0L)),
                connection.rows("SELECT pullCursor, reviewQueueRestored, reviewVariantsRestored FROM sync_state"),
            )
            // The backfill queues nothing: the server runs the same backfill.
            assertTrue(connection.rows("SELECT rowId FROM sync_outbox").isEmpty())
            assertEquals(ALL_TRIGGER_NAMES.toSet(), connection.rows(triggerSql).map { it[0] }.toSet())
            val itemTrigger = connection.rows(
                "SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = 'sync_review_items_upd'",
            ).single()[0] as String
            assertTrue(itemTrigger, itemTrigger.contains("everWrong") && itemTrigger.contains("bonusDate"))

            // A variant from the server: no foreign key, no outbox entry.
            connection.execSQL(
                "INSERT INTO review_variants (id, itemId, position, question, answer, hint, criteria) " +
                    "VALUES ('v1', 'i1', 1, 'Hỏi 2', 'Đáp 2', '', '')",
            )
            assertEquals(emptyList<List<Any?>>(), connection.rows("PRAGMA foreign_key_check"))
            assertTrue(connection.rows("SELECT rowId FROM sync_outbox").isEmpty())

            // retiredByParent is server data: no push. bonusDate and everWrong are pushed.
            connection.execSQL("UPDATE review_items SET retiredByParent = 1 WHERE id = 'i1'")
            assertTrue(connection.rows("SELECT rowId FROM sync_outbox").isEmpty())
            connection.execSQL("UPDATE review_items SET bonusDate = 20410 WHERE id = 'i1'")
            connection.execSQL("UPDATE review_items SET everWrong = 1 WHERE id = 'i1'")
            assertEquals(
                listOf(listOf("i1")),
                connection.rows("SELECT rowId FROM sync_outbox WHERE tableName = 'review_items'"),
            )
        }
    }

    @Test
    fun appDatabase_opensAVersion7File_andVariantsWork() = runBlocking {
        helper.createDatabase(7).use { connection ->
            insertVersion7State(connection)
            insertVersion1Rows(connection)
            insertVersion3Rows(connection)
        }

        // The app opens the version 7 file. AppDatabase.build() must run MIGRATION_7_8 by itself.
        val db = AppDatabase.build(context, TEST_DB)
        try {
            db.reviewVariantDao().replaceForItem(
                "i1",
                listOf(ReviewVariantEntity("v1", "i1", 1, "Hỏi biến thể", "Đáp biến thể", "", "")),
            )
            val clock = FixedAppClock(Instant.ofEpochMilli(10_000))
            val lessons = RoomLessonRepository(db, tmp.newFolder("files"), clock)
            val pool = lessons.pool("p1", clock.today())
            assertEquals(listOf("v1"), pool.variants.getValue("i1").map { it.id })

            assertEquals(
                AppResult.Ok(Unit),
                lessons.requestExplain("p1", "rs1", "i1", Instant.ofEpochMilli(10_000), variantId = "v1"),
            )
            val help = RoomHelpRepository(db, tmp.newFolder("files2"), json)
            val explain = help.open().single { it.reason == HelpReason.REVIEW_EXPLAIN }
            assertEquals("v1", explain.reviewVariantId)
            assertEquals(ReviewHelpInfo("Hỏi biến thể", "Đáp biến thể"), help.detail(explain.id)!!.review)
            assertEquals(ALL_TRIGGER_NAMES.toSet(), db.syncTriggerNames())
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate8To9_addsTheLookColumns_keepsProfiles_andTheProfileTrigger() = runBlocking {
        val triggerSql = "SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%' ORDER BY name"
        val triggersBefore = helper.createDatabase(8).use { connection ->
            // The sync_state row and the triggers (8.json has none). Only the profiles trigger matters here.
            insertVersion7State(connection)
            insertVersion1Rows(connection)
            connection.execSQL("DELETE FROM sync_outbox")
            connection.rows(triggerSql)
        }

        // Runs MIGRATION_8_9 and compares the tables with 9.json.
        helper.runMigrationsAndValidate(9, listOf(MIGRATION_8_9)).use { connection ->
            assertEquals(
                listOf(listOf("p1", "Mèo", null, null)),
                connection.rows("SELECT id, nickname, animal, color FROM profiles"),
            )
            assertEquals(triggersBefore, connection.rows(triggerSql))
            // The profiles trigger still queues only new rows: a look update queues nothing.
            connection.execSQL("UPDATE profiles SET animal = 'CAT', color = 'PINK' WHERE id = 'p1'")
            assertEquals(emptyList<List<Any?>>(), connection.rows("SELECT rowId FROM sync_outbox"))
            connection.execSQL("INSERT INTO profiles (id, nickname, grade) VALUES ('p2', 'Bin', 4)")
            assertEquals(
                listOf(listOf("p2")),
                connection.rows("SELECT rowId FROM sync_outbox WHERE tableName = 'profiles'"),
            )
        }
    }

    /** A real version 7 install: the sync_state row and the v7 triggers (7.json has none). */
    private fun insertVersion7State(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO sync_state (id, installId, applying, nextSeq, pullCursor, reviewQueueRestored) " +
                "VALUES (1, 'i-1', 0, 0, 40, 1)",
        )
        allTriggerSql().forEach { connection.execSQL(it) }
        connection.execSQL("DROP TRIGGER IF EXISTS sync_review_items_upd")
        triggerSql(SYNC_TABLES.single { it.name == "review_items" }, SCHEDULE_COLUMNS_V7)
            .forEach { connection.execSQL(it) }
    }

    /** A second item of les1 with one INCORRECT answer (for the everWrong backfill). */
    private fun insertWrongItem(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO review_items (id, lessonId, profileId, position, question, answer, hint, criteria, " +
                "sourceQuote, origin, box, dueDate, lastResultCorrect, createdOrder) VALUES " +
                "('i2', 'les1', 'p1', 1, 'Hỏi 2', 'Đáp 2', '', '', '', 'GENERATED', 3, 20404, 0, 5200001)",
        )
        connection.execSQL(
            "INSERT INTO review_attempts (id, sessionId, itemId, answer, source, verdict, note, at) VALUES " +
                "('ra2', 'rs1', 'i2', 'sai', 'TYPED', 'INCORRECT', '', 6200)",
        )
    }

    @Test
    fun appDatabase_opensAVersion5File_andExplainAndSimilarWork() = runBlocking {
        helper.createDatabase(5).use { connection ->
            connection.execSQL(
                "INSERT INTO sync_state (id, installId, applying, nextSeq, pullCursor) VALUES (1, 'i-1', 0, 0, 0)",
            )
            allTriggerSql().forEach { connection.execSQL(it) }
            insertVersion1Rows(connection)
            insertVersion2Rows(connection)
            insertVersion3Rows(connection)
        }

        // The app opens the version 5 file. AppDatabase.build() must run MIGRATION_5_6 by itself.
        val db = AppDatabase.build(context, TEST_DB)
        try {
            val lessons = RoomLessonRepository(db, tmp.newFolder("files"), FixedAppClock(Instant.ofEpochMilli(10_000)))
            val item = lessons.entries("p1").single().item
            assertNull(item.similarOf)

            assertEquals(AppResult.Ok(Unit), lessons.requestExplain("p1", "rs1", item.id, Instant.ofEpochMilli(10_000)))
            val help = RoomHelpRepository(db, tmp.newFolder("files2"), json)
            val explain = help.open().single { it.reason == HelpReason.REVIEW_EXPLAIN }
            assertEquals(item.id, explain.reviewItemId)
            assertEquals("rs1", explain.reviewSessionId)

            // The push has the new row with its review columns.
            val pushed = RoomSyncStore(db, json).readBatch(100).rows.single { it.id == explain.id }
            assertEquals("help_requests", pushed.table)
            assertEquals(item.id, pushed.row.jsonObject.getValue("reviewItemId").jsonPrimitive.content)
            assertEquals(ALL_TRIGGER_NAMES.toSet(), db.syncTriggerNames())
        } finally {
            db.close()
        }
    }

    /** M3 rows: a READY lesson with a page, an item and a review; a DRAFT lesson with a page. */
    private fun insertVersion3Rows(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO lessons (id, profileId, subject, title, sourceText, status, extracted, createdAt, " +
                "submittedAt, reviewedAt, notifyResult, notifiedAt) VALUES " +
                "('les1', 'p1', 'TIENG_VIET', 'Bài 5', 'Voi con', 'READY', 1, 5000, 5100, 5200, NULL, NULL), " +
                "('les2', 'p1', 'KHAC', '', '', 'DRAFT', 0, 5300, NULL, NULL, NULL, NULL)",
        )
        connection.execSQL(
            "INSERT INTO lesson_pages (id, lessonId, path) VALUES " +
                "('pg1', 'les1', 'lessons/les1/pg1.jpg'), ('pg2', 'les2', 'lessons/les2/pg2.jpg')",
        )
        connection.execSQL(
            "INSERT INTO review_items (id, lessonId, profileId, position, question, answer, hint, criteria, " +
                "sourceQuote, origin, box, dueDate, lastResultCorrect, createdOrder) VALUES " +
                "('i1', 'les1', 'p1', 0, 'Hỏi', 'Đáp', 'Gợi ý', 'Tiêu chí', 'Trích', 'BOOK', 1, 20403, 0, 5200000)",
        )
        connection.execSQL(
            "INSERT INTO review_sessions (id, profileId, startedAt, completedAt) VALUES ('rs1', 'p1', 6000, 6500)",
        )
        connection.execSQL(
            "INSERT INTO review_attempts (id, sessionId, itemId, answer, source, verdict, note, at) VALUES " +
                "('ra1', 'rs1', 'i1', 'con voi', 'VOICE', 'CORRECT', '', 6100)",
        )
    }

    /** The same values as the M1 app writes: enums by name, instants as epoch millis, booleans as 0/1. */
    private fun insertVersion1Rows(connection: SQLiteConnection) {
        connection.execSQL("INSERT INTO profiles (id, nickname, grade) VALUES ('p1', 'Mèo', 2)")
        connection.execSQL(
            "INSERT INTO check_sessions (id, profileId, startedAt, completedAt) VALUES " +
                "('s1', 'p1', 1000, NULL), ('s2', 'p1', 2000, 3000)",
        )
        connection.execSQL(
            "INSERT INTO photos (id, sessionId, kind, path) VALUES ('ph1', 's1', 'ANSWER', 'photos/s1/ph1.jpg')",
        )
        connection.prepare(
            "INSERT INTO questions (id, sessionId, questionIndex, label, type, taskText, passageText, readAnswer, " +
                "mathJson, unsureJson, confirmedAnswer, confirmedMathJson, readFixedByKid, status, outcome, " +
                "helpLevel, hintsJson, messageForKid, wrongAttempts) VALUES ('q1', 's1', 0, 'Bài 1a', 'ARITHMETIC', " +
                "'Tính:', '', '27 + 18 = 35', ?, '[\"35\"]', '27 + 18 = 45', ?, 1, 'INCORRECT', NULL, 1, " +
                "'[\"a\",\"b\",\"c\"]', 'Gần đúng rồi!', 2)",
        ).use { statement ->
            statement.bindText(1, mathJson)
            statement.bindText(2, mathJson)
            statement.step()
        }
        connection.execSQL(
            "INSERT INTO attempts (id, questionId, answer, source, correct, at) VALUES ('a1', 'q1', '45', 'KEYPAD', 0, 1500)",
        )
        connection.execSQL(
            "INSERT INTO ai_call_logs (id, kind, model, inputTokens, outputTokens, costMicroUsd, ok, errorKind, " +
                "errorDetail, at, durationMs, responseText) VALUES " +
                "('l1', 'READ', 'claude-haiku-5-5', 100, 20, 345, 1, NULL, NULL, 900, 850, '{}')",
        )
    }

    /** A help request with links to the version 1 rows, as the M2 app writes it. */
    private fun insertVersion2Rows(connection: SQLiteConnection) {
        connection.execSQL(
            "INSERT INTO help_requests (id, profileId, sessionId, questionId, reason, status, createdAt, " +
                "notifyResult, notifiedAt, resolvedAt, parentNote, seenByKid) " +
                "VALUES ('h1', 'p1', 's1', 'q1', 'CANNOT_GRADE', 'OPEN', 4000, 'SENT', 4100, NULL, '', 0)",
        )
    }

    /** The rows of [insertVersion1Rows], unchanged. */
    private fun assertVersion1Rows(connection: SQLiteConnection) {
        assertEquals(listOf(listOf("p1", "Mèo", 2L)), connection.rows("SELECT * FROM profiles"))
        assertEquals(
            listOf(listOf("s1", "p1", 1_000L, null), listOf("s2", "p1", 2_000L, 3_000L)),
            connection.rows("SELECT * FROM check_sessions ORDER BY id"),
        )
        assertEquals(
            listOf(listOf("ph1", "s1", "ANSWER", "photos/s1/ph1.jpg")),
            connection.rows("SELECT * FROM photos"),
        )
        assertEquals(
            listOf(
                listOf(
                    "q1", "s1", 0L, "Bài 1a", "ARITHMETIC", "Tính:", "", "27 + 18 = 35", mathJson, "[\"35\"]",
                    "27 + 18 = 45", mathJson, 1L, "INCORRECT", null, 1L, "[\"a\",\"b\",\"c\"]", "Gần đúng rồi!", 2L,
                ),
            ),
            connection.rows("SELECT * FROM questions"),
        )
        assertEquals(
            listOf(listOf("a1", "q1", "45", "KEYPAD", 0L, 1_500L)),
            connection.rows("SELECT * FROM attempts"),
        )
        assertEquals(
            listOf(listOf("l1", "READ", "claude-haiku-5-5", 100L, 20L, 345L, 1L, null, null, 900L, 850L, "{}")),
            connection.rows("SELECT * FROM ai_call_logs"),
        )
    }

    private val mathJson = json.encodeToString(MathItem.serializer(), MathItem("27", "+", "18", "35", MathBlank.RESULT))

    private fun SQLiteConnection.rows(sql: String): List<List<Any?>> = prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add(
                    List(statement.getColumnCount()) { index ->
                        when (statement.getColumnType(index)) {
                            SQLITE_DATA_NULL -> null
                            SQLITE_DATA_INTEGER -> statement.getLong(index)
                            SQLITE_DATA_FLOAT -> statement.getDouble(index)
                            else -> statement.getText(index)
                        }
                    },
                )
            }
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"

        // Children first, so the list reads in foreign key order.
        val M3_TABLES = listOf("review_attempts", "review_sessions", "review_items", "lesson_pages", "lessons")

        // Column type codes from SQLite (sqlite3_column_type).
        const val SQLITE_DATA_INTEGER = 1
        const val SQLITE_DATA_FLOAT = 2
        const val SQLITE_DATA_NULL = 5
    }
}
