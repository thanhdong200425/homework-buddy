package com.dong.homeworkbuddy.feature.parent

import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.sync.SyncNotice
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.help.ParentStats
import com.dong.homeworkbuddy.feature.review.Lesson
import com.dong.homeworkbuddy.feature.review.LessonSummary
import com.dong.homeworkbuddy.feature.review.ReviewItemDraft
import java.time.Instant

// Parent mode (M2.3): the screens read ParentUiState and call ParentActions. ParentViewModel implements it.

sealed interface ParentStep {
    data object Loading : ParentStep

    /** No PIN yet: the parent chooses one (4–6 digits, typed twice). */
    data object SetPin : ParentStep

    data object EnterPin : ParentStep

    /** 5 wrong PINs: locked until [until]. */
    data class Locked(val until: Instant) : ParentStep

    /** Open requests, stats, and links to profiles and the AI log. */
    data object Home : ParentStep

    data class HelpDetail(val requestId: String) : ParentStep

    data object Profiles : ParentStep

    data object AiLog : ParentStep

    /** M3: one lesson that waits for approval. */
    data class LessonDetail(val lessonId: String) : ParentStep
}

data class HelpRequestSummary(
    val id: String,
    val nickname: String,
    val reason: HelpReason,
    /** The question label, for example "Bài 2a". Null for a page-level request. */
    val label: String?,
    /** "Toán", "Tiếng Việt" or "Bài tập". Null for a page-level request. */
    val subject: String?,
    val createdAt: Instant,
)

data class ParentUiState(
    val step: ParentStep = ParentStep.Loading,
    /** Shown under the PIN field, for example "Sai mã PIN, còn 3 lần thử." Null when none. */
    val pinMessage: String? = null,
    val openRequests: List<HelpRequestSummary> = emptyList(),
    val detail: HelpRequestDetail? = null,
    val stats: ParentStats? = null,
    val profiles: List<KidProfile> = emptyList(),
    val aiLog: List<AiCallRecord> = emptyList(),
    val busy: Boolean = false,
    /** A short info line, for example "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé." */
    val message: String? = null,
    /**
     * Set when the parent taps "Đúng" on a calculation that the code knows is wrong.
     * The screen asks: "Phép tính này sai (đúng là 45). Anh/chị vẫn chấm Đúng?"
     */
    val wrongMathWarning: WrongMathWarning? = null,
    /** M3: lessons that wait for approval (all children), newest first. Shown on Home. */
    val pendingLessons: List<LessonSummary> = emptyList(),
    /** M3: the lesson open in LessonDetail. Null on other steps. */
    val lessonEditor: LessonEditor? = null,
    /**
     * v2: notes the parent has not closed yet, oldest first. Shown on Home.
     * For example "Bài này đã được xử lý trên web" when the web decided first.
     */
    val notices: List<SyncNotice> = emptyList(),
)

/**
 * M3: what the parent sees and edits for one lesson.
 * The screen keeps the edits in its own state and sends the full list with [ParentActions.onApproveLesson].
 * [version] grows after "Đọc lại" (new items from Claude): the screen then drops its local edits.
 */
data class LessonEditor(
    val lesson: Lesson,
    val profile: KidProfile,
    val items: List<ReviewItemDraft>,
    val version: Int,
)

/** [shownAnswer] is the child's line ("27 + 18 = 35"), [expected] the right value for the blank ("45"). */
data class WrongMathWarning(val requestId: String, val shownAnswer: String, val expected: String)

interface ParentActions {
    /** First time: [pin] and [confirm] must match and be 4–6 digits. */
    fun onSetPin(pin: String, confirm: String)
    fun onEnterPin(pin: String)
    fun onOpenHelp(requestId: String)

    // v2: every decision (Đúng, Sai, chấm lại, Đã xem, approve, reject, profile) goes to the server first.
    // The tablet changes its data only from the server's answer. No network → a message, nothing changes.

    /**
     * The child's answer is right: question CORRECT, outcome BY_PARENT, request RESOLVED.
     * For a calculation that ArithmeticChecker finds wrong, it only sets [ParentUiState.wrongMathWarning].
     */
    fun onMarkCorrect(requestId: String)

    /** The parent saw the warning and still marks the calculation right. */
    fun onConfirmMarkCorrect(requestId: String)

    /** The parent closed the warning: nothing is saved. */
    fun onCancelMarkCorrect()

    /** The child's answer is wrong: question INCORRECT with [note] for the child, request RESOLVED. */
    fun onMarkWrong(requestId: String, note: String)

    /**
     * The parent types what the child really wrote, and the server grades it again (help.regrade).
     * Math types: [answer] is the number (or sign) for the blank. Other types: the full answer text.
     * CORRECT / INCORRECT → saved and RESOLVED. CANNOT_GRADE or an error → stays open with a message.
     */
    fun onRegrade(requestId: String, answer: String)

    /** A page-level request (no question): the parent has seen it. RESOLVED with [note]. */
    fun onResolvePage(requestId: String, note: String)
    fun onOpenProfiles()
    fun onSaveProfile(profile: KidProfile)
    fun onOpenAiLog()

    /** Back inside parent mode: detail/profiles/log → Home. Home → the caller closes parent mode. */
    fun onBack()
    fun onDismissMessage()

    /** v2: the parent closed one note of [ParentUiState.notices]. It does not show again. */
    fun onDismissNotice(noticeId: String)

    // ---------- M3: lessons ----------

    fun onOpenLesson(lessonId: String)

    /**
     * Saves the parent's version and makes the lesson READY. Items with a blank question or answer are dropped.
     * No item left → stays open with a message ("Bài cần ít nhất 1 câu hỏi có đáp án.").
     * Done → Home, and the lesson leaves the list.
     */
    fun onApproveLesson(lessonId: String, title: String, subject: Subject, items: List<ReviewItemDraft>)

    /** The lesson is not used for review. → Home. */
    fun onRejectLesson(lessonId: String)

    /**
     * "Đọc lại": Claude reads the pages again (one AI call). New items replace the drafts and
     * [LessonEditor.version] grows. Unreadable or an error → stays with a message, items unchanged.
     */
    fun onRereadLesson(lessonId: String)
}
