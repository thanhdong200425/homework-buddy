package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.NotifyResult
import java.io.File
import java.time.Instant
import java.time.LocalDate

// The contract for M3: "add a lesson" (child), "approve a lesson" (parent mode) and "review session" (child).
// Built by three parts at the same time:
// - data: RoomLessonRepository (implements LessonRepository and ReviewRepository), Room tables, migration 2 → 3
// - logic: HomeworkAi implements LessonAi, AddLessonViewModel, ReviewViewModel, ParentViewModel (lessons)
//   (v2: the server sends the Telegram "cần duyệt" message after sync; the tablet no longer does)
// - ui: KidMenuScreen, AddLessonScreen, ReviewScreen, LessonReviewScreen (parent), SpeechInput, navigation
// Change this file only on purpose: all three parts depend on it.
//
// Names that other parts use (so everyone compiles against the same names):
// - AppContainer: `val lessonRepository: RoomLessonRepository`,
//   `fun addLessonViewModel(profileId: String): AddLessonViewModel`,
//   `fun reviewViewModel(profileId: String, subject: Subject? = null): ReviewViewModel`.
// - RoomLessonRepository(db: AppDatabase, filesDir: File, clock: AppClock) in this package.
// - AddLessonViewModel : ViewModel(), AddLessonActions { val uiState: StateFlow<AddLessonUiState> }
// - ReviewViewModel : ViewModel(), ReviewActions { val uiState: StateFlow<ReviewUiState> }
// - Screens: AddLessonScreen(state, actions, onExit), ReviewScreen(state, actions, onExit).

enum class LessonStatus {
    /** The child is still taking photos. Not visible in parent mode. Deleted if the child stops. */
    DRAFT,

    /** Sent to the parent. Waits for approval in parent mode. Telegram "cần duyệt" is sent. */
    PENDING_REVIEW,

    /** Approved: its review items can show up in review sessions. */
    READY,

    /** The parent did not want it. Its items never show up. */
    REJECTED,
}

data class Lesson(
    val id: String,
    val profileId: String,
    /** KHAC while DRAFT, or when Claude could not read the pages. */
    val subject: Subject,
    /** "" while DRAFT, or when Claude could not read the pages. */
    val title: String,
    /** The printed lesson text that Claude copied. "" when not read. The grader gets it. */
    val sourceText: String,
    val status: LessonStatus,
    /** True when Claude read the pages. False for a lesson sent to the parent without AI content. */
    val extracted: Boolean,
    val createdAt: Instant,
    /** When the child sent it to the parent (DRAFT → PENDING_REVIEW). */
    val submittedAt: Instant?,
    /** When the parent approved or rejected it. */
    val reviewedAt: Instant?,
    /** Null until the Telegram worker tried once. */
    val notifyResult: NotifyResult?,
    val notifiedAt: Instant?,
    /** Page photos in save order: `filesDir/lessons/<lessonId>/<photoId>.jpg`. */
    val pages: List<File>,
)

/** A question before the parent approved it: the AI result, or the parent's edited version. */
data class ReviewItemDraft(
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
    val sourceQuote: String,
    val origin: ReviewOrigin,
)

/**
 * One review question with its Leitner state. Only items of READY lessons are used in sessions.
 * [box], [dueDate], [lastResultCorrect] and [createdOrder] mean the same as in [ReviewCard].
 */
data class ReviewItem(
    val id: String,
    val lessonId: String,
    val profileId: String,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
    val sourceQuote: String,
    val origin: ReviewOrigin,
    val box: Int,
    val dueDate: LocalDate?,
    val lastResultCorrect: Boolean?,
    val createdOrder: Long,
    /**
     * SIMILAR items: the id of the original item it was made from. Only the server sets it.
     */
    val similarOf: String?,
    val retired: Boolean = false,
    val skipNext: Boolean = false,
    /** §18: true after any answer that was not FIRST_TRY. */
    val everWrong: Boolean = false,
    /** §18: the day it was a bonus card. Null = never. */
    val bonusDate: LocalDate? = null,
    /** §18: retired by the parent on the web. Never a bonus card. */
    val retiredByParent: Boolean = false,
) {
    /**
     * True when the grader uses the prompt for similar questions (`GradeReviewRequest.similar`).
     * The question is not quoted from the lesson, so its numbers or words can differ from the lesson text.
     * - SIMILAR items (CONTRACT.md §16).
     * - GENERATED items without a source quote: the web makes them from a prompt or from the photos (§17).
     * - Why one property: the screen and the tests use the same rule, and a later change has one place.
     */
    val gradesAsSimilar: Boolean
        get() = origin == ReviewOrigin.SIMILAR || (origin == ReviewOrigin.GENERATED && sourceQuote.isBlank())
}

