package com.dong.homeworkbuddy.feature.check

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.ai.HomeworkAi
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.character.StreakSource
import com.dong.homeworkbuddy.feature.character.Streaks
import com.dong.homeworkbuddy.feature.parent.PinCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The logic of the "check homework" flow (M1): photos → read → confirm every question → grade →
 * results → fix.
 *
 * - Actions run one at a time, in the order the screens call them ([mutex]).
 *   Each action first checks the current step, so a double tap or a late call does nothing.
 *   Why: a double tap must never start two AI calls or confirm the next question by mistake.
 * - Every question change is saved with [CheckRepository.updateQuestion] before [uiState] shows it,
 *   so a killed app keeps the data.
 * - Nothing throws out of this class. Errors become [CheckUiState.error] or [CheckStep.ReadFailed].
 */
class CheckFlowViewModel(
    private val profileId: String,
    private val repo: CheckRepository,
    private val ai: HomeworkAi,
    private val imagePrep: ImagePrep,
    private val help: HelpRequester,
    private val clock: AppClock,
    private val streak: StreakSource,
    /** Checks the parent PIN (PinStore.verify). "App đọc sai bài em" needs it. */
    private val verifyParentPin: suspend (String) -> PinCheck,
) : ViewModel(),
    CheckActions {
    private val _uiState = MutableStateFlow(CheckUiState())
    val uiState: StateFlow<CheckUiState> = _uiState.asStateFlow()

    private val _events = Channel<CheckEvent>(Channel.BUFFERED)
    val events: Flow<CheckEvent> = _events.receiveAsFlow()

    private val mutex = Mutex()

    /** How many reads of this session came back unreadable. */
    private var unreadableCount = 0

    /** Help requests already sent in this session. The parent gets each one only once. */
    private val sentHelp = mutableSetOf<String>()

    /** The INCORRECT question the child is fixing now (from [onOpenFix]), or null. */
    private var fixId: String? = null

    /** The question before a retake from Fix. Saved again if the child leaves the fix half done. */
    private var fixSnapshot: CheckQuestion? = null

    /**
     * True when the current retake started on Confirm: the app read the answer wrong.
     * False when it started on Fix: the child changed the answer, so the read was not wrong.
     */
    private var retakeFixesRead = false

    /**
     * The question a parent opened again with "App đọc sai bài em" ([onReopenRead]), until it is graded.
     * Its next grading counts as a first grading (FIRST_TRY when right), not as a fix.
     */
    private var regradeAsNewId: String? = null

    /** The question whose camera was opened from Recheck ("Đọc sai, chụp lại"), until its new photo is read. */
    private var recheckId: String? = null

    /** The questions still to show on Recheck after the first grading, in order. */
    private val recheckQueue = ArrayDeque<String>()

    /** True once [recheckQueue] was filled for the current read. A new read sets it back to false. */
    private var recheckBuilt = false

    /** How many questions the current read puts on Recheck. */
    private var recheckTotal = 0

    /** The Recheck step shown last. The camera from Recheck goes back to it. */
    private var lastRecheck: CheckStep.Recheck? = null

    private val state: CheckUiState get() = _uiState.value

    init {
        act {
            val profile = repo.profile(profileId)
            if (profile == null) {
                // No session for a profile that does not exist. Every later action then does nothing.
                setError(AppError.Unexpected("Profile not found"))
            } else {
                val session = repo.startSession(profileId)
                _uiState.update { it.copy(profile = profile, sessionId = session.id, step = CheckStep.CaptureTask) }
            }
        }
    }

    // ---------- Photos ----------

    override fun onTaskPhoto(file: File) = act {
        if (state.step != CheckStep.CaptureTask) return@act
        clearError()
        val saved = savePhoto(PhotoKind.TASK, file) ?: return@act
        _uiState.update { it.copy(taskPhotos = it.taskPhotos + saved) }
    }

    override fun onAnswerPhoto(file: File) = act {
        if (!state.step.collectsAnswers()) return@act
        clearError()
        val saved = savePhoto(PhotoKind.ANSWER, file) ?: return@act
        _uiState.update { it.copy(answerPhotos = it.answerPhotos + saved) }
    }

    override fun onRemovePhoto(kind: PhotoKind, index: Int) = act {
        // The list changes only. The saved file may stay in filesDir.
        val step = state.step
        when {
            kind == PhotoKind.TASK && step == CheckStep.CaptureTask ->
                _uiState.update { it.copy(taskPhotos = it.taskPhotos.withoutIndex(index), error = null) }

            kind == PhotoKind.ANSWER && step.collectsAnswers() ->
                _uiState.update { it.copy(answerPhotos = it.answerPhotos.withoutIndex(index), error = null) }

            else -> Unit
        }
    }

    override fun onTaskDone() = act {
        if (state.step == CheckStep.CaptureTask) setStep(CheckStep.CaptureAnswer)
    }

    override fun onAnswerDone() = act {
        if (state.step.collectsAnswers() && state.answerPhotos.isNotEmpty()) read()
    }

    // ---------- Reading ----------

    override fun onRetryRead() = act {
        if (state.step is CheckStep.ReadFailed) read()
    }

    private suspend fun read() {
        setStep(CheckStep.Reading)
        val profile = state.profile
        val sessionId = state.sessionId
        if (profile == null || sessionId == null) {
            setStep(CheckStep.ReadFailed(AppError.Unexpected("No profile or session")))
            return
        }
        val taskImages = when (val result = prepareAll(state.taskPhotos)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return setStep(CheckStep.ReadFailed(result.error))
        }
        val answerImages = when (val result = prepareAll(state.answerPhotos)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return setStep(CheckStep.ReadFailed(result.error))
        }
        val read = when (val result = ai.read(taskImages, answerImages, grade = profile.grade)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return setStep(CheckStep.ReadFailed(result.error))
        }
        if (read.imageQuality == ImageQuality.UNREADABLE || read.questions.isEmpty()) {
            onUnreadable()
            return
        }
        showReadQuestions(sessionId, read)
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

    /** Asks for new answer photos. The task photos stay. After the 2nd time, an adult is asked to help. */
    private suspend fun onUnreadable() {
        unreadableCount += 1
        _uiState.update {
            it.copy(answerPhotos = emptyList(), step = CheckStep.Unreadable(unreadableCount), error = null)
        }
        if (unreadableCount == UNREADABLE_HELP_AFTER) askHelp(questionId = null, reason = HelpReason.UNREADABLE)
    }

    /**
     * Grades every question at once, without asking the child to confirm each one (decided 2026-12-15).
     * After grading, only wrong or unsure questions come back on Recheck.
     */
    private suspend fun showReadQuestions(sessionId: String, read: ReadResult) {
        val questions = repo.saveReadResult(sessionId, read).sortedBy { it.index }
        if (questions.isEmpty()) {
            setStep(CheckStep.ReadFailed(AppError.Unexpected("No question was saved")))
            return
        }
        recheckQueue.clear()
        recheckBuilt = false
        _uiState.update { it.copy(questions = questions, error = null) }
        for (question in questions) save(question.autoConfirmed())
        setStep(CheckStep.Grading)
        gradeAll()
    }

    // ---------- Confirm ----------

    override fun onConfirmCorrect(questionId: String) = act {
        val question = questionOn(CheckStep.Confirm(questionId)) ?: return@act
        save(
            question.copy(
                // A reopened question keeps what was confirmed before. On the first pass both are null.
                confirmedAnswer = question.confirmedAnswer ?: question.readAnswer,
                confirmedMath = if (question.type.isMath()) question.confirmedMath ?: question.math else null,
                status = QuestionStatus.CONFIRMED,
            ),
        )
        afterConfirm(questionId)
    }

    override fun onConfirmEditMath(questionId: String, math: MathItem) = act {
        val question = questionOn(CheckStep.Confirm(questionId)) ?: return@act
        if (!question.type.isMath()) return@act
        save(
            question.copy(
                confirmedAnswer = mathLine(math, question.type),
                confirmedMath = math,
                readFixedByKid = true,
                status = QuestionStatus.CONFIRMED,
            ),
        )
        afterConfirm(questionId)
    }

    /** First pass: the next question, or grading after the last one. A fix: grade this question at once. */
    private suspend fun afterConfirm(questionId: String) {
        if (questionId == fixId) {
            setStep(CheckStep.Grading)
            gradeAll()
        } else {
            nextConfirmOrGrade()
        }
    }

    private suspend fun nextConfirmOrGrade() {
        val next = state.questions.firstOrNull { it.status == QuestionStatus.READ }
        if (next != null) {
            setStep(CheckStep.Confirm(next.id))
        } else {
            setStep(CheckStep.Grading)
            gradeAll()
        }
    }

    // ---------- Recheck ----------

    override fun onRecheckOk(questionId: String) = act {
        if (!onRecheck(questionId)) return@act
        nextRecheckOrResults()
    }

    /** The next question to recheck, or Results when none is left. The list is made once per read. */
    private fun nextRecheckOrResults() {
        if (!recheckBuilt) {
            recheckQueue.clear()
            recheckQueue.addAll(state.questions.filter(::needsRecheck).sortedBy { it.index }.map { it.id })
            recheckTotal = recheckQueue.size
            recheckBuilt = true
        }
        val next = recheckQueue.removeFirstOrNull()
        if (next == null) {
            lastRecheck = null
            setStep(CheckStep.Results)
            return
        }
        val step = CheckStep.Recheck(next, position = recheckTotal - recheckQueue.size, total = recheckTotal)
        lastRecheck = step
        setStep(step)
    }

    private fun onRecheck(questionId: String): Boolean = (state.step as? CheckStep.Recheck)?.questionId == questionId

    // ---------- Retake one question ----------

    override fun onRetake(questionId: String) = act {
        val question = question(questionId) ?: return@act
        val step = state.step
        when {
            step == CheckStep.Confirm(questionId) -> retakeFixesRead = true

            onRecheck(questionId) -> {
                retakeFixesRead = true
                recheckId = questionId
            }

            step == CheckStep.Fix(questionId) -> {
                if (question.status != QuestionStatus.INCORRECT) return@act
                retakeFixesRead = false
                fixId = questionId
                fixSnapshot = question
            }

            else -> return@act
        }
        setStep(CheckStep.RetakeOne(questionId))
    }

    override fun onRetakePhoto(questionId: String, file: File) = act {
        val question = questionOn(CheckStep.RetakeOne(questionId)) ?: return@act
        clearError()
        val grade = state.profile?.grade ?: return@act setError(AppError.Unexpected("No profile"))
        val saved = savePhoto(PhotoKind.FIX, file) ?: return@act
        _uiState.update { it.copy(fixPhotos = it.fixPhotos + (questionId to saved)) }
        val image = when (val result = imagePrep.prepare(saved)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return@act setError(result.error)
        }
        val read = when (
            val result = ai.readSingle(image, question.label, question.type, question.taskText, grade)
        ) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> return@act setError(result.error)
        }
        val reread = read.questions.firstOrNull()
        if (read.imageQuality == ImageQuality.UNREADABLE || reread == null) {
            // AppError has no "unreadable" case. The screen shows a general error and the child can try again.
            return@act setError(AppError.BadResponse("The retake photo could not be read"))
        }
        if (recheckId == questionId) {
            // From Recheck: the app read it wrong. Grade the new read at once, as a first grading.
            recheckId = null
            val newRead = reread.answerLines.joinToString("\n")
            save(
                question.copy(
                    readAnswer = newRead,
                    math = reread.math,
                    unsure = reread.unsure,
                    confirmedAnswer = newRead,
                    confirmedMath = if (question.type.isMath()) reread.math else null,
                    readFixedByKid = true,
                    status = QuestionStatus.CONFIRMED,
                    outcome = null,
                    hints = emptyList(),
                    helpLevel = 0,
                    messageForKid = "",
                ),
            )
            setStep(CheckStep.Grading)
            gradeAll()
            return@act
        }
        save(
            question.copy(
                readAnswer = reread.answerLines.joinToString("\n"),
                math = reread.math,
                unsure = reread.unsure,
                confirmedAnswer = null,
                confirmedMath = null,
                readFixedByKid = question.readFixedByKid || retakeFixesRead,
                status = QuestionStatus.READ,
            ),
        )
        setStep(CheckStep.Confirm(questionId))
    }

    // ---------- Help ----------

    override fun onCancelRetake(questionId: String) {
        // The same as "Quay lại" on the camera: back to Confirm (first pass) or to Results (a fix).
        if (state.step == CheckStep.RetakeOne(questionId)) onBackToResults()
    }

    override fun onDismissError() = act { clearError() }

    override fun onCallParent(questionId: String?) = act {
        if (questionId == null && state.step == CheckStep.Grading && state.error != null) {
            // Grading keeps failing (for example no internet). The child should not be stuck:
            // every question not graded yet goes to the parent, and the child sees the results so far.
            for (question in state.questions.filter { it.status == QuestionStatus.CONFIRMED }) {
                save(question.copy(status = QuestionStatus.NEEDS_HELP, outcome = null, hints = emptyList()))
            }
            askHelp(questionId = null, reason = HelpReason.CANNOT_GRADE)
            clearError()
            if (fixId == null) nextRecheckOrResults() else setStep(CheckStep.Results)
            return@act
        }
        if (questionId == null) {
            // A page-level call: from ReadFailed or Unreadable. The step does not change.
            val reason = if (state.step is CheckStep.Unreadable) HelpReason.UNREADABLE else HelpReason.KID_ASKED
            askHelp(questionId = null, reason = reason)
            return@act
        }
        val question = question(questionId) ?: return@act
        val step = state.step
        val inFix = questionId == fixId && step in fixSteps(questionId)
        val inRecheck = !inFix && (onRecheck(questionId) || recheckId == questionId)
        val inFirstPass = !inFix && !inRecheck &&
            (step == CheckStep.Confirm(questionId) || step == CheckStep.RetakeOne(questionId))
        val onResults = step == CheckStep.Results &&
            (question.status == QuestionStatus.INCORRECT || question.status == QuestionStatus.NEEDS_HELP)
        if (!inFix && !inFirstPass && !inRecheck && !onResults) return@act

        // The child already got this question wrong: tell the parent it is "too many tries".
        // On Recheck the child has not seen the grade, so it is a plain request.
        val reason = if (!inRecheck && (inFix || question.status == QuestionStatus.INCORRECT)) {
            HelpReason.TOO_MANY_TRIES
        } else {
            HelpReason.KID_ASKED
        }
        if (question.status != QuestionStatus.NEEDS_HELP) {
            save(question.copy(status = QuestionStatus.NEEDS_HELP, outcome = null, hints = emptyList()))
        }
        askHelp(questionId, reason)
        when {
            inFix -> leaveFix()

            inRecheck -> {
                recheckId = null
                nextRecheckOrResults()
            }

            inFirstPass -> nextConfirmOrGrade()

            else -> Unit // stay on Results
        }
    }

    /** Sends a help request once per question (or once per page reason), and always shows the popup. */
    private suspend fun askHelp(questionId: String?, reason: HelpReason) {
        val key = questionId ?: "page:$reason"
        if (key !in sentHelp) {
            help.requestHelp(profileId, state.sessionId, questionId, reason)
            sentHelp += key
        }
        _events.send(CheckEvent.ShowHelpPopup(questionId))
    }

    // ---------- Grading ----------

    override fun onRetryGrade() = act {
        if (state.step != CheckStep.Grading) return@act
        clearError()
        gradeAll()
    }

    /** Grades every CONFIRMED question in order. An AI error stops it; [onRetryGrade] goes on from there. */
    private suspend fun gradeAll() {
        for (question in state.questions.filter { it.status == QuestionStatus.CONFIRMED }) {
            val error = gradeOne(question)
            if (error != null) return setError(error)
        }
        regradeAsNewId = null
        val fixing = fixId?.let(::question)
        when {
            fixing == null -> nextRecheckOrResults()
            fixing.status == QuestionStatus.INCORRECT -> setStep(CheckStep.Fix(fixing.id))
            else -> leaveFix()
        }
    }

    /** Returns the AI error, or null when [question] is graded and saved. */
    private suspend fun gradeOne(question: CheckQuestion): AppError? {
        val isFix = question.id == fixId && question.id != regradeAsNewId
        val math = question.confirmedMath
        if (question.type.isMath() && math != null) {
            when (ArithmeticChecker.check(math, question.type)) {
                MathVerdict.Correct -> {
                    markCorrect(question, isFix, MATH_PRAISE)
                    return null
                }

                is MathVerdict.Incorrect -> {
                    markIncorrect(question, isFix, TRY_AGAIN, MathHints.hintsFor(math, question.type))
                    return null
                }

                MathVerdict.CannotParse -> Unit // grade it with AI below
            }
        }
        val grade = state.profile?.grade ?: return AppError.Unexpected("No profile")
        val answer = question.confirmedAnswer ?: question.readAnswer
        val result = when (
            val graded = ai.grade(grade, question.type, question.taskText, question.passageText, answer)
        ) {
            is AppResult.Ok -> graded.value
            is AppResult.Error -> return graded.error
        }
        when (result.verdict) {
            Verdict.CORRECT -> markCorrect(question, isFix, result.messageForKid.ifBlank { PRAISE })

            Verdict.INCORRECT -> markIncorrect(
                question = question,
                isFix = isFix,
                message = result.messageForKid.ifBlank { TRY_AGAIN },
                hints = result.hints.ifEmpty { question.hints },
            )

            Verdict.CANNOT_GRADE -> {
                if (isFix) repo.addAttempt(question.id, answer, AttemptSource.PHOTO, correct = null)
                save(
                    question.copy(
                        status = QuestionStatus.NEEDS_HELP,
                        outcome = null,
                        hints = emptyList(),
                        messageForKid = result.messageForKid,
                    ),
                )
                askHelp(question.id, HelpReason.CANNOT_GRADE)
            }
        }
        return null
    }

    private suspend fun markCorrect(question: CheckQuestion, isFix: Boolean, message: String) {
        if (isFix) repo.addAttempt(question.id, question.confirmedAnswer.orEmpty(), AttemptSource.PHOTO, correct = true)
        save(
            question.copy(
                status = QuestionStatus.CORRECT,
                outcome = if (isFix) outcomeAfterFix(question.helpLevel) else Outcome.FIRST_TRY,
                hints = emptyList(),
                messageForKid = message,
            ),
        )
    }

    private suspend fun markIncorrect(question: CheckQuestion, isFix: Boolean, message: String, hints: List<String>) {
        if (!isFix) {
            save(
                question.copy(
                    status = QuestionStatus.INCORRECT,
                    outcome = null,
                    hints = hints,
                    helpLevel = 1,
                    messageForKid = message,
                ),
            )
            return
        }
        repo.addAttempt(question.id, question.confirmedAnswer.orEmpty(), AttemptSource.PHOTO, correct = false)
        val wrongAttempts = question.wrongAttempts + 1
        save(
            question.copy(
                status = QuestionStatus.INCORRECT,
                hints = hints,
                messageForKid = message,
                wrongAttempts = wrongAttempts,
                helpLevel = helpLevelAfterWrong(question.helpLevel, wrongAttempts),
            ),
        )
    }

    // ---------- Results and Fix ----------

    override fun onOpenFix(questionId: String) = act {
        val question = question(questionId) ?: return@act
        val step = state.step
        if (question.status != QuestionStatus.INCORRECT) return@act
        if (step != CheckStep.Results && step !is CheckStep.Fix) return@act
        fixId = questionId
        fixSnapshot = null
        setStep(CheckStep.Fix(questionId))
    }

    override fun onMoreHint(questionId: String) = act {
        val question = question(questionId) ?: return@act
        if (question.status != QuestionStatus.INCORRECT || question.helpLevel >= MAX_HELP_LEVEL) return@act
        save(question.copy(helpLevel = question.helpLevel + 1))
    }

    override fun onMathFix(questionId: String, answer: String) = act {
        val question = questionOn(CheckStep.Fix(questionId)) ?: return@act
        if (question.status != QuestionStatus.INCORRECT || !question.type.isMath()) return@act
        clearError()
        val base = question.confirmedMath ?: question.math
        val item = withAnswer(base, question.type, answer.trim()) ?: return@act
        when (ArithmeticChecker.check(item, question.type)) {
            MathVerdict.Correct -> typedFixCorrect(question, item, MATH_PRAISE)

            is MathVerdict.Incorrect -> typedFixIncorrect(question, item, hints = question.hints)

            // The code cannot check it (for example units, or a type the AI labeled oddly).
            // Before, nothing happened and the child was stuck. Now AI grades the typed line.
            MathVerdict.CannotParse -> gradeTypedWithAi(question, item)
        }
    }

    /** Grades a typed fix that the code cannot check. An AI error shows on Fix; the child can tap again. */
    private suspend fun gradeTypedWithAi(question: CheckQuestion, item: MathItem) {
        val grade = state.profile?.grade ?: return setError(AppError.Unexpected("No profile"))
        val line = mathLine(item, question.type)
        val result = when (
            val graded = ai.grade(grade, question.type, question.taskText, question.passageText, line)
        ) {
            is AppResult.Ok -> graded.value
            is AppResult.Error -> return setError(graded.error)
        }
        when (result.verdict) {
            Verdict.CORRECT -> typedFixCorrect(question, item, result.messageForKid.ifBlank { MATH_PRAISE })

            Verdict.INCORRECT -> typedFixIncorrect(
                question = question,
                item = item,
                hints = result.hints.ifEmpty { question.hints },
                message = result.messageForKid,
            )

            Verdict.CANNOT_GRADE -> {
                repo.addAttempt(question.id, line, AttemptSource.KEYPAD, correct = null)
                save(
                    question.copy(
                        status = QuestionStatus.NEEDS_HELP,
                        outcome = null,
                        hints = emptyList(),
                        messageForKid = result.messageForKid,
                    ),
                )
                askHelp(question.id, HelpReason.CANNOT_GRADE)
                leaveFix()
            }
        }
    }

    private suspend fun typedFixCorrect(question: CheckQuestion, item: MathItem, message: String) {
        val line = mathLine(item, question.type)
        repo.addAttempt(question.id, line, AttemptSource.KEYPAD, correct = true)
        save(
            question.copy(
                status = QuestionStatus.CORRECT,
                outcome = outcomeAfterFix(question.helpLevel),
                confirmedMath = item,
                confirmedAnswer = line,
                hints = emptyList(),
                messageForKid = message,
            ),
        )
        leaveFix()
    }

    /** The confirmed answer stays what the child wrote in the notebook. Attempts keep the typed ones. */
    private suspend fun typedFixIncorrect(
        question: CheckQuestion,
        item: MathItem,
        hints: List<String>,
        message: String = "",
    ) {
        repo.addAttempt(question.id, mathLine(item, question.type), AttemptSource.KEYPAD, correct = false)
        val wrongAttempts = question.wrongAttempts + 1
        save(
            question.copy(
                wrongAttempts = wrongAttempts,
                helpLevel = helpLevelAfterWrong(question.helpLevel, wrongAttempts),
                hints = hints,
                messageForKid = message.ifBlank { question.messageForKid },
            ),
        )
    }

    /**
     * "App đọc sai bài em" on Fix, after the parent PIN. The INCORRECT question goes back to Confirm.
     * After the child confirms it again, it is graded as a first grading ([regradeAsNewId]).
     * Leaving before the grading (for example "Quay lại" on its camera) puts the old result back ([fixSnapshot]).
     */
    override fun onReopenRead(questionId: String, pin: String) = act {
        val question = questionOn(CheckStep.Fix(questionId)) ?: return@act
        if (question.status != QuestionStatus.INCORRECT) return@act
        _uiState.update { it.copy(pinMessage = null) }
        val message = when (verifyParentPin(pin)) {
            PinCheck.Ok -> null
            PinCheck.Wrong -> WRONG_PIN
            is PinCheck.Locked -> PIN_LOCKED
            PinCheck.NoPin -> NO_PIN
        }
        if (message != null) {
            _uiState.update { it.copy(pinMessage = message) }
            return@act
        }
        fixId = questionId
        fixSnapshot = question
        regradeAsNewId = questionId
        // A new photo from this Confirm means the app read the answer wrong.
        retakeFixesRead = true
        save(
            question.copy(
                status = QuestionStatus.READ,
                outcome = null,
                hints = emptyList(),
                helpLevel = 0,
                wrongAttempts = 0,
                messageForKid = "",
            ),
        )
        setStep(CheckStep.Confirm(questionId))
    }

    override fun onDismissPinMessage() {
        _uiState.update { it.copy(pinMessage = null) }
    }

    override fun onBackToResults() = act {
        val step = state.step
        val fixing = fixId
        when {
            fixing != null && step in fixSteps(fixing) -> leaveFix()

            // From Recheck: back to the same question. Nothing was changed yet.
            step is CheckStep.RetakeOne && recheckId == step.questionId -> {
                recheckId = null
                setStep(lastRecheck ?: CheckStep.Results)
            }

            // First pass: the camera for one question has no other way back, so go back to its check.
            step is CheckStep.RetakeOne -> setStep(CheckStep.Confirm(step.questionId))

            else -> Unit
        }
    }

    /** Ends the fix and shows Results. A retake that was not graded yet is undone. */
    private suspend fun leaveFix() {
        val snapshot = fixSnapshot
        val current = fixId?.let(::question)
        val halfDone = current?.status == QuestionStatus.READ || current?.status == QuestionStatus.CONFIRMED
        if (snapshot != null && halfDone) save(snapshot)
        fixId = null
        fixSnapshot = null
        regradeAsNewId = null
        setStep(CheckStep.Results)
    }

    // ---------- Finish ----------

    override fun onFinish() = act {
        if (state.step is CheckStep.Summary) return@act
        val sessionId = state.sessionId ?: return@act
        if (fixId != null) leaveFix()
        repo.completeSession(sessionId, clock.now())
        // Read the streak after the save, so the list has this session. One update for both fields:
        // the screen never shows Summary first and the celebration a moment later.
        val celebration = celebrationAfterSave()
        _uiState.update {
            it.copy(step = CheckStep.Summary(summaryOf(it.questions)), celebration = celebration, error = null)
        }
    }

    /** The celebration for the session just saved, or null. A streak error gives null: Summary must still show. */
    private suspend fun celebrationAfterSave(): StreakCelebration? = try {
        Streaks.celebration(streak.completedTimes(profileId), clock)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun summaryOf(questions: List<CheckQuestion>): SessionSummary {
        fun correctWith(outcome: Outcome) =
            questions.count { it.status == QuestionStatus.CORRECT && it.outcome == outcome }
        return SessionSummary(
            total = questions.size,
            firstTry = correctWith(Outcome.FIRST_TRY),
            afterHint = correctWith(Outcome.AFTER_HINT),
            afterGuidance = correctWith(Outcome.AFTER_GUIDANCE),
            needsHelp = questions.count { it.status == QuestionStatus.NEEDS_HELP },
        )
    }

    // ---------- Helpers ----------

    /**
     * Runs [block] in [viewModelScope], one action at a time, with busy = true.
     * An exception becomes an error value. On Reading it becomes ReadFailed, so the screen never waits forever.
     */
    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            mutex.withLock {
                _uiState.update { it.copy(busy = true) }
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val error = AppError.Unexpected(e.message ?: e::class.java.simpleName)
                    _uiState.update {
                        if (it.step == CheckStep.Reading) {
                            it.copy(step = CheckStep.ReadFailed(error))
                        } else {
                            it.copy(error = error)
                        }
                    }
                } finally {
                    _uiState.update { it.copy(busy = false) }
                }
            }
        }
    }

    /** Saves [question], then shows it. This order keeps the data when the app is killed. */
    private suspend fun save(question: CheckQuestion) {
        repo.updateQuestion(question)
        _uiState.update { s -> s.copy(questions = s.questions.map { if (it.id == question.id) question else it }) }
    }

    private suspend fun savePhoto(kind: PhotoKind, file: File): File? {
        val sessionId = state.sessionId ?: return null.also { setError(AppError.Unexpected("No session")) }
        return when (val result = repo.savePhoto(sessionId, kind, file)) {
            is AppResult.Ok -> result.value
            is AppResult.Error -> null.also { setError(result.error) }
        }
    }

    private fun question(id: String): CheckQuestion? = state.questions.firstOrNull { it.id == id }

    /** The question [step] is about, or null when the screen is not on [step]. */
    private fun questionOn(step: CheckStep): CheckQuestion? {
        if (state.step != step) return null
        val id = when (step) {
            is CheckStep.Confirm -> step.questionId
            is CheckStep.RetakeOne -> step.questionId
            is CheckStep.Fix -> step.questionId
            else -> return null
        }
        return question(id)
    }

    /** The steps of one fix: the fix screen, its retake camera, its confirm, and its grading. */
    private fun fixSteps(questionId: String): Set<CheckStep> = setOf(
        CheckStep.Fix(questionId),
        CheckStep.RetakeOne(questionId),
        CheckStep.Confirm(questionId),
        CheckStep.Grading,
    )

    private fun setStep(step: CheckStep) = _uiState.update { it.copy(step = step, error = null) }

    private fun setError(error: AppError) = _uiState.update { it.copy(error = error) }

    private fun clearError() = _uiState.update { it.copy(error = null) }

    private companion object {
        const val UNREADABLE_HELP_AFTER = 2
        const val MAX_HELP_LEVEL = 3
        const val MATH_PRAISE = "Đúng rồi! Em tính giỏi lắm."
        const val PRAISE = "Đúng rồi! Em làm tốt lắm."
        const val TRY_AGAIN = "Chưa đúng, em xem lại nhé."
        const val WRONG_PIN = "Sai mã PIN."
        const val PIN_LOCKED = "Sai quá nhiều lần. Anh/chị thử lại sau ít phút."
        const val NO_PIN = "Anh/chị cần đặt mã PIN trong chế độ anh/chị trước."
    }
}

