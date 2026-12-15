package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.entities.KidLook
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import java.io.File
import java.time.Instant

// The contract for the "check homework" flow (M1). Three parts are built against it:
// - data: RoomCheckRepository (implements CheckRepository)
// - logic: CheckFlowViewModel (implements CheckActions, exposes CheckUiState + CheckEvent)
// - ui: the screens (read CheckUiState, call CheckActions)
// Change this file only on purpose: all three parts depend on it.

data class KidProfile(
    val id: String,
    val nickname: String,
    val grade: Int,
    /** The child's friend and color. Null until the child picks them (server/CONTRACT.md §20). */
    val look: KidLook? = null,
)

enum class PhotoKind { TASK, ANSWER, FIX }

enum class QuestionStatus {
    /** Claude read it. Not graded yet. Only a parent reopen ("App đọc sai bài em") shows it on Confirm. */
    READ,

    /**
     * Ready to grade. After a read the app sets it at once (the child no longer confirms every question).
     * After a parent reopen, the child confirmed the text. Not graded yet.
     */
    CONFIRMED,
    CORRECT,
    INCORRECT,

    /** The app cannot finish this question. An adult must look (M2 sends Telegram). */
    NEEDS_HELP,
}

/** How the child got a question right. From the idea file: right at once, after a hint, after more help. */
enum class Outcome { FIRST_TRY, AFTER_HINT, AFTER_GUIDANCE, BY_PARENT }

enum class AttemptSource { PHOTO, KEYPAD }

/** Why a question needs an adult. M2 sends it in the Telegram message and shows it in parent mode. */
enum class HelpReason {
    CANNOT_GRADE,
    TOO_MANY_TRIES,
    KID_ASKED,
    UNREADABLE,

    /**
     * "Nhờ anh/chị giải thích" on a review card (server/CONTRACT.md §16). The request has reviewItemId and
     * reviewSessionId, and no sessionId or questionId. The parent answers it on the web only.
     */
    REVIEW_EXPLAIN,
}

data class CheckSession(val id: String, val profileId: String, val startedAt: Instant, val completedAt: Instant?)

data class CheckQuestion(
    val id: String,
    val sessionId: String,
    /** 0-based order in the session. */
    val index: Int,
    val label: String,
    val type: QuestionType,
    val taskText: String,
    /** The reading passage of the page, "" if none. The same for all questions of one read. */
    val passageText: String,
    /** What Claude read, as one text: the answer lines joined with "\n". */
    val readAnswer: String,
    /** What Claude read for math types. All "" for other types. */
    val math: MathItem,
    val unsure: List<String>,
    /** The text the child confirmed or fixed. Null until confirmed. Grading uses this, never [readAnswer]. */
    val confirmedAnswer: String?,
    /** For math types: the numbers the child confirmed or fixed. Null until confirmed. */
    val confirmedMath: MathItem?,
    /** True when the child said "this is not what I wrote" and fixed it. Shows how often reading fails. */
    val readFixedByKid: Boolean,
    val status: QuestionStatus,
    val outcome: Outcome?,
    /** How many hints the child has seen: 0 to 3. The first hint shows at once after INCORRECT. */
    val helpLevel: Int,
    /** 3 hints, gentle to direct. Empty unless INCORRECT. For pure math they come from [MathHints]. */
    val hints: List<String>,
    /** Short message from grading, for the child. "" before grading. */
    val messageForKid: String,
    /** Wrong answers after the first grading (fix attempts that were still wrong). */
    val wrongAttempts: Int,
)

data class SessionSummary(
    val total: Int,
    val firstTry: Int,
    val afterHint: Int,
    val afterGuidance: Int,
    val needsHelp: Int,
)

/** Storage for the flow. The real one uses Room and files in filesDir. Tests use a fake. */
interface CheckRepository {
    suspend fun profiles(): List<KidProfile>

    /**
     * Makes sure the tablet has profiles. v2: asks the server first (a reinstall gets the same profiles
     * back); creates the two sample profiles ("Bé lớp 2", "Bé lớp 4") only on a real first install.
     * An error (server not reachable) means: nothing was created, try again later.
     */
    suspend fun ensureSampleProfiles(): AppResult<Unit>

    suspend fun profile(id: String): KidProfile?

    /** Parent mode (M2): changes the nickname and the grade of an existing profile. */
    suspend fun updateProfile(profile: KidProfile)

    suspend fun startSession(profileId: String): CheckSession

    /** Copies [source] to `filesDir/photos/<sessionId>/<photoId>.jpg` and saves it. Errors are values. */
    suspend fun savePhoto(sessionId: String, kind: PhotoKind, source: File): AppResult<File>

    suspend fun photos(sessionId: String, kind: PhotoKind): List<File>

    /** Replaces the session's questions with new ones from [result], all with status READ. */
    suspend fun saveReadResult(sessionId: String, result: ReadResult): List<CheckQuestion>

    suspend fun updateQuestion(question: CheckQuestion)

    suspend fun addAttempt(questionId: String, answer: String, source: AttemptSource, correct: Boolean?)

    suspend fun questions(sessionId: String): List<CheckQuestion>

    suspend fun completeSession(sessionId: String, at: Instant)
}

/** Turns a photo file into an image for Claude. Wraps ImagePreparer so tests can fake it. */
fun interface ImagePrep {
    suspend fun prepare(file: File): AppResult<PreparedImage>
}

