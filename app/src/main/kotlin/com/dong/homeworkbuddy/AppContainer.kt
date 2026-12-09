package com.dong.homeworkbuddy

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.dong.homeworkbuddy.core.ai.HomeworkAi
import com.dong.homeworkbuddy.core.ai.ImagePreparer
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.common.ErrorReporter
import com.dong.homeworkbuddy.core.common.map
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.RoomAiCallLogger
import com.dong.homeworkbuddy.core.remote.Backend
import com.dong.homeworkbuddy.core.remote.OkHttpBackend
import com.dong.homeworkbuddy.core.remote.PhotoUploads
import com.dong.homeworkbuddy.core.sync.Bootstrap
import com.dong.homeworkbuddy.core.sync.JpegSource
import com.dong.homeworkbuddy.core.sync.PinSink
import com.dong.homeworkbuddy.core.sync.PullApplier
import com.dong.homeworkbuddy.core.sync.RoomErrorReporter
import com.dong.homeworkbuddy.core.sync.RoomPhotoUploads
import com.dong.homeworkbuddy.core.sync.RoomSyncNotices
import com.dong.homeworkbuddy.core.sync.RoomSyncStore
import com.dong.homeworkbuddy.core.sync.SyncApi
import com.dong.homeworkbuddy.core.sync.SyncEngine
import com.dong.homeworkbuddy.core.sync.SyncScheduler
import com.dong.homeworkbuddy.core.sync.WorkManagerSyncQueue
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
import com.dong.homeworkbuddy.feature.look.LookViewModel
import com.dong.homeworkbuddy.feature.parent.ParentSync
import com.dong.homeworkbuddy.feature.parent.ParentViewModel
import com.dong.homeworkbuddy.feature.parent.PinStore
import com.dong.homeworkbuddy.feature.review.AddLessonViewModel
import com.dong.homeworkbuddy.feature.review.ReviewViewModel
import com.dong.homeworkbuddy.feature.review.RoomLessonRepository
import com.dong.homeworkbuddy.feature.reward.RewardRepository
import com.dong.homeworkbuddy.feature.reward.RewardsViewModel
import com.dong.homeworkbuddy.feature.reward.RoomRewardRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Holds the app's long-lived objects. Add each new dependency here, not in a global object. */
class AppContainer(private val context: Context) {
    val clock: AppClock = SystemAppClock()
    val json = Json { ignoreUnknownKeys = true }

    val database: AppDatabase by lazy { AppDatabase.build(context) }

    val aiLogger: RoomAiCallLogger by lazy { RoomAiCallLogger(database.aiCallLogDao()) }

    /** Background work that is not tied to a screen (sync loop, crash import). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The only HTTP path to our Cloudflare Worker (v2). The app never calls Claude or Telegram itself. */
    val backend: Backend by lazy {
        OkHttpBackend(OkHttpBackend.httpClient(), BuildConfig.SERVER_URL, BuildConfig.DEVICE_TOKEN)
    }

    val photoUploads: PhotoUploads by lazy { RoomPhotoUploads(database.photoUploadDao(), clock) }

    val errorReporter: ErrorReporter by lazy {
        RoomErrorReporter(database.appEventDao(), clock, BuildConfig.VERSION_NAME)
    }

    val homeworkAi: HomeworkAi by lazy { HomeworkAi(backend, photoUploads, aiLogger, errorReporter, clock) }

    // ---------- v2 sync ----------

    val syncApi: SyncApi by lazy { SyncApi(backend) }

    private val syncStore: RoomSyncStore by lazy { RoomSyncStore(database, json) }

    val pullApplier: PullApplier by lazy {
        PullApplier(
            syncStore,
            PinSink { salt, hash, iterations ->
                pinStore.setHash(salt, hash, iterations)
            },
            errorReporter,
        )
    }

    val syncEngine: SyncEngine by lazy {
        SyncEngine(
            store = syncStore,
            remote = syncApi,
            uploads = photoUploads,
            jpegs = JpegSource { file -> imagePrep.prepare(file).map { it.jpeg } },
            filesDir = context.filesDir,
            applier = pullApplier,
            reporter = errorReporter,
            appVersion = BuildConfig.VERSION_NAME,
        )
    }

    val syncScheduler: SyncScheduler by lazy {
        SyncScheduler(database.syncDao().outboxCountFlow(), WorkManagerSyncQueue(context), syncEngine, appScope)
    }

    val syncNotices: RoomSyncNotices by lazy { RoomSyncNotices(database.syncNoticeDao()) }

    val checkRepository: CheckRepository by lazy {
        // Bootstrap first: after a reinstall the server gives back the same profiles (no duplicate kids).
        RoomCheckRepository(database, context.filesDir, json, clock = clock, bootstrap = Bootstrap(syncApi, syncStore))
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

    /** Saves a HelpRequest in Room. The sync sends it to the server, and the server sends Telegram. */
    val helpRequester: HelpRequester by lazy { DefaultHelpRequester(helpRepository, clock) }

    /** M3: lessons and review sessions. One class implements LessonRepository and ReviewRepository. */
    val lessonRepository: RoomLessonRepository by lazy { RoomLessonRepository(database, context.filesDir, clock) }

    /** M4: the finished check and review sessions of a child, for the streak. */
    val streakSource: StreakSource by lazy { RoomStreakSource(database) }

    /** Streak rewards: the grants the server sent (pull and bootstrap). */
    val rewardRepository: RewardRepository by lazy { RoomRewardRepository(database) }

    /** A new ViewModel each time parent mode opens, so the PIN is asked every time. */
    fun parentViewModel() = ParentViewModel(
        pinStore = pinStore,
        helpRepository = helpRepository,
        checkRepository = checkRepository,
        parentData = parentData,
        lessonRepository = lessonRepository,
        lessonAi = homeworkAi,
        imagePrep = imagePrep,
        decisions = syncApi,
        changes = pullApplier,
        notices = syncNotices,
        sync = ParentSync { syncScheduler.syncNow() },
        clock = clock,
    )

    /** "Dùng" sends the reward.use decision first. The answer is applied like a pull. */
    fun rewardsViewModel(profileId: String) = RewardsViewModel(
        profileId = profileId,
        repo = rewardRepository,
        decisions = syncApi,
        changes = pullApplier,
    )

    /** "Xong!" sends the profile.look decision first (CONTRACT.md §20). The answer is applied like a pull. */
    fun lookViewModel(profileId: String) = LookViewModel(
        profileId = profileId,
        loadProfile = { lessonRepository.profile(it) },
        decisions = syncApi,
        changes = pullApplier,
    )

    fun addLessonViewModel(profileId: String) = AddLessonViewModel(
        profileId = profileId,
        repo = lessonRepository,
        ai = homeworkAi,
        imagePrep = imagePrep,
        clock = clock,
    )

    /** [subject]: only that subject ("Ôn Tiếng Anh", CONTRACT.md §19). Null = all subjects. */
    fun reviewViewModel(profileId: String, subject: Subject? = null) = ReviewViewModel(
        profileId = profileId,
        repo = lessonRepository,
        ai = homeworkAi,
        help = helpRequester,
        clock = clock,
        streak = streakSource,
        subject = subject,
    )

    fun checkFlowViewModel(profileId: String) = CheckFlowViewModel(
        profileId = profileId,
        repo = checkRepository,
        ai = homeworkAi,
        imagePrep = imagePrep,
        help = helpRequester,
        clock = clock,
        streak = streakSource,
        verifyParentPin = pinStore::verify,
    )
}