fun ReviewItem.toCard(): ReviewCard = ReviewCard(
    id = id,
    box = box,
    dueDate = dueDate,
    lastResultCorrect = lastResultCorrect,
    createdOrder = createdOrder,
    retired = retired,
    everWrong = everWrong,
    bonusDate = bonusDate,
    retiredByParent = retiredByParent,
)

/**
 * A READY variant of a review item (server/CONTRACT.md §18): a new question of the same skill and
 * difficulty. [itemId] is the root item. [position]: 1, 2, 3 in creation order.
 */
data class ReviewVariant(
    val id: String,
    val itemId: String,
    val position: Int,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
)

/** The question the child sees on a card: the root item or its variant. The grader uses the same fields. */
data class ShownQuestion(
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
    /** "" for a variant: its text is not in the lesson. */
    val sourceQuote: String,
)

/**
 * A review item with the lesson data that the grader and the screen need.
 * - [variant]: the variant shown in this session, or null for the root question. Chosen when the session
 *   opens (ReviewScheduler.pickVariant) and fixed for the card, also for the second try after the hint.
 * - [bonus]: a retired item that fills a short day (§18.1). Its answer never changes the schedule.
 */
data class ReviewEntry(
    val item: ReviewItem,
    val lessonTitle: String,
    val subject: Subject,
    val lessonText: String,
    val variant: ReviewVariant? = null,
    val bonus: Boolean = false,
) {
    /** What the screen shows and what the grader gets. */
    val shown: ShownQuestion
        get() = variant?.let { ShownQuestion(it.question, it.answer, it.hint, it.criteria, sourceQuote = "") }
            ?: ShownQuestion(item.question, item.answer, item.hint, item.criteria, item.sourceQuote)

    /** A variant is not quoted from the lesson, so it is graded like a similar question. */
    val gradesAsSimilar: Boolean
        get() = variant != null || item.gradesAsSimilar
}

/**
 * Everything a selection needs ([ReviewRepository.pool]).
 * - [variants]: READY variants by item id.
 * - [shown]: by item id, the attempts that showed a variant (the pick rule of §18.1).
 * - [answeredToday]: ids of the items with an attempt today (Vietnam date). Their number makes bonus
 *   slots smaller, and such an item is never a bonus card today.
 */
data class ReviewPool(
    val entries: List<ReviewEntry>,
    val variants: Map<String, List<ReviewVariant>> = emptyMap(),
    val shown: Map<String, List<ShownVariant>> = emptyMap(),
    val answeredToday: Set<String> = emptySet(),
)

/**
 * Only the entries of [subject] (the English-only session, CONTRACT.md §19). Null = all subjects.
 * - [ReviewPool.answeredToday] stays for all subjects: it only changes bonus slots, and English has no
 *   bonus cards (no variants).
 */
fun ReviewPool.only(subject: Subject?): ReviewPool =
    if (subject == null) this else copy(entries = entries.filter { it.subject == subject })

/**
 * What the "Ôn bài" button shows.
 * - [count]: available cards on that day, before the per-session limit: due cards (skipped cards are not
 *   counted) plus bonus cards (§18.1).
 * - [allSkipped]: there are due cards, but the parent skipped all of them for this session (CONTRACT.md §17),
 *   and there is no bonus card either.
 */
data class ReviewAvailability(val count: Int, val allSkipped: Boolean = false)

/**
 * The new schedule of one item after an answer (ReviewScheduler.next). Saved with the attempt.
 * [everWrong] only goes from false to true in the database.
 */
data class ReviewSchedule(
    val box: Int,
    val dueDate: LocalDate,
    val lastResultCorrect: Boolean,
    val retired: Boolean,
    val everWrong: Boolean = false,
)

/**
 * The final outcome of a bonus card (§18.1): only bonusDate and everWrong change.
 * Box, due date, retired and lastResultCorrect stay as they are.
 */
data class BonusMark(val bonusDate: LocalDate, val everWrong: Boolean)

/** An empty opening consumes the skips without recording a completed review session. */
data class ReviewOpening(val sessionId: String?, val entries: List<ReviewEntry>)

/** One row in the parent's list of lessons that wait for approval. */
data class LessonSummary(
    val id: String,
    val profileId: String,
    val nickname: String,
    val title: String,
    val subject: Subject,
    val itemCount: Int,
    val extracted: Boolean,
    val submittedAt: Instant,
)

