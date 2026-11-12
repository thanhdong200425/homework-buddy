package com.dong.homeworkbuddy

import android.app.Application
import android.util.Log
import androidx.work.Configuration
import com.dong.homeworkbuddy.core.common.CrashFileHandler
import com.dong.homeworkbuddy.core.common.CrashFiles
import com.dong.homeworkbuddy.core.common.importCrashFiles
import com.dong.homeworkbuddy.core.work.AppWorkerFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class HomeworkBuddyApp :
    Application(),
    Configuration.Provider {
    /** Manual dependency injection, like lexio-compose. Created once per process. */
    val container: AppContainer by lazy { AppContainer(this) }

    /**
     * WorkManager reads this the first time the app uses it. The manifest removes its default initializer,
     * so our factory can give SyncWorker its dependencies.
     * The lambda creates the database and the HTTP client only when a worker really runs.
     */
    override val workManagerConfiguration: Configuration by lazy {
        Configuration.Builder()
            .setWorkerFactory(AppWorkerFactory(syncRunner = { container.syncEngine }))
            .build()
    }

    /** Short background jobs that start with the app. Not tied to a screen. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        installCrashFiles()
        cleanOldCaptures()
        deleteOldDraftLessons()
        // v2: watch the outbox (push about 2 s after a change) and run the 15-min periodic sync.
        container.syncScheduler.start()
    }

    /**
     * A crash writes a small file (class name and time only). At the next start the files become
     * app_events rows, which the sync sends to the dashboard.
     */
    private fun installCrashFiles() {
        val crashDir = CrashFiles.dir(filesDir)
        CrashFileHandler.install(crashDir)
        appScope.launch {
            try {
                importCrashFiles(crashDir, container.errorReporter)
            } catch (e: Exception) {
                Log.w(TAG, "Crash import failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * A DRAFT lesson older than one day means the child left "Thêm bài" in the middle (or the app was killed).
     * Delete it with its photos. Runs off the main thread, and an error only skips the cleanup until next start.
     */
    private fun deleteOldDraftLessons() {
        appScope.launch {
            try {
                val before = container.clock.now().minus(Duration.ofDays(1))
                container.lessonRepository.deleteDraftsBefore(before)
            } catch (e: Exception) {
                // Only the class name: the message could contain data we do not want in logcat.
                Log.w(TAG, "Draft cleanup failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * The camera writes to cacheDir/capture, then the repository copies each photo into filesDir.
     * The cache copies are not needed after that, so delete the ones older than one day.
     */
    private fun cleanOldCaptures() {
        thread(name = "clean-captures", isDaemon = true) {
            val limit = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
            File(cacheDir, "capture").listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
        }
    }

    private companion object {
        const val TAG = "HomeworkBuddyApp"
    }
}
