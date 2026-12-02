package com.dong.homeworkbuddy.feature.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.core.ai.GradeAnswerSource
import com.dong.homeworkbuddy.core.ai.LessonAi
import com.dong.homeworkbuddy.core.ai.ReviewGrade
import com.dong.homeworkbuddy.core.ai.ReviewGradeInput
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.text.choiceOptions
import com.dong.homeworkbuddy.core.text.parseSpoken
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.character.StreakSource
import com.dong.homeworkbuddy.feature.character.Streaks
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.HelpRequester
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * The logic of one review session (M3.2): up to [ReviewLimits.MAX_CARDS] cards, picked by [ReviewScheduler].
 *
 * Each card: Ask → (voice: Heard → the child confirms) → Grading → Feedback.
 * - The first wrong answer (or "Mình chưa nhớ") shows the hint and asks again. The second one shows the answer.
 * - Every answer is saved with [ReviewRepository.addAttempt].
 * - The Leitner schedule is saved as soon as the card has its final outcome, not at the end.
 *   Why: if the child stops in the middle, the cards that are done keep their new due dates.
 * - Actions run one at a time ([mutex]) and check the step first, so a double tap never grades twice.
 * - Nothing throws out of this class. A grading error becomes [ReviewStep.GradeFailed].
 * - A SIMILAR card is graded with `similar = true`. Feedback has "Nhờ anh/chị giải thích" ([onAskExplain]).
 * - §18: a card shows and grades [ReviewEntry.shown] (the root or its variant). The variant was chosen when
 *   the session opened, so the second try after the hint asks the same question. A variant is graded with
 *   `similar = true`. A bonus card never changes the schedule: its final outcome only sets bonusDate
 *   (and everWrong when wrong).
 * - §19 English: [EnglishAnswer] grades first on the tablet. A match (or a `*` item, or a choice tap) needs
 *   no AI call. Only a mismatch goes to the AI, with `answerSource`. A local verdict makes no ai_call_logs row.
 * - [subject]: only cards of that subject ("Ôn Tiếng Anh"). Null = all subjects.
 */
