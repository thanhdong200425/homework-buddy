package com.dong.homeworkbuddy.core.data

import android.content.Context
import androidx.room3.ColumnTypeConverter
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.dong.homeworkbuddy.core.data.dao.AiCallLogDao
import com.dong.homeworkbuddy.core.data.dao.AttemptDao
import com.dong.homeworkbuddy.core.data.dao.CheckSessionDao
import com.dong.homeworkbuddy.core.data.dao.HelpRequestDao
import com.dong.homeworkbuddy.core.data.dao.LessonDao
import com.dong.homeworkbuddy.core.data.dao.LessonPageDao
import com.dong.homeworkbuddy.core.data.dao.PhotoDao
import com.dong.homeworkbuddy.core.data.dao.ProfileDao
import com.dong.homeworkbuddy.core.data.dao.QuestionDao
import com.dong.homeworkbuddy.core.data.dao.ReviewAttemptDao
import com.dong.homeworkbuddy.core.data.dao.ReviewItemDao
import com.dong.homeworkbuddy.core.data.dao.ReviewSessionDao
import com.dong.homeworkbuddy.core.data.entities.AiCallLogEntity
import com.dong.homeworkbuddy.core.data.entities.AttemptEntity
import com.dong.homeworkbuddy.core.data.entities.CheckSessionEntity
import com.dong.homeworkbuddy.core.data.entities.HelpRequestEntity
import com.dong.homeworkbuddy.core.data.entities.LessonEntity
import com.dong.homeworkbuddy.core.data.entities.LessonPageEntity
import com.dong.homeworkbuddy.core.data.entities.PhotoEntity
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.QuestionEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewAttemptEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewItemEntity
import com.dong.homeworkbuddy.core.data.entities.ReviewSessionEntity
import kotlinx.coroutines.Dispatchers
import java.time.Instant
import java.time.LocalDate

/**
 * The app database.
 * - Enums are saved by name (Room's built-in enum converter). Instants are saved as epoch millis and
 *   LocalDates as epoch days ([Converters]).
 * - Version 2 (M2) adds help_requests ([MIGRATION_1_2]).
 * - Version 3 (M3) adds lessons, lesson_pages, review_items, review_sessions and review_attempts ([MIGRATION_2_3]).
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
    ],
    version = 3,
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
            .build()
    }

    /** SQLite checks foreign keys (and runs CASCADE) only when this pragma is on. Same as in Lexio. */
    private object ForeignKeysOn : Callback() {
        override suspend fun onOpen(connection: SQLiteConnection) {
            connection.prepare("PRAGMA foreign_keys = ON").use { statement -> statement.step() }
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
