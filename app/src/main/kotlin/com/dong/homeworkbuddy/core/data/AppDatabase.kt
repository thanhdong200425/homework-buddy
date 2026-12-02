package com.dong.homeworkbuddy.core.data

import android.content.Context
import androidx.room3.ColumnTypeConverter
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import com.dong.homeworkbuddy.core.data.dao.AiCallLogDao
import com.dong.homeworkbuddy.core.data.dao.AppEventDao
import com.dong.homeworkbuddy.core.data.dao.AttemptDao
import com.dong.homeworkbuddy.core.data.dao.CheckSessionDao
import com.dong.homeworkbuddy.core.data.dao.HelpRequestDao
import com.dong.homeworkbuddy.core.data.dao.LessonDao
import com.dong.homeworkbuddy.core.data.dao.LessonPageDao
import com.dong.homeworkbuddy.core.data.dao.PhotoDao
import com.dong.homeworkbuddy.core.data.dao.PhotoUploadDao
import com.dong.homeworkbuddy.core.data.dao.ProfileDao
import com.dong.homeworkbuddy.core.data.dao.QuestionDao
import com.dong.homeworkbuddy.core.data.dao.ReviewAttemptDao
import com.dong.homeworkbuddy.core.data.dao.ReviewItemDao
import com.dong.homeworkbuddy.core.data.dao.ReviewSessionDao
import com.dong.homeworkbuddy.core.data.dao.ReviewVariantDao
import com.dong.homeworkbuddy.core.data.dao.RewardGrantDao
import com.dong.homeworkbuddy.core.data.dao.SyncDao
import com.dong.homeworkbuddy.core.data.dao.SyncNoticeDao
import com.dong.homeworkbuddy.core.data.entities.AiCallLogEntity
import com.dong.homeworkbuddy.core.data.entities.AppEventEntity
import com.dong.homeworkbuddy.core.data.entities.AttemptEntity
import com.dong.homeworkbuddy.core.data.entities.CheckSessionEntity
import com.dong.homeworkbuddy.core.data.entities.HelpRequestEntity
import com.dong.homeworkbuddy.core.data.entities.LessonEntity
import com.dong.homeworkbuddy.core.data.entities.LessonPageEntity
import com.dong.homeworkbuddy.core.data.entities.PhotoEntity
import com.dong.homeworkbuddy.core.data.entities.PhotoUploadEntity
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.QuestionEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewAttemptEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewItemEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewSessionEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity
import com.dong.homeworkbuddy.core.data.entities.RewardGrantEntity
import com.dong.homeworkbuddy.core.data.entities.SyncNoticeEntity
import com.dong.homeworkbuddy.core.data.entities.SyncOutboxEntity
import com.dong.homeworkbuddy.core.data.entities.SyncStateEntity
import com.dong.homeworkbuddy.core.sync.allTriggerSql
import kotlinx.coroutines.Dispatchers
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The app database.
 * - Enums are saved by name (Room's built-in enum converter). Instants are saved as epoch millis and
 *   LocalDates as epoch days ([Converters]).
 * - Version 2 (M2) adds help_requests ([MIGRATION_1_2]).
 * - Version 3 (M3) adds lessons, lesson_pages, review_items, review_sessions and review_attempts ([MIGRATION_2_3]).
 * - Version 4 (v2 sync) adds sync_outbox, sync_state, photo_uploads, app_events, sync_notices and the
 *   sync triggers ([MIGRATION_3_4]). A fresh install gets the triggers from [SyncSetup.onCreate].
 * - Version 5 (rewards) adds reward_grants, with no sync triggers ([MIGRATION_4_5]).
 * - Version 6 (similar questions, explain requests) adds review_items.similarOf and
 *   help_requests.reviewItemId / reviewSessionId ([MIGRATION_5_6]). The triggers do not change.
 * - Version 7 adds the review queue state and the one-time restore marker ([MIGRATION_6_7]).
 * - Version 8 (review variants, server/CONTRACT.md §18) adds review_variants (no sync trigger), the
 *   columns everWrong / bonusDate / retiredByParent, attempt and explain variant ids, and the variants
 *   restore marker. The review_items trigger also fires on everWrong and bonusDate ([MIGRATION_7_8]).
 * - Version 9 (kid look, server/CONTRACT.md §20) adds profiles.animal and profiles.color ([MIGRATION_8_9]).
 * - Each new version needs a real migration in Migrations.kt and a test in MigrationTest.
 */
@Database(
    entities = [
        ProfileEntity::class,
        CheckSessionEntity::class,
        PhotoEntity::class,
        QuestionEntity::class,
        AttemptEntity::class,
        AiCallLogEntity::class,
        HelpRequestEntity::class,
        LessonEntity::class,
        LessonPageEntity::class,
        ReviewItemEntity::class,
        ReviewSessionEntity::class,
        ReviewAttemptEntity::class,
        SyncOutboxEntity::class,
        SyncStateEntity::class,
        PhotoUploadEntity::class,
        AppEventEntity::class,
        SyncNoticeEntity::class,
        RewardGrantEntity::class,
        ReviewVariantEntity::class,
    ],
    version = 9,
    exportSchema = true,
)
@ColumnTypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao

    abstract fun checkSessionDao(): CheckSessionDao

    abstract fun photoDao(): PhotoDao

    abstract fun questionDao(): QuestionDao

    abstract fun attemptDao(): AttemptDao

    abstract fun aiCallLogDao(): AiCallLogDao

    abstract fun helpRequestDao(): HelpRequestDao

    abstract fun lessonDao(): LessonDao

    abstract fun lessonPageDao(): LessonPageDao

    abstract fun reviewItemDao(): ReviewItemDao

    abstract fun reviewSessionDao(): ReviewSessionDao

    abstract fun reviewAttemptDao(): ReviewAttemptDao

    abstract fun syncDao(): SyncDao

    abstract fun photoUploadDao(): PhotoUploadDao

    abstract fun appEventDao(): AppEventDao

    abstract fun syncNoticeDao(): SyncNoticeDao

    abstract fun rewardGrantDao(): RewardGrantDao

    abstract fun reviewVariantDao(): ReviewVariantDao

    companion object {
        const val DEFAULT_NAME = "homework-buddy.db"

        /**
         * The real database file. Call it once and keep the result (AppContainer).
         * - No destructive fallback: a missing migration must crash, not delete the children's data.
         */
        fun build(context: Context, name: String = DEFAULT_NAME): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name).configure()

        /** A database only in memory, for tests. Same settings as [build]. */
        fun inMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, AppDatabase::class.java).configure()

        private fun RoomDatabase.Builder<AppDatabase>.configure(): AppDatabase = setDriver(AndroidSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(*ALL_MIGRATIONS)
            .addCallback(ForeignKeysOn)
            .addCallback(SyncSetup)
            .build()
    }

    /** SQLite checks foreign keys (and runs CASCADE) only when this pragma is on. Same as in Lexio. */
    private object ForeignKeysOn : Callback() {
        override suspend fun onOpen(connection: SQLiteConnection) {
            connection.prepare("PRAGMA foreign_keys = ON").use { statement -> statement.step() }
        }
    }

    /**
     * v2 sync setup.
     * - onCreate (fresh install only): the sync_state row with a new installId, and the sync triggers.
     *   An upgraded install gets both from MIGRATION_3_4 instead.
     * - onOpen (every start): applying back to 0. Why: if the app died inside a PullApplier transaction
     *   the flag is rolled back anyway, but a flag stuck at 1 would stop every sync without an error.
     *   The sync_state row is added again if it is missing, for the same reason.
     */
    internal object SyncSetup : Callback() {
        override suspend fun onCreate(connection: SQLiteConnection) {
            insertSyncState(connection, UUID.randomUUID().toString())
            allTriggerSql().forEach { connection.execSQL(it) }
        }

        override suspend fun onOpen(connection: SQLiteConnection) {
            insertSyncState(connection, UUID.randomUUID().toString())
            connection.execSQL("UPDATE sync_state SET applying = 0 WHERE id = 1")
        }
    }
}

/** Column converters. Plain functions, so a JVM test can check them. */
class Converters {
    @ColumnTypeConverter
    fun instantToEpochMillis(value: Instant): Long = value.toEpochMilli()

    @ColumnTypeConverter
    fun epochMillisToInstant(value: Long): Instant = Instant.ofEpochMilli(value)

    /**
     * A date (for example a review due date) as the number of days since 1970-01-01.
     * Why a number and not text: SQL can compare it (`dueDate <= :today`) and it has no format to get wrong.
     */
    @ColumnTypeConverter
    fun localDateToEpochDay(value: LocalDate): Long = value.toEpochDay()

    @ColumnTypeConverter
    fun epochDayToLocalDate(value: Long): LocalDate = LocalDate.ofEpochDay(value)
}
