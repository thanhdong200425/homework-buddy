package com.dong.homeworkbuddy.feature.parent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonAi
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.ChangeSink
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.core.sync.DecisionAnswer
import com.dong.homeworkbuddy.core.sync.DecisionItem
import com.dong.homeworkbuddy.core.sync.DecisionSender
import com.dong.homeworkbuddy.core.sync.SyncApi
import com.dong.homeworkbuddy.core.sync.SyncNoticeStore
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.check.ArithmeticChecker
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.CheckRepository
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.ImagePrep
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.MathVerdict
import com.dong.homeworkbuddy.feature.help.HelpRepository
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.help.ParentDataSource
import com.dong.homeworkbuddy.feature.help.subjectName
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Push and pull now. Parent mode calls it when it opens (SyncScheduler.syncNow in the app). */
fun interface ParentSync {
    suspend fun syncNow()
}

/**
 * The logic of parent mode (M2.3): PIN, open help requests, profiles, and the AI log.
 * M3: lessons that wait for approval (approve, reject, or let Claude read the pages again).
 * v2: decisions go to the server first ("first decision wins", server/CONTRACT.md §7 and §13).
 *
 * - Create a new ViewModel each time parent mode opens. It always starts on the PIN screen
 *   (SetPin or EnterPin): there is no "remember me". It also starts one sync ([sync]) in the background.
 * - Actions run one at a time ([mutex]). Each action first checks the current step, so a double tap
 *   or a late call does nothing. Why: a double tap must never send two decisions or start two AI calls.
 * - Every decision (Đúng, Sai, chấm lại, Đã xem, approve, reject, profile) is POSTed first ([decisions]).
 *   The tablet changes its data only from the answer, through [changes] (the same code as a pull).
 *   - No answer (network, server busy) → "Chưa gửi được…" and nothing changes. The decisionId is kept,
 *     so a retry is the same decision for the server (it may have arrived before the error).
 *   - ALREADY_DECIDED → the winning decision is applied, and a note says it was decided on the web.
 *   - help.regrade with applied = false → the server's message, the request stays open.
 * - The wrong-math warning of "Đúng" stays on the tablet: it is checked before anything is sent.
 * - Nothing throws out of this class. Errors become [ParentUiState.message].
 */