private val MATH_QUESTION_TYPES = setOf(QuestionType.ARITHMETIC, QuestionType.FILL_BLANK, QuestionType.COMPARE)

private fun QuestionType.isMath(): Boolean = this in MATH_QUESTION_TYPES

/** CaptureAnswer, and Unreadable (the same camera screen, with the "not clear" message). */
private fun CheckStep.collectsAnswers(): Boolean = this == CheckStep.CaptureAnswer || this is CheckStep.Unreadable

private fun <T> List<T>.withoutIndex(index: Int): List<T> = filterIndexed { i, _ -> i != index }

/** A right answer after a fix: one hint or less is AFTER_HINT, more help is AFTER_GUIDANCE. */
private fun outcomeAfterFix(helpLevel: Int): Outcome = if (helpLevel <=
    1
) {
    Outcome.AFTER_HINT
} else {
    Outcome.AFTER_GUIDANCE
}

/** Each wrong fix opens one more hint, up to 3. */
private fun helpLevelAfterWrong(helpLevel: Int, wrongAttempts: Int): Int = maxOf(helpLevel, minOf(wrongAttempts + 1, 3))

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

/** After a read, the app confirms the read text itself: grading uses exactly what the AI read. */
private fun CheckQuestion.autoConfirmed(): CheckQuestion = copy(
    confirmedAnswer = readAnswer,
    confirmedMath = if (type.isMath()) math else null,
    status = QuestionStatus.CONFIRMED,
)

/** A question to show on Recheck: graded wrong, or graded right while the AI was unsure of some words. */
private fun needsRecheck(question: CheckQuestion): Boolean = question.status == QuestionStatus.INCORRECT ||
    (question.status == QuestionStatus.CORRECT && question.unsure.isNotEmpty())
