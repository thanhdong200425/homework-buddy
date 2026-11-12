package com.dong.homeworkbuddy

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.dong.homeworkbuddy.core.ai.AssetPromptSource
import com.dong.homeworkbuddy.core.ai.ClaudeClient
import com.dong.homeworkbuddy.core.ai.HomeworkAi
import com.dong.homeworkbuddy.core.ai.ImagePreparer
import com.dong.homeworkbuddy.core.ai.createAnthropicClient
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.RoomAiCallLogger
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.core.time.SystemAppClock
import com.dong.homeworkbuddy.feature.character.RoomStreakSource
import com.dong.homeworkbuddy.feature.character.StreakSource
import com.dong.homeworkbuddy.feature.check.CheckFlowViewModel
import com.dong.homeworkbuddy.feature.check.CheckRepository
import com.dong.homeworkbuddy.feature.check.HelpRequester
import com.dong.homeworkbuddy.feature.check.ImagePrep
import com.dong.homeworkbuddy.feature.check.RoomCheckRepository
import com.dong.homeworkbuddy.feature.help.DefaultHelpRequester
import com.dong.homeworkbuddy.feature.help.HelpRepository
import com.dong.homeworkbuddy.feature.help.ParentDataSource
import com.dong.homeworkbuddy.feature.help.RoomHelpRepository
import com.dong.homeworkbuddy.feature.help.RoomParentDataSource
import com.dong.homeworkbuddy.feature.help.TelegramNotifier
import com.dong.homeworkbuddy.feature.help.WorkManagerHelpScheduler
import com.dong.homeworkbuddy.feature.parent.ParentViewModel
import com.dong.homeworkbuddy.feature.parent.PinStore
import com.dong.homeworkbuddy.feature.review.AddLessonViewModel
import com.dong.homeworkbuddy.feature.review.LessonNotifyScheduler
import com.dong.homeworkbuddy.feature.review.ReviewViewModel
import com.dong.homeworkbuddy.feature.review.RoomLessonRepository
import com.dong.homeworkbuddy.feature.review.WorkManagerLessonScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Holds the app's long-lived objects. Add each new dependency here, not in a global object. */
class AppContainer(private val context: Context) {
    val clock: AppClock = SystemAppClock()
    val json = Json { ignoreUnknownKeys = true }

    val database: AppDatabase by lazy { AppDatabase.build(context) }

    val aiLogger: RoomAiCallLogger by lazy { RoomAiCallLogger(database.aiCallLogDao()) }

    val hasClaudeKey: Boolean = BuildConfig.CLAUDE_API_KEY.isNotBlank()
    val hasTelegramConfig: Boolean =
        BuildConfig.TELEGRAM_BOT_TOKEN.isNotBlank() && BuildConfig.TELEGRAM_CHAT_ID.isNotBlank()

    val homeworkAi: HomeworkAi by lazy {
        // No key: HomeworkAi returns MissingConfig, and the SDK client is never built.
        val claude = if (hasClaudeKey) {
            val baseUrl = BuildConfig.CLAUDE_BASE_URL.ifBlank { null } // only set in debug, for the mock server
            ClaudeClient(createAnthropicClient(BuildConfig.CLAUDE_API_KEY, baseUrl), aiLogger, clock = { clock.now() })
        } else {
            null
        }
        HomeworkAi(ai = claude, prompts = AssetPromptSource(context), json = json)
    }

    val checkRepository: CheckRepository by lazy {
        RoomCheckRepository(database, context.filesDir, json, clock = clock)
    }

    /** ImagePreparer throws on a broken file; here it becomes an error value. Runs off the main thread. */
    val imagePrep = ImagePrep { file ->
        withContext(Dispatchers.Default) {
            try {
                AppResult.Ok(ImagePreparer.prepare(file))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(AppError.Unexpected("cannot prepare photo: ${e.javaClass.simpleName}"))
            }
        }
    }

    val helpRepository: HelpRepository by lazy { RoomHelpRepository(database, context.filesDir, json) }

    val parentData: ParentDataSource by lazy { RoomParentDataSource(database) }

    // One DataStore per file in the whole process: DataStore fails if two instances use the same file.
    private val parentPrefs: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile("parent_mode") })
    }

    val pinStore: PinStore by lazy { PinStore(parentPrefs, now = { clock.now() }) }

    /** Saves a HelpRequest in Room, then WorkManager sends the Telegram message (retried when offline). */
    val helpRequester: HelpRequester by lazy {
        DefaultHelpRequester(helpRepository, WorkManagerHelpScheduler(context), clock)
    }

    /** M3: lessons and review sessions. One class implements LessonRepository and ReviewRepository. */
    val lessonRepository: RoomLessonRepository by lazy { RoomLessonRepository(database, context.filesDir, clock) }

    /** WorkManager sends the Telegram "cần duyệt" message for a new lesson (retried when offline). */
    val lessonNotifyScheduler: LessonNotifyScheduler by lazy { WorkManagerLessonScheduler(context) }

    /** M4: the finished check and review sessions of a child, for the streak. */
    val streakSource: StreakSource by lazy { RoomStreakSource(database) }

    /** A new ViewModel each time parent mode opens, so the PIN is asked every time. */
    fun parentViewModel() = ParentViewModel(
        pinStore = pinStore,
        helpRepository = helpRepository,
        checkRepository = checkRepository,
        parentData = parentData,
        ai = homeworkAi,
        lessonRepository = lessonRepository,
        lessonAi = homeworkAi,
        imagePrep = imagePrep,
        clock = clock,
    )

    fun addLessonViewModel(profileId: String) = AddLessonViewModel(
        profileId = profileId,
        repo = lessonRepository,
        ai = homeworkAi,
        imagePrep = imagePrep,
        notify = lessonNotifyScheduler,
        clock = clock,
    )

    fun reviewViewModel(profileId: String) = ReviewViewModel(
        profileId = profileId,
        repo = lessonRepository,
        ai = homeworkAi,
        help = helpRequester,
        clock = clock,
        streak = streakSource,
    )

    fun checkFlowViewModel(profileId: String) = CheckFlowViewModel(
        profileId = profileId,
        repo = checkRepository,
        ai = homeworkAi,
        imagePrep = imagePrep,
        help = helpRequester,
        clock = clock,
        streak = streakSource,
    )

    private val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    }

    val telegram: TelegramNotifier by lazy {
        TelegramNotifier(okHttp, BuildConfig.TELEGRAM_BOT_TOKEN, BuildConfig.TELEGRAM_CHAT_ID)
    }
}