class ParentViewModel(
    private val pinStore: PinStore,
    private val helpRepository: HelpRepository,
    private val checkRepository: CheckRepository,
    private val parentData: ParentDataSource,
    private val lessonRepository: LessonRepository,
    private val lessonAi: LessonAi,
    private val imagePrep: ImagePrep,
    private val decisions: DecisionSender,
    private val changes: ChangeSink,
    private val notices: SyncNoticeStore,
    private val sync: ParentSync,
    private val clock: AppClock,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel(),
    ParentActions {
    private val _uiState = MutableStateFlow(ParentUiState())
    val uiState: StateFlow<ParentUiState> = _uiState.asStateFlow()

    private val mutex = Mutex()

    /** Actions that run now or wait for [mutex]. */
    private val pending = AtomicInteger(0)

    /**
     * Decision ids of decisions without an answer yet, by target. Only read and written inside [mutex].
     * Why by target and not by button: if "Đúng" reached the server but its answer was lost, a later "Sai"
     * with the same id gets the "Đúng" result back. A new id would show "đã xử lý trên web", which is wrong.
     */
    private val unanswered = mutableMapOf<String, String>()

    private val state: ParentUiState get() = _uiState.value

    init {
        act { setPinStep(if (pinStore.hasPin()) ParentStep.EnterPin else ParentStep.SetPin) }
        viewModelScope.launch {
            try {
                sync.syncNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offline or a database error: parent mode works with the data on the tablet.
            }
            act {
                when (state.step) {
                    // New data from the web (decisions, notes) shows without a tap.
                    ParentStep.Home -> loadHome()

                    // A PIN set on the web just arrived: ask for it instead of making a new one.
                    ParentStep.SetPin -> if (pinStore.hasPin()) setPinStep(ParentStep.EnterPin)

                    else -> Unit
                }
            }
        }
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
        decideHelp(requestId) { id -> Decision.HelpCorrect(id, requestId) }
    }

    override fun onConfirmMarkCorrect(requestId: String) = act {
        if (state.wrongMathWarning?.requestId != requestId) return@act
        _uiState.update { it.copy(wrongMathWarning = null) }
        shownQuestion(requestId) ?: return@act
        decideHelp(requestId) { id -> Decision.HelpCorrect(id, requestId) }
    }

    override fun onCancelMarkCorrect() = act {
        _uiState.update { it.copy(wrongMathWarning = null) }
    }

    override fun onMarkWrong(requestId: String, note: String) = act {
        shownQuestion(requestId) ?: return@act
        val text = note.trim().take(TEXT_MAX)
        decideHelp(requestId) { id -> Decision.HelpWrong(id, requestId, text) }
    }

    override fun onRegrade(requestId: String, answer: String) = act {
        shownQuestion(requestId) ?: return@act
        val typed = answer.trim().take(TEXT_MAX)
        if (typed.isEmpty()) return@act
        // The server grades it: code for calculations, AI for the rest (the same as on the web).
        decideHelp(requestId) { id -> Decision.HelpRegrade(id, requestId, typed) }
    }

    override fun onResolvePage(requestId: String, note: String) = act {
        val detail = shownDetail(requestId) ?: return@act
        // Only a request without a question. A question needs Đúng, Sai or a regrade, so the child sees a result.
        if (detail.question != null) return@act
        val text = note.trim().take(TEXT_MAX)
        decideHelp(requestId) { id -> Decision.HelpResolvePage(id, requestId, text) }
    }

    /** Sends a help decision, then applies the server's answer and goes back to Home. */
    private suspend fun decideHelp(requestId: String, build: (String) -> Decision) {
        when (val sent = send("help:$requestId", NOT_FOUND, build)) {
            is Sent.Answer -> {
                val change = sent.answer.change
                when {
                    // help.regrade: the AI still cannot grade. Nothing changed, the request stays open.
                    !sent.answer.applied -> setMessage(sent.answer.message?.takeIf { it.isNotBlank() } ?: CANNOT_GRADE)

                    change == null -> setMessage(ERROR)

                    else -> {
                        changes.apply(change)
                        openHome()
                    }
                }
            }

            is Sent.Won -> {
                changes.apply(sent.winner)
                notices.add(HELP_DONE_ON_WEB, clock.now())
                openHome()
            }

            is Sent.Failed -> setMessage(sent.message)
        }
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
                // profile.update has no "first wins" (the last one wins), so the key holds the values:
                // a retry with other values is a new decision.
                val key = "profile:${profile.id}:$nickname:${profile.grade}"
                when (
                    val sent =
                        send(key, NOT_FOUND) { id -> Decision.ProfileUpdate(id, profile.id, nickname, profile.grade) }
                ) {
                    is Sent.Answer -> {
                        sent.answer.change?.let { changes.apply(it) }
                        val profiles = checkRepository.profiles()
                        _uiState.update { it.copy(profiles = profiles, message = null) }
                    }

                    is Sent.Won -> {
                        changes.apply(sent.winner)
                        _uiState.update { it.copy(profiles = checkRepository.profiles()) }
                    }

                    is Sent.Failed -> setMessage(sent.message)
                }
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

    override fun onDismissNotice(noticeId: String) = act {
        notices.markSeen(noticeId)
        _uiState.update { state -> state.copy(notices = state.notices.filterNot { it.id == noticeId }) }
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
            when {
                kept.isEmpty() -> setMessage(LESSON_NEEDS_ITEM)

                // The server takes at most 30 items (server/src/shared/api.ts).
                kept.size > MAX_ITEMS -> setMessage(LESSON_TOO_MANY)

                else -> decideLesson(lessonId) { id ->
                    Decision.LessonApprove(id, lessonId, title.trim(), subject, kept.map { it.toDecisionItem() })
                }
            }
        }

    override fun onRejectLesson(lessonId: String) = act {
        if (state.step != ParentStep.LessonDetail(lessonId)) return@act
        decideLesson(lessonId) { id -> Decision.LessonReject(id, lessonId) }
    }

    /** Sends a lesson decision, then applies the server's answer (items with the server's ids) and goes Home. */
    private suspend fun decideLesson(lessonId: String, build: (String) -> Decision) {
        when (val sent = send("lesson:$lessonId", LESSON_NOT_FOUND, build)) {
            is Sent.Answer -> {
                sent.answer.change?.let { changes.apply(it) }
                openHome()
            }

            is Sent.Won -> {
                changes.apply(sent.winner)
                notices.add(LESSON_DONE_ON_WEB, clock.now())
                openHome()
            }

            is Sent.Failed -> setMessage(sent.message)
        }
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
     * The server reads the saved pages again (one AI call) and grounds the result. The items come with the
     * server's ids, and saveExtraction keeps them. Null when it fails: then nothing is saved, so the
     * parent's items stay. No item left also counts as a failure. Why: saving it would replace the parent's
     * draft items with an empty list.
     */
    private suspend fun reread(editor: LessonEditor): LessonEditor? {
        val lessonId = editor.lesson.id
        val images = prepareAll(editor.lesson.pages) ?: return null
        if (images.isEmpty()) return null
        val extract = when (val result = lessonAi.extractLesson(lessonId, images, editor.profile.grade)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return null
        }
        if (extract.imageQuality == ImageQuality.UNREADABLE || extract.sourceText.isBlank()) return null
        if (extract.items.isEmpty()) return null
        val saved = lessonRepository.saveExtraction(lessonId, extract, clock.now()) ?: return null
        val items = lessonRepository.draftItems(lessonId)
        return editor.copy(lesson = saved, items = items, version = editor.version + 1)
    }

    /** All pages as images for the server, or null when one page cannot be prepared. */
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

    // ---------- Decisions ----------

    private sealed interface Sent {
        /** The server answered 200. */
        data class Answer(val answer: DecisionAnswer) : Sent

        /** 409 ALREADY_DECIDED: another decision (from the web) was first. */
        data class Won(val winner: ChangeEntry) : Sent

        /** Nothing changed on the server, or we do not know: show [message]. */
        data class Failed(val message: String) : Sent
    }

    /**
     * POSTs the decision that [build] makes with the decisionId of [key].
     * - The id stays in [unanswered] until an answer comes, so a retry sends the same id.
     * - NOT_FOUND: the target may still be in the outbox (for example a help request from a minute ago).
     *   So push once ([sync]) and send again with the same id. Still NOT_FOUND → [notFound].
     */
    private suspend fun send(key: String, notFound: String, build: (String) -> Decision): Sent {
        val decision = build(unanswered.getOrPut(key, newId))
        var result = decisions.decide(decision)
        if (result.rejectedCode() == NOT_FOUND_CODE) {
            syncQuietly()
            result = decisions.decide(decision)
        }
        return when (result) {
            is AppResult.Ok -> {
                unanswered.remove(key)
                Sent.Answer(result.value)
            }

            is AppResult.Error -> when (val error = result.error) {
                // The server said no on purpose: the decision is finished, a new tap is a new decision.
                is AppError.Rejected -> {
                    unanswered.remove(key)
                    when (error.code) {
                        ALREADY_DECIDED -> SyncApi.winnerOf(error)?.let { Sent.Won(it) } ?: Sent.Failed(ERROR)
                        NOT_FOUND_CODE -> Sent.Failed(notFound)
                        else -> Sent.Failed(ERROR)
                    }
                }

                // No answer: the server may have it. Keep the id for the retry.
                else -> Sent.Failed(NOT_SENT)
            }
        }
    }

    private suspend fun syncQuietly() {
        try {
            sync.syncNow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The second send shows the error.
        }
    }

    private fun AppResult<*>.rejectedCode(): String? = ((this as? AppResult.Error)?.error as? AppError.Rejected)?.code

    // ---------- Helpers ----------

    /** Shows Home first, then loads it. Why: a load error must not keep the parent on the PIN screen. */
    private suspend fun openHome() {
        _uiState.update {
            it.copy(step = ParentStep.Home, pinMessage = null, detail = null, lessonEditor = null, message = null)
        }
        loadHome()
    }

    private suspend fun loadHome() {
        // Each part is shown as soon as it is loaded, in order of importance: notes, requests, lessons, stats.
        // Why: an error in a later part must not hide the parts before it.
        val unseen = notices.unseen()
        _uiState.update { it.copy(notices = unseen) }
        val profiles = checkRepository.profiles()
        val nicknames = profiles.associate { it.id to it.nickname }
        // REVIEW_EXPLAIN requests are answered on the web only (server/CONTRACT.md §16.1): not listed, not counted.
        val tabletRequests = helpRepository.open().filter { it.reason != HelpReason.REVIEW_EXPLAIN }
        val summaries = tabletRequests.map { request ->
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

        /** Server limits (server/src/shared/api.ts): a note or a regrade answer ≤ 500, an approval ≤ 30 items. */
        const val TEXT_MAX = 500
        const val MAX_ITEMS = 30

        const val ALREADY_DECIDED = "ALREADY_DECIDED"
        const val NOT_FOUND_CODE = "NOT_FOUND"

        const val PIN_FORMAT = "Mã PIN gồm 4–6 chữ số."
        const val PIN_MISMATCH = "Hai lần nhập không giống nhau."
        const val PIN_SAVE_FAILED = "Không lưu được mã PIN, anh/chị thử lại nhé."
        const val PIN_WRONG = "Sai mã PIN."

        const val CANNOT_GRADE = "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé."
        const val NOT_SENT = "Chưa gửi được, kiểm tra mạng rồi thử lại."
        const val LESSON_DONE_ON_WEB = "Bài này đã được xử lý trên web"
        const val HELP_DONE_ON_WEB = "Câu này đã được xử lý trên web"

        const val NICKNAME_RULE = "Biệt danh cần từ 1 đến 20 ký tự."
        const val GRADE_RULE = "Lớp phải từ 1 đến 5."
        const val NOT_FOUND = "Không tìm thấy yêu cầu này."
        const val LESSON_NOT_FOUND = "Không tìm thấy bài này."
        const val LESSON_NEEDS_ITEM = "Bài cần ít nhất 1 câu hỏi có đáp án."
        const val LESSON_TOO_MANY = "Bài có tối đa 30 câu hỏi."
        const val REREAD_FAILED = "AI chưa đọc lại được bài này. Anh/chị sửa câu hỏi bằng tay nhé."
        const val ERROR = "Có lỗi, anh/chị thử lại nhé."
    }
}

// This helper is a copy of the private one in CheckFlowViewModel.kt (that file is not ours to edit).
// Keep them the same. TODO: move it to one shared file in feature/check.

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

private fun ReviewItemDraft.trimmed(): ReviewItemDraft = copy(
    question = question.trim(),
    answer = answer.trim(),
    hint = hint.trim(),
    criteria = criteria.trim(),
    sourceQuote = sourceQuote.trim(),
)

/**
 * No id: ReviewItemDraft does not carry the server's draft item id, so the server makes new ids.
 * The tablet then stores the items with the ids from the answer.
 */
private fun ReviewItemDraft.toDecisionItem() = DecisionItem(
    question = question,
    answer = answer,
    hint = hint,
    criteria = criteria,
    sourceQuote = sourceQuote,
    origin = origin,
)