/** CHOICE: the child tapped an option of a `{chon:}` card (English, §19). It never goes to the AI. */
enum class AnswerSource { VOICE, TYPED, DONT_KNOW, CHOICE }

/** Lessons: the child adds them, the parent approves them, the Telegram worker reads them. */
interface LessonRepository {
    suspend fun profile(id: String): KidProfile?

    /** A new DRAFT lesson with no pages. */
    suspend fun createDraft(profileId: String, at: Instant): Lesson

    /** Copies [source] to `filesDir/lessons/<lessonId>/<photoId>.jpg` and saves it. Errors are values. */
    suspend fun savePage(lessonId: String, source: File): AppResult<File>

    /** Deletes the page at [index] (row and file). A wrong index changes nothing. */
    suspend fun removePage(lessonId: String, index: Int)

    /** Deletes all pages of the lesson (rows and files). Used before a retake of all pages. */
    suspend fun clearPages(lessonId: String)

    suspend fun lesson(id: String): Lesson?

    /**
     * Saves Claude's result: title, subject, sourceText, extracted = true, and the items as drafts
     * (the old draft items are replaced). DRAFT → PENDING_REVIEW with submittedAt = [at].
     * A PENDING_REVIEW lesson stays PENDING_REVIEW (the parent asked Claude to read it again).
     * READY, REJECTED or a missing id: nothing changes, returns null.
     */
    suspend fun saveExtraction(lessonId: String, extract: LessonExtract, at: Instant): Lesson?

    /** DRAFT → PENDING_REVIEW with extracted = false and no items. Other states: nothing changes, null. */
    suspend fun submitUnread(lessonId: String, at: Instant): Lesson?

    /** Deletes a DRAFT lesson with its pages (rows and files). Other states: nothing changes. */
    suspend fun deleteDraft(lessonId: String)

    /** Deletes DRAFT lessons created before [before] (the child left the app in the middle). Returns how many. */
    suspend fun deleteDraftsBefore(before: Instant): Int

    /** PENDING_REVIEW lessons of all children, newest submittedAt first. */
    suspend fun pendingReview(): List<LessonSummary>

    /** The draft items of a PENDING_REVIEW lesson, in the order Claude wrote them. */
    suspend fun draftItems(lessonId: String): List<ReviewItemDraft>

    /**
     * PENDING_REVIEW → READY with the parent's [title], [subject] and [items] (they replace the drafts).
     * Every item starts as a new card: box 1, dueDate null, lastResultCorrect null, a growing createdOrder.
     * Returns false (and changes nothing) when the lesson is not PENDING_REVIEW or [items] is empty.
     */
    suspend fun approve(
        lessonId: String,
        title: String,
        subject: Subject,
        items: List<ReviewItemDraft>,
        at: Instant,
    ): Boolean

    /** PENDING_REVIEW → REJECTED. Pages stay on the tablet. Other states: nothing changes. */
    suspend fun reject(lessonId: String, at: Instant)

    suspend fun markNotified(lessonId: String, result: NotifyResult, at: Instant)
}

/** Review sessions. Only items of READY lessons of this child. */
interface ReviewRepository {
    suspend fun profile(id: String): KidProfile?

    /** All items of the child's READY lessons. */
    suspend fun entries(profileId: String): List<ReviewEntry>

    /** [entries] plus the READY variants, the shown history and today's answered items (§18). */
    suspend fun pool(profileId: String, today: LocalDate): ReviewPool

    /**
     * For the "Ôn bài" button. The same selection as [openSession], so the button never promises more.
     * [subject]: only that subject ("Ôn Tiếng Anh", §19). Null = all subjects.
     */
    suspend fun availability(profileId: String, today: LocalDate, subject: Subject? = null): ReviewAvailability =
        selectReview(pool(profileId, today).only(subject), today).availability

    /**
     * "Nhờ anh/chị giải thích": saves an OPEN help request with reason REVIEW_EXPLAIN for [itemId]
     * (reviewSessionId = [sessionId], no check session, no question).
     * - [variantId]: the variant the child saw (§18), saved as reviewVariantId. Null = the root question.
     * - An OPEN REVIEW_EXPLAIN request for the same item already there: no new row, and Ok too.
     *   The check and the insert are one transaction.
     * - No Telegram from the tablet: the sync pushes the row, and the server sends the message.
     * - It never throws: a database error is an Error value (the class name only).
     */
    suspend fun requestExplain(
        profileId: String,
        sessionId: String,
        itemId: String,
        at: Instant,
        variantId: String? = null,
    ): AppResult<Unit>

