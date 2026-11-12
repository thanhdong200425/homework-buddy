package com.dong.homeworkbuddy.feature.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonAi
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.ImagePrep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * The logic of "Thêm bài hôm nay" (M3.1): photos of 1–4 book pages → Claude reads them → the lesson
 * goes to the parent (PENDING_REVIEW) and Telegram says "cần duyệt".
 *
 * - The DRAFT lesson is created when the screen opens, so every photo is saved at once.
 * - Actions run one at a time ([mutex]), and each action first checks the step.
 *   Why: a double tap must never save a page twice or start two AI calls.
 * - Questions that the lesson text does not support are dropped by [LessonGrounding] before saving.
 * - Unreadable pages are deleted and the child takes them again. After [AddLessonLimits.MAX_UNREADABLE]
 *   times the photos go to the parent without AI content, so the child is never stuck.
 * - Nothing throws out of this class. Errors become [AddLessonUiState.error] or [AddLessonStep.ReadFailed].
 */
class AddLessonViewModel(
    private val profileId: String,
    private val repo: LessonRepository,
    private val ai: LessonAi,
    private val imagePrep: ImagePrep,
    private val notify: LessonNotifyScheduler,
    private val clock: AppClock,
) : ViewModel(),
    AddLessonActions {
    private val _uiState = MutableStateFlow(AddLessonUiState())
    val uiState: StateFlow<AddLessonUiState> = _uiState.asStateFlow()

    private val mutex = Mutex()

    /** Actions that run now or wait for [mutex]. busy is true while it is above 0. */
    private val pending = AtomicInteger(0)

    /** How many reads of this lesson came back unreadable. */
    private var unreadableCount = 0

    /** The read that runs now, so [onCancel] can stop it. */
    private var readJob: Job? = null

    private val state: AddLessonUiState get() = _uiState.value

    init {
        act {
            val profile = repo.profile(profileId)
            if (profile == null) {
                // No draft for a profile that does not exist. Every later action then does nothing.
                setError(AppError.Unexpected("Profile not found"))
            } else {
                val draft = repo.createDraft(profileId, clock.now())
                _uiState.update { it.copy(profile = profile, lessonId = draft.id, step = AddLessonStep.Capture) }
            }
        }
    }

    // ---------- Photos ----------

    override fun onPage(file: File) = act {
        val step = state.step
        if (step != AddLessonStep.Capture && step !is AddLessonStep.Unreadable) return@act
        if (state.pages.size >= AddLessonLimits.MAX_PAGES) return@act
        val lessonId = state.lessonId ?: return@act
        when (val saved = repo.savePage(lessonId, file)) {
            // A new photo after Unreadable starts a new try: back to Capture.
            is AppResult.Ok -> _uiState.update {
                it.copy(pages = it.pages + saved.value, step = AddLessonStep.Capture, error = null)
            }

            is AppResult.Error -> setError(saved.error)
        }
    }

    override fun onRemovePage(index: Int) = act {
        if (state.step != AddLessonStep.Capture || index !in state.pages.indices) return@act
        val lessonId = state.lessonId ?: return@act
        repo.removePage(lessonId, index)
        _uiState.update { it.copy(pages = it.pages.filterIndexed { i, _ -> i != index }, error = null) }
    }

    override fun onPagesDone() = act {
        if (state.step == AddLessonStep.Capture && state.pages.isNotEmpty()) read()
    }

    // ---------- Reading ----------

    override fun onRetry() = act {
        if (state.step is AddLessonStep.ReadFailed) read()
    }

    override fun onSendWithoutReading() = act {
        if (state.step !is AddLessonStep.ReadFailed) return@act
        val lessonId = state.lessonId ?: return@act
        sendUnread(lessonId)
    }

    private suspend fun read() {
        readJob = currentCoroutineContext()[Job]
        try {
            readPages()
        } finally {
            readJob = null
        }
    }

    private suspend fun readPages() {
        setStep(AddLessonStep.Reading)
        val profile = state.profile
        val lessonId = state.lessonId
        if (profile == null || lessonId == null) {
            setStep(AddLessonStep.ReadFailed(AppError.Unexpected("No profile or lesson")))
            return
        }
        val images = when (val prepared = prepareAll(state.pages)) {
            is AppResult.Ok -> prepared.value
            is AppResult.Error -> return setStep(AddLessonStep.ReadFailed(prepared.error))
        }
        val extract = when (val result = ai.extractLesson(images, profile.grade)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return setStep(AddLessonStep.ReadFailed(result.error))
        }
        // No lesson text means nothing to review and nothing for the grader, so it counts as unreadable.
        if (extract.imageQuality == ImageQuality.UNREADABLE || extract.sourceText.isBlank()) {
            onUnreadable(lessonId)
            return
        }
        val grounded = LessonGrounding.ground(extract)
        // Save, schedule and show Sent together. Why: if the child leaves in the middle, the lesson must not
        // be PENDING_REVIEW without its Telegram message, and onCancel must see Sent.
        withContext(NonCancellable) {
            val saved = repo.saveExtraction(lessonId, grounded, clock.now())
            if (saved == null) {
                setStep(AddLessonStep.ReadFailed(AppError.Unexpected("The lesson was not saved")))
            } else {
                sent(saved, itemCount = grounded.items.size)
            }
        }
    }

    private suspend fun prepareAll(files: List<File>): AppResult<List<PreparedImage>> {
        val images = mutableListOf<PreparedImage>()
        for (file in files) {
            when (val result = imagePrep.prepare(file)) {
                is AppResult.Ok -> images += result.value
                is AppResult.Error -> return result
            }
        }
        return AppResult.Ok(images)
    }

    /** Deletes the pages so the child takes them again. The last time, the photos go to the parent instead. */
    private suspend fun onUnreadable(lessonId: String) {
        unreadableCount += 1
        if (unreadableCount >= AddLessonLimits.MAX_UNREADABLE) {
            // Keep the pages: the parent looks at these photos in parent mode.
            sendUnread(lessonId)
            return
        }
        repo.clearPages(lessonId)
        _uiState.update {
            it.copy(pages = emptyList(), step = AddLessonStep.Unreadable(unreadableCount), error = null)
        }
    }

    private suspend fun sendUnread(lessonId: String) = withContext(NonCancellable) {
        val saved = repo.submitUnread(lessonId, clock.now())
        if (saved == null) {
            setStep(AddLessonStep.ReadFailed(AppError.Unexpected("The lesson was not sent")))
        } else {
            sent(saved, itemCount = 0)
        }
    }

    private fun sent(lesson: Lesson, itemCount: Int) {
        try {
            notify.schedule(lesson.id)
        } catch (e: Exception) {
            // The lesson is saved and shows in parent mode. Only the Telegram message is missing.
        }
        setStep(AddLessonStep.Sent(lesson.title, itemCount, lesson.extracted))
    }

    // ---------- Leave ----------

    override fun onCancel() {
        // Stop a running read: the child left, so its result must not go to the parent.
        readJob?.cancel()
        // NonCancellable: the screen closes right after this call, and that cancels viewModelScope.
        // The delete must still run, or the photos stay until the 1-day cleanup at app start.
        viewModelScope.launch(NonCancellable) {
            mutex.withLock {
                val lessonId = state.lessonId ?: return@withLock
                if (state.step is AddLessonStep.Sent) return@withLock
                try {
                    repo.deleteDraft(lessonId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The cleanup at app start deletes old drafts, so nothing else to do here.
                }
                // No lesson any more: every later action does nothing.
                _uiState.update { it.copy(lessonId = null, pages = emptyList()) }
            }
        }
    }

    override fun onDismissError() {
        _uiState.update { it.copy(error = null) }
    }

    // ---------- Helpers ----------

    /**
     * Runs [block] in [viewModelScope], one action at a time.
     * - busy is true from the call until the last waiting action has ended (same as ParentViewModel).
     * - An exception becomes an error value. On Reading it becomes ReadFailed, so the screen never waits forever.
     */
    private fun act(block: suspend () -> Unit) {
        pending.incrementAndGet()
        updateBusy()
        viewModelScope.launch {
            try {
                mutex.withLock {
                    try {
                        block()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val error = AppError.Unexpected(e.message ?: e::class.java.simpleName)
                        _uiState.update {
                            if (it.step == AddLessonStep.Reading) {
                                it.copy(step = AddLessonStep.ReadFailed(error))
                            } else {
                                it.copy(error = error)
                            }
                        }
                    }
                }
            } finally {
                pending.decrementAndGet()
                updateBusy()
            }
        }
    }

    private fun updateBusy() = _uiState.update { it.copy(busy = pending.get() > 0) }

    private fun setStep(step: AddLessonStep) = _uiState.update { it.copy(step = step, error = null) }

    private fun setError(error: AppError) = _uiState.update { it.copy(error = error) }
}
