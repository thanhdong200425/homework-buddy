package com.dong.homeworkbuddy.feature.parent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.ai.HomeworkAi
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonAi
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.ArithmeticChecker
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.CheckRepository
import com.dong.homeworkbuddy.feature.check.ImagePrep
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.MathHints
import com.dong.homeworkbuddy.feature.check.MathVerdict
import com.dong.homeworkbuddy.feature.check.Outcome
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.help.HelpRepository
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.help.ParentDataSource
import com.dong.homeworkbuddy.feature.help.subjectName
import com.dong.homeworkbuddy.feature.review.LessonGrounding
import com.dong.homeworkbuddy.feature.review.LessonRepository
import com.dong.homeworkbuddy.feature.review.LessonStatus
import com.dong.homeworkbuddy.feature.review.ReviewItemDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * The logic of parent mode (M2.3): PIN, open help requests, profiles, and the AI log.
 * M3: lessons that wait for approval (approve, reject, or let Claude read the pages again).
 *
 * - Create a new ViewModel each time parent mode opens. It always starts on the PIN screen
 *   (SetPin or EnterPin): there is no "remember me".
 * - Actions run one at a time ([mutex]). Each action first checks the current step, so a double tap
 *   or a late call does nothing. Why: a double tap must never resolve a request twice or start two AI calls.
 * - The question is saved before its request is RESOLVED. Why: if the app is killed in between, the
 *   request stays open and the parent sees it again. The other order could hide a question with no result.
 * - Nothing throws out of this class. Errors become [ParentUiState.message].
 */