    /** A new session row. Returns its id. */
    suspend fun startSession(profileId: String, at: Instant): String

    /**
     * Marks the pending skips of this child as used (skippedRevision = skipRevision).
     * [subject]: only items of lessons of that subject. Null = every pending skip (§17).
     */
    suspend fun consumeSkips(profileId: String, subject: Subject? = null)

    /**
     * Room runs selection and consumption in one transaction.
     * [subject]: an English-only session ("Ôn Tiếng Anh", §19) picks only that subject and consumes only
     * its skips. A Math skip waits for the next normal session. Null = all subjects, as before.
     */
    suspend fun openSession(
        profileId: String,
        today: LocalDate,
        at: Instant,
        subject: Subject? = null,
    ): ReviewOpening? {
        val selection = selectReview(pool(profileId, today).only(subject), today)
        if (selection.entries.isEmpty() && !selection.availability.allSkipped) return null
        if (selection.hasSkips) consumeSkips(profileId, subject)
        val sessionId = if (selection.entries.isEmpty()) null else startSession(profileId, at)
        return ReviewOpening(sessionId, selection.entries)
    }

    /**
     * One answer of the child. [verdict] is null for DONT_KNOW or when grading failed. [note]: "" or the cannot-grade reason.
     * [schedule]: the new schedule of the item, saved in the same transaction as the attempt. Null = no change.
     * [variantId]: the variant the child saw (§18). Null = the root question.
     * [bonus]: a bonus card's final outcome, saved in the same transaction. It never comes with [schedule].
     * A missing session or item saves nothing.
     */
    suspend fun addAttempt(
        sessionId: String,
        itemId: String,
        answer: String,
        source: AnswerSource,
        verdict: Verdict?,
        note: String,
        at: Instant,
        schedule: ReviewSchedule? = null,
        variantId: String? = null,
        bonus: BonusMark? = null,
    )

    /** Sets completedAt. M4 counts completed sessions for the streak. */
    suspend fun completeSession(sessionId: String, at: Instant)
}

// ---------- Add a lesson (child) ----------

sealed interface AddLessonStep {
    /** Photos of 1–[AddLessonLimits.MAX_PAGES] book pages. */
    data object Capture : AddLessonStep

    /** Claude is reading the pages. */
    data object Reading : AddLessonStep

    /**
     * The pages could not be read. The pages were deleted, so the child takes them again.
     * After [AddLessonLimits.MAX_UNREADABLE] times the lesson is sent without AI content instead (Sent).
     * The screen shows the camera with a warning ("Ảnh chưa rõ…"). [AddLessonActions.onPage] works here
     * too and moves the step back to Capture.
     */
    data class Unreadable(val attempts: Int) : AddLessonStep

    /** Reading failed (network, server). "Thử lại" or "Gửi cho anh/chị" (send without AI content). */
    data class ReadFailed(val error: AppError) : AddLessonStep

    /** Sent to the parent. [extracted] false: "Mình chưa đọc được, mình đã gửi ảnh cho anh/chị xem." */
    data class Sent(val title: String, val itemCount: Int, val extracted: Boolean) : AddLessonStep
}

object AddLessonLimits {
    const val MAX_PAGES = 4
    const val MAX_UNREADABLE = 2
}

data class AddLessonUiState(
    val profile: KidProfile? = null,
    val lessonId: String? = null,
    val step: AddLessonStep = AddLessonStep.Capture,
    val pages: List<File> = emptyList(),
    /** True while a short action runs (saving a photo). Screens disable buttons. */
    val busy: Boolean = false,
    /** A short error on the current step (for example a photo that could not be saved). */
    val error: AppError? = null,
)

interface AddLessonActions {
    /** A new page photo (in Capture or Unreadable). Ignored when there are already MAX_PAGES pages. */
    fun onPage(file: File)
    fun onRemovePage(index: Int)

    /** "Xong": at least one page. Starts reading. */
    fun onPagesDone()

    /** After ReadFailed: read again. */
    fun onRetry()

    /** After ReadFailed: send the photos to the parent without AI content. */
    fun onSendWithoutReading()

    /** The child leaves before Sent: the DRAFT and its photos are deleted. After Sent it does nothing. */
    fun onCancel()
    fun onDismissError()
}

// ---------- Review session (child) ----------

/**
 * The result of one card in a session.
 * Schedule (ReviewScheduler.next, §18): only FIRST_TRY counts as correct. AFTER_HINT and SHOWN_ANSWER count
 * as wrong (they set everWrong, and a wrong 3rd review adds one more day). NOT_GRADED and SKIPPED do not
 * change the card.
 */