/** Asks an adult for help. M1 uses a no-op; M2 saves a HelpRequest and sends Telegram. */
fun interface HelpRequester {
    /** [sessionId] is null only when there is no session yet. [questionId] is null for a page-level request. */
    suspend fun requestHelp(profileId: String, sessionId: String?, questionId: String?, reason: HelpReason)
}

sealed interface CheckStep {
    data object CaptureTask : CheckStep

    data object CaptureAnswer : CheckStep

    /** Claude is reading the photos. */
    data object Reading : CheckStep

    /** Reading failed: show [error] with "Thử lại" and "Gọi anh/chị". */
    data class ReadFailed(val error: AppError) : CheckStep

    /** The photo could not be read (UNREADABLE or no question found). Ask for a new answer photo. */
    data class Unreadable(val attempts: Int) : CheckStep

    /**
     * The child checks the text of one question: "App đọc được: ...".
     * Only after a parent reopen ("App đọc sai bài em"). A normal read goes straight to grading.
     */
    data class Confirm(val questionId: String) : CheckStep

    /** Camera for one question: a new photo of the fixed answer (or a clearer photo). */
    data class RetakeOne(val questionId: String) : CheckStep

    /** Grading all confirmed questions. */
    data object Grading : CheckStep

    /**
     * After the first grading: the child checks what the app read for one question that was graded wrong,
     * or graded right with unsure words. The screen shows no ✅ / ❌, so the child cannot tell which.
     */
    data class Recheck(val questionId: String, val position: Int, val total: Int) : CheckStep

    /** List of all questions with ✅ / ❌ / ❓. */
    data object Results : CheckStep

    /** One INCORRECT question: message, hints, and the fix input (number pad or retake). */
    data class Fix(val questionId: String) : CheckStep

    data class Summary(val summary: SessionSummary) : CheckStep
}

data class CheckUiState(
    val profile: KidProfile? = null,
    val sessionId: String? = null,
    val step: CheckStep = CheckStep.CaptureTask,
    val taskPhotos: List<File> = emptyList(),
    val answerPhotos: List<File> = emptyList(),
    /** The newest retake photo of each question (question id → file). Confirm shows it instead of the pages. */
    val fixPhotos: Map<String, File> = emptyMap(),
    val questions: List<CheckQuestion> = emptyList(),
    /** True while a short action runs (saving a photo, grading one fix). Screens disable buttons. */
    val busy: Boolean = false,
    /** A short error to show on the current step (for example a failed grading). Null when none. */
    val error: AppError? = null,
    /** M4: set on Summary when this was the child's first finished session today. */
    val celebration: StreakCelebration? = null,
    /** Why the parent PIN for "App đọc sai bài em" did not work. Null when there is nothing to say. */
    val pinMessage: String? = null,
)

sealed interface CheckEvent {
    /** Show the popup: "Câu này mình chưa chấm được. Em gọi anh/chị nhé!" */
    data class ShowHelpPopup(val questionId: String?) : CheckEvent
}

/** Everything the screens can ask the flow to do. CheckFlowViewModel implements it. */
interface CheckActions {
    fun onTaskPhoto(file: File)
    fun onAnswerPhoto(file: File)
    fun onRemovePhoto(kind: PhotoKind, index: Int)

    /** The child finished the task pages (zero pages is allowed: some tasks are only in the notebook). */
    fun onTaskDone()

    /** The child finished the answer pages (at least one). Starts reading. */
    fun onAnswerDone()
    fun onRetryRead()

    /** "Đúng rồi": the text is what the child wrote. */
    fun onConfirmCorrect(questionId: String)

    /** The child fixed the numbers that the app read wrong (math types only). */
    fun onConfirmEditMath(questionId: String, math: MathItem)

    /** "Đúng rồi" on Recheck: the read text is what the child wrote. The grade stays. */
    fun onRecheckOk(questionId: String)

    /** "Chụp lại" (Confirm, Fix) or "Đọc sai, chụp lại" (Recheck): open the camera for this one question. */
    fun onRetake(questionId: String)

    /**
     * A new photo for one question. From Confirm or Fix: reads it again, then asks to confirm.
     * From Recheck: reads it again and grades it at once as a first grading.
     */
    fun onRetakePhoto(questionId: String, file: File)

    /** Leaves the camera for one question without a new photo: back to Confirm, Recheck or Results. */
    fun onCancelRetake(questionId: String)

    /**
     * "Gọi anh/chị". With a question id: that question becomes NEEDS_HELP.
     * With null on a grading error: every question not graded yet becomes NEEDS_HELP, then Results.
     */
    fun onCallParent(questionId: String?)

    /** Hides the current error message. */
    fun onDismissError()
    fun onRetryGrade()
    fun onOpenFix(questionId: String)
    fun onMoreHint(questionId: String)

    /**
     * A new answer typed on the number pad, for math types. Checked at once by ArithmeticChecker.
     * When the code cannot check it, AI grades it, so the child always gets an answer.
     */
    fun onMathFix(questionId: String, answer: String)

    /**
     * "App đọc sai bài em" on Fix: checks the parent [pin]. When it is right, the INCORRECT question goes back
     * to Confirm, and its next grading counts as a first grading. Otherwise [CheckUiState.pinMessage] says why.
     */
    fun onReopenRead(questionId: String, pin: String)

    /** Hides [CheckUiState.pinMessage] (the PIN box was closed). */
    fun onDismissPinMessage()
    fun onBackToResults()

    /** Ends the session and shows the summary. */
    fun onFinish()
}