class ParentViewModel(
    private val pinStore: PinStore,
    private val helpRepository: HelpRepository,
    private val checkRepository: CheckRepository,
    private val parentData: ParentDataSource,
    private val ai: HomeworkAi,
    private val lessonRepository: LessonRepository,
    private val lessonAi: LessonAi,
    private val imagePrep: ImagePrep,
    private val clock: AppClock,
) : ViewModel(),
    ParentActions {
    private val _uiState = MutableStateFlow(ParentUiState())
    val uiState: StateFlow<ParentUiState> = _uiState.asStateFlow()

    private val mutex = Mutex()

    /** Actions that run now or wait for [mutex]. */
    private val pending = AtomicInteger(0)

    private val state: ParentUiState get() = _uiState.value

    init {
        act { setPinStep(if (pinStore.hasPin()) ParentStep.EnterPin else ParentStep.SetPin) }
    }

    // ---------- PIN ----------

    override fun onSetPin(pin: String, confirm: String) = act {
        if (state.step != ParentStep.SetPin) return@act
        when {
            !PinHasher.isValidPin(pin) -> setPinMessage(PIN_FORMAT)

            pin != confirm -> setPinMessage(PIN_MISMATCH)

            // Only the first setup may set a PIN here. Never replace a PIN that exists.
            pinStore.hasPin() -> setPinStep(ParentStep.EnterPin)

            else -> when (pinStore.set(pin)) {
                is AppResult.Ok -> openHome()
                is AppResult.Error -> setPinMessage(PIN_SAVE_FAILED)
            }
        }
    }

    override fun onEnterPin(pin: String) = act {
        // From Locked too: after the lock time the parent tries again on the same screen.
        if (state.step != ParentStep.EnterPin && state.step !is ParentStep.Locked) return@act
        when (val check = pinStore.verify(pin)) {
            PinCheck.Ok -> openHome()
            PinCheck.Wrong -> _uiState.update { it.copy(step = ParentStep.EnterPin, pinMessage = PIN_WRONG) }
            is PinCheck.Locked -> setPinStep(ParentStep.Locked(check.until))
            PinCheck.NoPin -> setPinStep(ParentStep.SetPin)
        }
    }

    // ---------- Home and help requests ----------

    override fun onOpenHelp(requestId: String) = act {
        if (state.step != ParentStep.Home) return@act
        val detail = helpRepository.detail(requestId)
        if (detail == null) {
            setMessage(NOT_FOUND)
            loadHome()
            return@act
        }
        _uiState.update { it.copy(step = ParentStep.HelpDetail(requestId), detail = detail, message = null) }
    }

    override fun onMarkCorrect(requestId: String) = act {
        val question = shownQuestion(requestId) ?: return@act
        // A tap on "Đúng" for a wrong calculation would show the child ✅ for a wrong answer.
        // The code can check calculations exactly, so ask the parent first.
        val item = question.confirmedMath ?: question.math
        val verdict = ArithmeticChecker.check(item, question.type)
        if (verdict is MathVerdict.Incorrect) {
            _uiState.update {
                it.copy(wrongMathWarning = WrongMathWarning(requestId, mathLine(item, question.type), verdict.expected))
            }
            return@act
        }
        markCorrect(requestId, question)
    }

    override fun onConfirmMarkCorrect(requestId: String) = act {
        if (state.wrongMathWarning?.requestId != requestId) return@act
        _uiState.update { it.copy(wrongMathWarning = null) }
        val question = shownQuestion(requestId) ?: return@act
        markCorrect(requestId, question)
    }

    override fun onCancelMarkCorrect() = act {
        _uiState.update { it.copy(wrongMathWarning = null) }
    }

    private suspend fun markCorrect(requestId: String, question: CheckQuestion) {
        checkRepository.updateQuestion(
            question.copy(
                status = QuestionStatus.CORRECT,
                outcome = Outcome.BY_PARENT,
                hints = emptyList(),
                messageForKid = KID_CORRECT,
            ),
        )
        resolve(requestId, note = "")
    }

    override fun onMarkWrong(requestId: String, note: String) = act {
        val question = shownQuestion(requestId) ?: return@act
        val text = note.trim()
        checkRepository.updateQuestion(
            question.copy(
                status = QuestionStatus.INCORRECT,
                outcome = null,
                messageForKid = text.ifEmpty { KID_WRONG },
            ),
        )
        resolve(requestId, text)
    }

    override fun onRegrade(requestId: String, answer: String) = act {
        val question = shownQuestion(requestId) ?: return@act
        val grade = state.detail?.profile?.grade ?: return@act
        val typed = answer.trim()
        if (typed.isEmpty()) return@act
        val regraded = regrade(question, grade, typed)
        if (regraded == null) {
            setMessage(CANNOT_GRADE)
            return@act
        }
        checkRepository.updateQuestion(regraded)
        resolve(requestId, REGRADE_NOTE)
    }

    override fun onResolvePage(requestId: String, note: String) = act {
        val detail = shownDetail(requestId) ?: return@act
        // Only a request without a question. A question needs Đúng, Sai or a regrade, so the child sees a result.
        if (detail.question != null) return@act
        resolve(requestId, note.trim())
    }

    /**
     * [question] graded again with [typed] as the answer. Null when it still cannot be graded.
     * Math types: [typed] goes into the blank and the code grades it. AI only grades what the code cannot.
     * readFixedByKid stays as it was: the child did not fix this text, the parent did.
     */
    private suspend fun regrade(question: CheckQuestion, grade: Int, typed: String): CheckQuestion? {
        val item = if (question.type in MATH_TYPES) {
            withAnswer(question.confirmedMath ?: question.math, question.type, typed)
        } else {
            null
        }
        val answer = item?.let { mathLine(it, question.type) } ?: typed
        if (item != null) {
            when (ArithmeticChecker.check(item, question.type)) {
                MathVerdict.Correct -> return question.graded(
                    answer = answer,
                    math = item,
                    correct = true,
                    message = KID_CORRECT,
                    hints = emptyList(),
                )

                is MathVerdict.Incorrect -> return question.graded(
                    answer = answer,
                    math = item,
                    correct = false,
                    message = KID_WRONG,
                    hints = MathHints.hintsFor(item, question.type),
                )

                MathVerdict.CannotParse -> Unit // AI grades it below
            }
        }
        val result = when (
            val graded = ai.grade(grade, question.type, question.taskText, question.passageText, answer)
        ) {
            is AppResult.Ok -> graded.value
            is AppResult.Error -> return null
        }
        return when (result.verdict) {
            Verdict.CORRECT -> question.graded(
                answer = answer,
                math = item,
                correct = true,
                message = result.messageForKid.ifBlank { KID_CORRECT },
                hints = emptyList(),
            )

            Verdict.INCORRECT -> question.graded(
                answer = answer,
                math = item,
                correct = false,
                message = result.messageForKid.ifBlank { KID_WRONG },
                hints = result.hints.ifEmpty { question.hints },
            )

            Verdict.CANNOT_GRADE -> null
        }
    }

    private fun CheckQuestion.graded(
        answer: String,
        math: MathItem?,
        correct: Boolean,
        message: String,
        hints: List<String>,
    ): CheckQuestion = copy(
        confirmedAnswer = answer,
        confirmedMath = math ?: confirmedMath,
        status = if (correct) QuestionStatus.CORRECT else QuestionStatus.INCORRECT,
        outcome = if (correct) Outcome.BY_PARENT else null,
        hints = if (correct) emptyList() else hints,
        messageForKid = message,
    )

    /** Marks the request RESOLVED and goes back to Home with fresh data. */
    private suspend fun resolve(requestId: String, note: String) {
        helpRepository.resolve(requestId, note, clock.now())
        openHome()
    }

    // ---------- Profiles and AI log ----------

    override fun onOpenProfiles() = act {
        if (state.step != ParentStep.Home) return@act
        val profiles = checkRepository.profiles()
        _uiState.update { it.copy(step = ParentStep.Profiles, profiles = profiles, message = null) }
    }

    override fun onSaveProfile(profile: KidProfile) = act {
        if (state.step != ParentStep.Profiles) return@act
        val nickname = profile.nickname.trim()
        when {
            nickname.length !in NICKNAME_LENGTH -> setMessage(NICKNAME_RULE)

            profile.grade !in GRADES -> setMessage(GRADE_RULE)

            else -> {
                checkRepository.updateProfile(profile.copy(nickname = nickname))
                val profiles = checkRepository.profiles()
                _uiState.update { it.copy(profiles = profiles, message = null) }
            }
        }
    }

    override fun onOpenAiLog() = act {
        if (state.step != ParentStep.Home) return@act
        val log = parentData.latestAiCalls(AI_LOG_LIMIT)
        _uiState.update { it.copy(step = ParentStep.AiLog, aiLog = log, message = null) }
    }

    override fun onBack() = act {
        when (state.step) {
            is ParentStep.HelpDetail, ParentStep.Profiles, ParentStep.AiLog, is ParentStep.LessonDetail -> openHome()

            // Home: the caller closes parent mode. PIN steps: nothing to go back to.
            else -> Unit
        }
    }

    override fun onDismissMessage() {
        _uiState.update { it.copy(message = null) }
    }

    // ---------- M3: lessons ----------

    override fun onOpenLesson(lessonId: String) = act {
        if (state.step != ParentStep.Home) return@act
        val lesson = lessonRepository.lesson(lessonId)?.takeIf { it.status == LessonStatus.PENDING_REVIEW }
        val profile = lesson?.let { lessonRepository.profile(it.profileId) }
        if (lesson == null || profile == null) {
            // Approved or rejected meanwhile, or deleted: show the fresh list.
            loadHome()
            setMessage(LESSON_NOT_FOUND)
            return@act
        }
        val items = lessonRepository.draftItems(lessonId)
        _uiState.update {
            it.copy(
                step = ParentStep.LessonDetail(lessonId),
                lessonEditor = LessonEditor(lesson, profile, items, version = 0),
                message = null,
            )
        }
    }

    override fun onApproveLesson(lessonId: String, title: String, subject: Subject, items: List<ReviewItemDraft>) =
        act {
            if (state.step != ParentStep.LessonDetail(lessonId)) return@act
            val kept = items.map { it.trimmed() }.filter { it.question.isNotEmpty() && it.answer.isNotEmpty() }
            if (kept.isEmpty()) {
                setMessage(LESSON_NEEDS_ITEM)
                return@act
            }
            val approved = lessonRepository.approve(lessonId, title.trim(), subject, kept, clock.now())
            openHome()
            // False: the lesson is not PENDING_REVIEW any more (for example approved on another screen).
            if (!approved) setMessage(LESSON_NOT_SAVED)
        }

    override fun onRejectLesson(lessonId: String) = act {
        if (state.step != ParentStep.LessonDetail(lessonId)) return@act
        lessonRepository.reject(lessonId, clock.now())
        openHome()
    }

    override fun onRereadLesson(lessonId: String) = act {
        if (state.step != ParentStep.LessonDetail(lessonId)) return@act
        val editor = state.lessonEditor?.takeIf { it.lesson.id == lessonId } ?: return@act
        val updated = reread(editor)
        if (updated == null) {
            setMessage(REREAD_FAILED)
            return@act
        }
        _uiState.update { it.copy(lessonEditor = updated, message = null) }
    }

    /**
     * Claude reads the saved pages again (one AI call), then the result is grounded and saved.
     * Null when it fails. Then nothing is saved, so the parent's items stay.
     * No item left after grounding also counts as a failure. Why: saving it would replace the parent's
     * draft items with an empty list.
     */
    private suspend fun reread(editor: LessonEditor): LessonEditor? {
        val lessonId = editor.lesson.id
        val images = prepareAll(editor.lesson.pages) ?: return null
        if (images.isEmpty()) return null
        val extract = when (val result = lessonAi.extractLesson(images, editor.profile.grade)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return null
        }
        if (extract.imageQuality == ImageQuality.UNREADABLE || extract.sourceText.isBlank()) return null
        val grounded = LessonGrounding.ground(extract)
        if (grounded.items.isEmpty()) return null
        val saved = lessonRepository.saveExtraction(lessonId, grounded, clock.now()) ?: return null
        val items = lessonRepository.draftItems(lessonId)
        return editor.copy(lesson = saved, items = items, version = editor.version + 1)
    }

    /** All pages as images for Claude, or null when one page cannot be prepared. */
    private suspend fun prepareAll(files: List<File>): List<PreparedImage>? {
        val images = mutableListOf<PreparedImage>()
        for (file in files) {
            when (val result = imagePrep.prepare(file)) {
                is AppResult.Ok -> images += result.value
                is AppResult.Error -> return null
            }
        }
        return images
    }

    // ---------- Helpers ----------

    /** Shows Home first, then loads it. Why: a load error must not keep the parent on the PIN screen. */
    private suspend fun openHome() {
        _uiState.update {
            it.copy(step = ParentStep.Home, pinMessage = null, detail = null, lessonEditor = null, message = null)
        }
        loadHome()
    }

    private suspend fun loadHome() {
        val profiles = checkRepository.profiles()
        val nicknames = profiles.associate { it.id to it.nickname }
        val summaries = helpRepository.open().map { request ->
            val detail = helpRepository.detail(request.id)
            val question = detail?.question
            HelpRequestSummary(
                id = request.id,
                nickname = detail?.profile?.nickname ?: nicknames[request.profileId].orEmpty(),
                reason = request.reason,
                label = question?.label,
                subject = question?.let { subjectName(it.type) },
                createdAt = request.createdAt,
            )
        }
        // Each part is shown as soon as it is loaded, in order of importance: requests, lessons, stats.
        // Why: an error in a later part must not hide the parts before it.
        _uiState.update { it.copy(openRequests = summaries, profiles = profiles) }
        val lessons = lessonRepository.pendingReview()
        _uiState.update { it.copy(pendingLessons = lessons) }
        val stats = parentData.stats(clock.now())
        _uiState.update { it.copy(stats = stats) }
    }

    /** The detail on the screen, when the screen shows [requestId]. */
    private fun shownDetail(requestId: String): HelpRequestDetail? {
        if (state.step != ParentStep.HelpDetail(requestId)) return null
        return state.detail?.takeIf { it.request.id == requestId }
    }

    /** The question of the detail on the screen. Null for a page-level request. */
    private fun shownQuestion(requestId: String): CheckQuestion? = shownDetail(requestId)?.question

    private fun setPinStep(step: ParentStep) = _uiState.update { it.copy(step = step, pinMessage = null) }

    private fun setPinMessage(text: String) = _uiState.update { it.copy(pinMessage = text) }

    private fun setMessage(text: String) = _uiState.update { it.copy(message = text) }

    /**
     * Runs [block] in [viewModelScope], one action at a time.
     * - busy is true from the call until the last waiting action has ended ([pending] > 0).
     *   Why: busy turns false only after the mutex is free, so the screen never enables a button while
     *   an action still holds the lock. CheckFlowViewModel sets busy inside the lock instead.
     * - An exception becomes [ParentUiState.message]. On Loading the PIN screen opens (fail closed, never Home).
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
                        _uiState.update {
                            val step = if (it.step == ParentStep.Loading) ParentStep.EnterPin else it.step
                            it.copy(step = step, message = ERROR)
                        }
                    }
                }
            } finally {
                pending.decrementAndGet()
                updateBusy()
            }
        }
    }

    // Reads the counter inside update(): if two coroutines race here, the last write still has the right value.
    private fun updateBusy() = _uiState.update { it.copy(busy = pending.get() > 0) }

    private companion object {
        const val AI_LOG_LIMIT = 50
        val NICKNAME_LENGTH = 1..20
        val GRADES = 1..5
        val MATH_TYPES = setOf(QuestionType.ARITHMETIC, QuestionType.FILL_BLANK, QuestionType.COMPARE)

        const val PIN_FORMAT = "Mã PIN gồm 4–6 chữ số."
        const val PIN_MISMATCH = "Hai lần nhập không giống nhau."
        const val PIN_SAVE_FAILED = "Không lưu được mã PIN, anh/chị thử lại nhé."
        const val PIN_WRONG = "Sai mã PIN."

        const val KID_CORRECT = "Anh/chị đã xem: em làm đúng rồi!"
        const val KID_WRONG = "Anh/chị đã xem: câu này chưa đúng."
        const val REGRADE_NOTE = "Anh/chị đã sửa chữ app đọc."
        const val CANNOT_GRADE = "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé."

        const val NICKNAME_RULE = "Biệt danh cần từ 1 đến 20 ký tự."
        const val GRADE_RULE = "Lớp phải từ 1 đến 5."
        const val NOT_FOUND = "Không tìm thấy yêu cầu này."
        const val LESSON_NOT_FOUND = "Không tìm thấy bài này."
        const val LESSON_NEEDS_ITEM = "Bài cần ít nhất 1 câu hỏi có đáp án."
        const val LESSON_NOT_SAVED = "Không lưu được bài này, anh/chị mở lại nhé."
        const val REREAD_FAILED = "AI chưa đọc lại được bài này. Anh/chị sửa câu hỏi bằng tay nhé."
        const val ERROR = "Có lỗi, anh/chị thử lại nhé."
    }
}

// The two helpers below are copies of the private ones in CheckFlowViewModel.kt (that file is not ours to edit).
// Keep them the same. TODO: move both to one shared file in feature/check.

/** One readable line: "27 + 18 = 45", or "45 > 38" for COMPARE. */
private fun mathLine(item: MathItem, type: QuestionType): String {
    val left = item.left.trim()
    val op = item.op.trim()
    val right = item.right.trim()
    return if (type == QuestionType.COMPARE || item.blank == MathBlank.OP) {
        "$left $op $right"
    } else {
        "$left $op $right = ${item.result.trim()}"
    }
}

/** [item] with [answer] in the part the child writes. Null when that part is not known. */
private fun withAnswer(item: MathItem, type: QuestionType, answer: String): MathItem? {
    val blank = when {
        item.blank != MathBlank.NONE -> item.blank
        type == QuestionType.COMPARE -> MathBlank.OP
        type == QuestionType.ARITHMETIC -> MathBlank.RESULT
        else -> return null
    }
    return when (blank) {
        MathBlank.LEFT -> item.copy(left = answer, blank = blank)
        MathBlank.OP -> item.copy(op = answer, blank = blank)
        MathBlank.RIGHT -> item.copy(right = answer, blank = blank)
        MathBlank.RESULT -> item.copy(result = answer, blank = blank)
        MathBlank.NONE -> null
    }
}

private fun ReviewItemDraft.trimmed(): ReviewItemDraft = copy(
    question = question.trim(),
    answer = answer.trim(),
    hint = hint.trim(),
    criteria = criteria.trim(),
    sourceQuote = sourceQuote.trim(),
)