enum class CardOutcome {
    /** Right at the first answer. */
    FIRST_TRY,

    /** Right at the second answer, after the hint. */
    AFTER_HINT,

    /** Wrong (or "Mình chưa nhớ") twice: the app shows the answer and the quote. */
    SHOWN_ANSWER,

    /** Claude could not grade: the app shows the answer and the quote. */
    NOT_GRADED,

    /** Grading failed (network) and the child skipped the card. */
    SKIPPED,
}

sealed interface ReviewStep {
    data object Loading : ReviewStep

    /** No cards for this opening. No session row is made. */
    data object NothingDue : ReviewStep

    /**
     * Ask the question. Input: voice (SpeechInput), typing, or "Mình chưa nhớ".
     * A choice card (`{chon:}`, §19) shows option buttons instead of voice and typing.
     * Second try: [hint] is the item hint and [message] is the grader's message (null after "Mình chưa nhớ").
     * [wrongChoice]: the option the child tapped on the first try of a choice card. The screen greys it out.
     */
    data class Ask(val itemId: String, val hint: String?, val message: String?, val wrongChoice: String? = null) :
        ReviewStep

    /** "Mình nghe được: …": the child checks the speech text before grading (same rule as M1). */
    data class Heard(val itemId: String, val text: String) : ReviewStep

    data class Grading(val itemId: String) : ReviewStep

    /** Grading failed: "Thử lại" (same answer again) or "Bỏ qua câu này". */
    data class GradeFailed(val itemId: String, val error: AppError) : ReviewStep

    /**
     * The card is done. [message] is the grader's message, or a fixed text.
     * SHOWN_ANSWER and NOT_GRADED: the screen also shows the item's answer and sourceQuote.
     * [explainRequested]: false shows the "🙋 Nhờ anh/chị giải thích" button. True (after
     * [ReviewActions.onAskExplain] saved the request) shows "✅ Mình đã nhắn anh/chị rồi…" instead.
     */
    data class Feedback(
        val itemId: String,
        val outcome: CardOutcome,
        val message: String,
        val explainRequested: Boolean = false,
    ) : ReviewStep

    /** The session is saved as completed when this step shows. "Xong" only leaves the screen. */
    data class Summary(val summary: ReviewSummary) : ReviewStep
}

data class ReviewSummary(
    val total: Int,
    val firstTry: Int,
    val afterHint: Int,
    val shownAnswer: Int,
    /** NOT_GRADED + SKIPPED. */
    val notGraded: Int,
)

object ReviewLimits {
    /** Cards per session: about 3–5 minutes. */
    const val MAX_CARDS = 5
}

data class ReviewUiState(
    val profile: KidProfile? = null,
    val sessionId: String? = null,
    val step: ReviewStep = ReviewStep.Loading,
    /** The cards of this session, in order. */
    val entries: List<ReviewEntry> = emptyList(),
    /** 0-based index of the current card in [entries]. */
    val index: Int = 0,
    val busy: Boolean = false,
    /** M4: set on Summary when this was the child's first finished session today. */
    val celebration: StreakCelebration? = null,
)

interface ReviewActions {
    /** The final speech text from SpeechInput. Blank text is ignored. Ask → Heard. */
    fun onHeard(text: String)

    /** "Đúng rồi" on Heard: grade the heard text. */
    fun onConfirmHeard()

    /** "Nói lại" on Heard: back to Ask (the hint stays). */
    fun onSpeakAgain()

    /** A typed answer. No Heard step: the child typed it. Blank text is ignored. */
    fun onTyped(text: String)

    /**
     * A tap on an option of a choice card (§19). Source CHOICE, graded on the tablet, never by the AI.
     * Right → CORRECT. Wrong → the hint and a second try (the option is greyed out), then the answer.
     * A tap on the greyed option does nothing.
     */
    fun onChoice(option: String)

    /** "Mình chưa nhớ": first time → Ask with the hint; second time → Feedback SHOWN_ANSWER. No AI call. */
    fun onDontKnow()
    fun onRetryGrade()

    /** After GradeFailed: Feedback SKIPPED is not shown; go to the next card (or Summary). */
    fun onSkip()

    /** From Feedback: next card, or Summary after the last one. */
    fun onNext()

    /**
     * "🙋 Nhờ anh/chị giải thích" on Feedback: saves a REVIEW_EXPLAIN request for this card
     * (ReviewRepository.requestExplain). The Leitner schedule does not change, and "Câu tiếp theo" still works.
     * A second tap does nothing. After an error the button stays, so the child can tap again.
     */
    fun onAskExplain()
}