class ReviewViewModel(
    private val profileId: String,
    private val repo: ReviewRepository,
    private val ai: LessonAi,
    private val help: HelpRequester,
    private val clock: AppClock,
    private val streak: StreakSource,
    private val subject: Subject? = null,
) : ViewModel(),
    ReviewActions {
    private val _uiState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    private val mutex = Mutex()

    /** Actions that run now or wait for [mutex]. busy is true while it is above 0. */
    private val pending = AtomicInteger(0)

    /** Wrong answers and "Mình chưa nhớ" on the current card: 0 or 1. The second one ends the card. */
    private var misses = 0

    /** The Ask step of the current card, so "Nói lại" goes back to it with the same hint. */
    private var ask: ReviewStep.Ask? = null

    /** The answer that is being graded, so "Thử lại" after GradeFailed sends the same answer. */
    private var lastAnswer: Pair<String, AnswerSource>? = null

    /** The outcome of each finished card, by item id. */
    private val outcomes = linkedMapOf<String, CardOutcome>()

    private val state: ReviewUiState get() = _uiState.value

    init {
        act { start() }
    }

    private suspend fun start() {
        val profile = repo.profile(profileId) ?: return setStep(ReviewStep.NothingDue)
        val opened = repo.openSession(profileId, clock.today(), clock.now(), subject)
        if (opened == null || opened.sessionId == null) {
            _uiState.update { it.copy(profile = profile, step = ReviewStep.NothingDue) }
            return
        }
        val sessionId = opened.sessionId
        val picked = opened.entries
        val first = ReviewStep.Ask(picked.first().item.id, hint = null, message = null)
        ask = first
        _uiState.update { it.copy(profile = profile, sessionId = sessionId, entries = picked, index = 0, step = first) }
    }

    // ---------- Answers ----------

    override fun onHeard(text: String) = act {
        val step = state.step as? ReviewStep.Ask ?: return@act
        val heard = text.trim()
        if (heard.isEmpty()) return@act
        setStep(ReviewStep.Heard(step.itemId, heard))
    }

    override fun onConfirmHeard() = act {
        val step = state.step as? ReviewStep.Heard ?: return@act
        grade(step.text, AnswerSource.VOICE)
    }

    override fun onSpeakAgain() = act {
        if (state.step !is ReviewStep.Heard) return@act
        ask?.let(::setStep)
    }

    override fun onTyped(text: String) = act {
        if (state.step !is ReviewStep.Ask) return@act
        val typed = text.trim()
        if (typed.isEmpty()) return@act
        grade(typed, AnswerSource.TYPED)
    }

    override fun onChoice(option: String) = act {
        val step = state.step as? ReviewStep.Ask ?: return@act
        val entry = current() ?: return@act
        val chosen = option.trim()
        // The greyed-out option of the second try: the child already tried it.
        if (chosen.isEmpty() || chosen == step.wrongChoice) return@act
        val right = isRightChoice(chosen, entry.shown)
        onGraded(entry, chosen, AnswerSource.CHOICE, if (right) LOCAL_CORRECT else LOCAL_INCORRECT)
    }

    override fun onDontKnow() = act {
        val step = state.step as? ReviewStep.Ask ?: return@act
        val entry = current() ?: return@act
        saveAttempt(
            entry,
            answer = "",
            source = AnswerSource.DONT_KNOW,
            verdict = null,
            note = "",
            outcome = if (misses == 0) null else CardOutcome.SHOWN_ANSWER,
        )
        if (misses == 0) {
            misses = 1
            // No grader message: the child did not answer, so only the hint shows.
            showAsk(ReviewStep.Ask(step.itemId, hint = hintOf(entry), message = null))
        } else {
            finish(entry, CardOutcome.SHOWN_ANSWER, SHOWN_ANSWER_TEXT)
        }
    }

    override fun onRetryGrade() = act {
        if (state.step !is ReviewStep.GradeFailed) return@act
        val (answer, source) = lastAnswer ?: return@act
        grade(answer, source)
    }

    override fun onSkip() = act {
        val step = state.step as? ReviewStep.GradeFailed ?: return@act
        // No Feedback and no schedule change: the child could not get a grade for this card.
        outcomes[step.itemId] = CardOutcome.SKIPPED
        nextCard()
    }

    override fun onNext() = act {
        if (state.step is ReviewStep.Feedback) nextCard()
    }

    // ---------- "Nhờ anh/chị giải thích" ----------

    /**
     * Saves the request, then shows "sent" on the same Feedback step.
     * - A double tap makes one row: the second action waits for [mutex] and then sees explainRequested.
     * - No schedule change, no new attempt, and no step change except the flag.
     * - An error keeps the button (explainRequested stays false). The repository logged the class name.
     */
    override fun onAskExplain() = act {
        val step = state.step as? ReviewStep.Feedback ?: return@act
        if (step.explainRequested) return@act
        val sessionId = state.sessionId ?: return@act
        val variantId = state.entries.firstOrNull { it.item.id == step.itemId }?.variant?.id
        when (repo.requestExplain(profileId, sessionId, step.itemId, clock.now(), variantId)) {
            is AppResult.Ok -> setStep(step.copy(explainRequested = true))
            is AppResult.Error -> Unit
        }
    }

    // ---------- Grading ----------

    private suspend fun grade(answer: String, source: AnswerSource) {
        val entry = current() ?: return
        val grade = state.profile?.grade ?: return
        lastAnswer = answer to source
        val shown = entry.shown
        val english = entry.subject == Subject.TIENG_ANH
        if (english) {
            // Local grading first (§19). A `*` item is the child's own answer: it never goes to the AI.
            // A Vietnamese answer to an English expected answer is wrong without an AI call.
            if (EnglishAnswer.matches(answer, shown.answer, source)) {
                return onGraded(entry, answer, source, LOCAL_CORRECT)
            }
            if (EnglishAnswer.isPersonal(shown.answer) || EnglishAnswer.isWrongLanguage(answer, shown.answer)) {
                return onGraded(entry, answer, source, LOCAL_INCORRECT)
            }
        }
        setStep(ReviewStep.Grading(entry.item.id))
        val input = ReviewGradeInput(
            grade = grade,
            subject = entry.subject,
            lessonTitle = entry.lessonTitle,
            lessonText = entry.lessonText,
            question = shown.question,
            expectedAnswer = shown.answer,
            criteria = shown.criteria,
            sourceQuote = shown.sourceQuote,
            answer = answer,
            similar = entry.gradesAsSimilar,
            // Only English sends it: other subjects send the same request as before.
            answerSource = if (english) source.forGrader() else null,
        )
        when (val result = ai.gradeReview(input)) {
            is AppResult.Error -> {
                // The answer is still saved, with no verdict. "Thử lại" saves it again with the verdict.
                saveAttempt(entry, answer, source, verdict = null, note = "")
                setStep(ReviewStep.GradeFailed(entry.item.id, result.error))
            }

            is AppResult.Ok -> onGraded(entry, answer, source, result.value)
        }
    }

    private suspend fun onGraded(entry: ReviewEntry, answer: String, source: AnswerSource, graded: ReviewGrade) {
        val reason = graded.cannotGradeReason.trim()
        val note = if (graded.verdict == Verdict.CANNOT_GRADE) reason else ""
        val outcome = when (graded.verdict) {
            Verdict.CORRECT -> if (misses == 0) CardOutcome.FIRST_TRY else CardOutcome.AFTER_HINT
            Verdict.INCORRECT -> if (misses == 0) null else CardOutcome.SHOWN_ANSWER
            Verdict.CANNOT_GRADE -> CardOutcome.NOT_GRADED
        }
        saveAttempt(entry, answer, source, graded.verdict, note, outcome)
        lastAnswer = null
        when (graded.verdict) {
            Verdict.CORRECT -> {
                finish(entry, requireNotNull(outcome), graded.messageForKid.ifBlank { PRAISE })
            }

            Verdict.INCORRECT -> if (misses == 0) {
                misses = 1
                val message = graded.messageForKid.ifBlank { TRY_AGAIN }
                // A wrong option stays on screen, greyed out, for the second try.
                val wrongChoice = answer.takeIf { source == AnswerSource.CHOICE }
                showAsk(
                    ReviewStep.Ask(entry.item.id, hint = hintOf(entry), message = message, wrongChoice = wrongChoice),
                )
            } else {
                finish(entry, CardOutcome.SHOWN_ANSWER, SHOWN_ANSWER_TEXT)
            }

            Verdict.CANNOT_GRADE -> {
                val safety = reason.startsWith(SAFETY_PREFIX)
                // A safety case: an adult must look. No review session id here: it is not a check session.
                if (safety) help.requestHelp(profileId, null, null, HelpReason.CANNOT_GRADE)
                // A safety case never shows Claude's text: the plan says "do not describe details".
                val message = if (safety) NOT_GRADED_TEXT else graded.messageForKid.ifBlank { NOT_GRADED_TEXT }
                finish(entry, CardOutcome.NOT_GRADED, message)
            }
        }
    }

    private fun finish(entry: ReviewEntry, outcome: CardOutcome, message: String) {
        outcomes[entry.item.id] = outcome
        setStep(ReviewStep.Feedback(entry.item.id, outcome, message))
    }

    // ---------- Next card and summary ----------

    private suspend fun nextCard() {
        val nextIndex = state.index + 1
        val next = state.entries.getOrNull(nextIndex)
        misses = 0
        lastAnswer = null
        if (next == null) {
            showSummary()
            return
        }
        val first = ReviewStep.Ask(next.item.id, hint = null, message = null)
        ask = first
        _uiState.update { it.copy(index = nextIndex, step = first) }
    }

    /**
     * Saves completedAt first, then shows the summary. M4 counts completed sessions for the streak.
     * The streak is read after the save, so the list has this session.
     */
    private suspend fun showSummary() {
        ask = null
        val sessionId = state.sessionId
        sessionId?.let { repo.completeSession(it, clock.now()) }
        // No saved session: nothing new to celebrate.
        val celebration = if (sessionId != null) celebrationAfterSave() else null
        val all = outcomes.values
        val summary = ReviewSummary(
            total = state.entries.size,
            firstTry = all.count { it == CardOutcome.FIRST_TRY },
            afterHint = all.count { it == CardOutcome.AFTER_HINT },
            shownAnswer = all.count { it == CardOutcome.SHOWN_ANSWER },
            notGraded = all.count { it == CardOutcome.NOT_GRADED || it == CardOutcome.SKIPPED },
        )
        // One update for both fields: the screen never shows Summary first and the celebration a moment later.
        _uiState.update { it.copy(step = ReviewStep.Summary(summary), celebration = celebration) }
    }

    /** The celebration for the session just saved, or null. A streak error gives null: Summary must still show. */
    private suspend fun celebrationAfterSave(): StreakCelebration? = try {
        Streaks.celebration(streak.completedTimes(profileId), clock)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    // ---------- Helpers ----------

    private fun current(): ReviewEntry? = state.entries.getOrNull(state.index)

    private fun hintOf(entry: ReviewEntry): String = entry.shown.hint.trim().ifEmpty { DEFAULT_HINT }

    private suspend fun saveAttempt(
        entry: ReviewEntry,
        answer: String,
        source: AnswerSource,
        verdict: Verdict?,
        note: String,
        outcome: CardOutcome? = null,
    ) {
        val sessionId = state.sessionId ?: return
        val correct = when (outcome) {
            CardOutcome.FIRST_TRY -> true
            CardOutcome.AFTER_HINT, CardOutcome.SHOWN_ANSWER -> false
            CardOutcome.NOT_GRADED, CardOutcome.SKIPPED, null -> null
        }
        val today = clock.today()
        // A bonus card never moves in the schedule (§18.1): its final outcome only sets bonusDate.
        val bonus = correct?.takeIf { entry.bonus }?.let { ok -> BonusMark(today, everWrong = !ok) }
        val schedule = correct?.takeIf { !entry.bonus }?.let { ok ->
            val next = ReviewScheduler.next(entry.item.toCard(), ok, today)
            // A retired card keeps its old due date. It is never null after an answer, but stay safe.
            ReviewSchedule(next.box, next.dueDate ?: today, ok, next.retired, next.everWrong)
        }
        repo.addAttempt(
            sessionId,
            entry.item.id,
            answer,
            source,
            verdict,
            note,
            clock.now(),
            schedule,
            variantId = entry.variant?.id,
            bonus = bonus,
        )
    }

    private fun AnswerSource.forGrader(): GradeAnswerSource? = when (this) {
        AnswerSource.VOICE -> GradeAnswerSource.VOICE
        AnswerSource.TYPED -> GradeAnswerSource.TYPED
        AnswerSource.DONT_KNOW, AnswerSource.CHOICE -> null
    }

    private fun showAsk(step: ReviewStep.Ask) {
        ask = step
        setStep(step)
    }

    private fun setStep(step: ReviewStep) = _uiState.update { it.copy(step = step) }

    /**
     * Runs [block] in [viewModelScope], one action at a time, with the same busy rule as ParentViewModel.
     * An exception (for example a database error) never leaves the child stuck:
     * - Loading → NothingDue. The contract has no error step for loading, and the child can only leave there.
     * - Grading → GradeFailed, so "Thử lại" and "Bỏ qua câu này" work.
     * - Other steps stay as they are, and the child can tap again.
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
                            when (val step = it.step) {
                                ReviewStep.Loading -> it.copy(step = ReviewStep.NothingDue)
                                is ReviewStep.Grading -> it.copy(step = ReviewStep.GradeFailed(step.itemId, error))
                                else -> it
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

    /**
     * A choice tap is right when it is the option that equals the expected answer exactly (after trim).
     * Why: options can differ only in capital letters or an apostrophe ("monday" / "Monday").
     * Only when no option equals the answer exactly (a small format difference from the AI) the
     * normalized match decides.
     */
    private fun isRightChoice(chosen: String, shown: ShownQuestion): Boolean {
        val expected = shown.answer.trim()
        val options = choiceOptions(parseSpoken(shown.question)).orEmpty()
        if (options.any { it == expected }) return chosen == expected
        return EnglishAnswer.matches(chosen, expected, AnswerSource.CHOICE)
    }

    private companion object {
        /** A local match (§19). Short praise, like the grader's. */
        val LOCAL_CORRECT = ReviewGrade(Verdict.CORRECT, "Đúng rồi! Em giỏi lắm.", "")

        /** A local mismatch (§19). No message: the screen shows TRY_AGAIN and the hint. */
        val LOCAL_INCORRECT = ReviewGrade(Verdict.INCORRECT, "", "")

        const val SAFETY_PREFIX = "AN TOÀN:"
        const val PRAISE = "Đúng rồi! Em nhớ bài giỏi lắm."
        const val TRY_AGAIN = "Chưa đúng rồi. Em đọc gợi ý rồi thử lại nhé."
        const val SHOWN_ANSWER_TEXT = "Không sao, mình cùng xem đáp án nhé."
        const val NOT_GRADED_TEXT = "Mình chưa chấm được câu này. Em xem đáp án bên dưới nhé."
        const val DEFAULT_HINT = "Em thử nhớ lại nội dung bài học nhé."
    }
}
