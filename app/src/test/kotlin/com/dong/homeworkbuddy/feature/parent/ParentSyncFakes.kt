package com.dong.homeworkbuddy.feature.parent

import com.dong.homeworkbuddy.core.ai.ExtractedItem
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.LessonAi
import com.dong.homeworkbuddy.core.ai.LessonExtract
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.ReviewGrade
import com.dong.homeworkbuddy.core.ai.ReviewGradeInput
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.sync.Change
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.ChangeSink
import com.dong.homeworkbuddy.core.sync.DecidedStatus
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.core.sync.DecisionAnswer
import com.dong.homeworkbuddy.core.sync.DecisionSender
import com.dong.homeworkbuddy.core.sync.PatchStatus
import com.dong.homeworkbuddy.core.sync.QuestionPatch
import com.dong.homeworkbuddy.core.sync.ReviewItemDto
import com.dong.homeworkbuddy.core.sync.SyncNotice
import com.dong.homeworkbuddy.core.sync.SyncNoticeStore
import com.dong.homeworkbuddy.core.sync.patched
import com.dong.homeworkbuddy.feature.check.FakeCheckRepository
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.Outcome
import com.dong.homeworkbuddy.feature.help.FakeHelpRepository
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.review.FakeLessonRepository
import com.dong.homeworkbuddy.feature.review.ReviewItemDraft
import java.time.Instant

/**
 * A server for decisions: records each one and answers like server/CONTRACT.md §7.
 * [answers] (when not empty) are used first, in order. Else the answer is made from the decision.
 */
class FakeDecisionSender(private val now: () -> Instant) : DecisionSender {
    val sent = mutableListOf<Decision>()
    val answers = ArrayDeque<AppResult<DecisionAnswer>>()

    /** The question of each help request on the "server". */
    var questionOf: (String) -> String? = { "q0" }

    override suspend fun decide(decision: Decision): AppResult<DecisionAnswer> {
        sent += decision
        return answers.removeFirstOrNull() ?: AppResult.Ok(applied(changeFor(decision)))
    }

    fun applied(change: Change, seq: Long = sent.size.toLong()) = DecisionAnswer(
        applied = true,
        change = ChangeEntry(seq, sent.lastOrNull()?.decisionId ?: "d", change),
        message = null,
    )

    private fun changeFor(decision: Decision): Change {
        val at = now().toEpochMilli()
        return when (decision) {
            is Decision.HelpCorrect -> Change.HelpResolved(
                helpId = decision.helpId,
                questionId = questionOf(decision.helpId),
                note = "",
                resolvedAt = at,
                questionPatch = QuestionPatch(
                    PatchStatus.CORRECT,
                    Outcome.BY_PARENT,
                    null,
                    null,
                    KID_CORRECT,
                    emptyList(),
                ),
            )

            is Decision.HelpWrong -> Change.HelpResolved(
                helpId = decision.helpId,
                questionId = questionOf(decision.helpId),
                note = decision.note,
                resolvedAt = at,
                questionPatch = QuestionPatch(
                    PatchStatus.INCORRECT,
                    null,
                    null,
                    null,
                    decision.note.ifEmpty { KID_WRONG },
                    emptyList(),
                ),
            )

            is Decision.HelpResolvePage -> Change.HelpResolved(decision.helpId, null, decision.note, at, null)

            is Decision.HelpRegrade -> error("tests queue the regrade answer")

            is Decision.LessonApprove -> Change.LessonDecided(
                lessonId = decision.lessonId,
                status = DecidedStatus.READY,
                title = decision.title,
                subject = decision.subject,
                reviewedAt = at,
                items = decision.items.mapIndexed { index, item ->
                    ReviewItemDto(
                        id = item.id ?: "srv-$index",
                        lessonId = decision.lessonId,
                        profileId = "kid-2",
                        position = index,
                        question = item.question,
                        answer = item.answer,
                        hint = item.hint,
                        criteria = item.criteria,
                        sourceQuote = item.sourceQuote,
                        origin = item.origin,
                        box = 1,
                        dueDate = null,
                        lastResultCorrect = null,
                        createdOrder = at * 1000 + index,
                    )
                },
            )

            is Decision.LessonReject -> Change.LessonDecided(
                decision.lessonId,
                DecidedStatus.REJECTED,
                "",
                Subject.KHAC,
                at,
                emptyList(),
            )

            is Decision.ProfileUpdate -> Change.ProfileUpdated(decision.profileId, decision.nickname, decision.grade)

            is Decision.RewardUse -> Change.RewardUsed(decision.grantId, at)

            is Decision.ProfileLook -> Change.ProfileLookSet(decision.profileId, decision.animal, decision.color)
        }
    }

    companion object {
        const val KID_CORRECT = "Anh/chị đã xem: em làm đúng rồi!"
        const val KID_WRONG = "Anh/chị đã xem: câu này chưa đúng."
    }
}

/**
 * Applies changes to the fake repositories with the same rules as RoomSyncStore:
 * help only while OPEN (question patch + RESOLVED), lessons only while PENDING_REVIEW.
 * [sentBeforeEachApply] holds how many decisions were sent when each change was applied.
 */
class FakeChangeSink(
    private val help: FakeHelpRepository,
    private val check: FakeCheckRepository,
    private val lessons: FakeLessonRepository,
    private val sender: FakeDecisionSender,
) : ChangeSink {
    val applied = mutableListOf<ChangeEntry>()
    val sentBeforeEachApply = mutableListOf<Int>()

    override suspend fun apply(entry: ChangeEntry) {
        applied += entry
        sentBeforeEachApply += sender.sent.size
        when (val change = entry.change) {
            is Change.HelpResolved -> {
                if (help.get(change.helpId)?.status != HelpStatus.OPEN) return
                val patch = change.questionPatch
                val questionId = change.questionId
                if (patch != null && questionId != null) {
                    val question = runCatching { check.question(questionId) }.getOrNull()
                    question?.let { check.updateQuestion(it.patched(patch)) }
                }
                help.resolve(change.helpId, change.note, Instant.ofEpochMilli(change.resolvedAt))
            }

            is Change.LessonDecided -> {
                val at = Instant.ofEpochMilli(change.reviewedAt)
                if (change.status == DecidedStatus.READY) {
                    lessons.approve(
                        change.lessonId,
                        change.title,
                        change.subject,
                        change.items.map {
                            ReviewItemDraft(it.question, it.answer, it.hint, it.criteria, it.sourceQuote, it.origin)
                        },
                        at,
                    )
                } else {
                    lessons.reject(change.lessonId, at)
                }
            }

            is Change.ProfileUpdated -> check.updateProfile(KidProfile(change.profileId, change.nickname, change.grade))

            // Parent mode does not show the child's look. LookViewModelTest has its own sink.
            // Parent mode does not show rewards. RewardsViewModelTest has its own sink.
            is Change.ProfileLookSet,
            is Change.PinSet,
            is Change.RewardEarned,
            is Change.RewardUsed,
            is Change.ReviewItemManaged,
            is Change.ReviewVariantsChanged,
            -> Unit
        }
    }
}

class FakeSyncNotices : SyncNoticeStore {
    val notices = mutableListOf<SyncNotice>()
    val seen = mutableSetOf<String>()

    override suspend fun add(text: String, at: Instant) {
        notices += SyncNotice("n${notices.size + 1}", text, at)
    }

    override suspend fun unseen(): List<SyncNotice> = notices.filter { it.id !in seen }

    override suspend fun markSeen(id: String) {
        seen += id
    }
}

class FakeParentSync : ParentSync {
    var calls = 0
    var onSync: suspend () -> Unit = {}

    override suspend fun syncNow() {
        calls++
        onSync()
    }
}

/** A [LessonAi] with the v2 signature: the next queued extract, and a record of each call. */
class FakeExtractAi : LessonAi {
    data class Call(val lessonId: String, val photoIds: List<String>, val grade: Int)

    val calls = mutableListOf<Call>()
    val extracts = ArrayDeque<AppResult<LessonExtract>>()

    override suspend fun extractLesson(
        lessonId: String,
        pages: List<PreparedImage>,
        grade: Int,
    ): AppResult<LessonExtract> {
        calls += Call(lessonId, pages.map { it.photoId }, grade)
        return extracts.removeFirstOrNull() ?: error("FakeExtractAi has no extract left")
    }

    override suspend fun gradeReview(input: ReviewGradeInput): AppResult<ReviewGrade> = error("not used in parent mode")

    companion object {
        const val SOURCE_TEXT = "Bài 1: Cây bàng\nMùa thu, lá bàng chuyển sang màu đỏ."

        fun item(id: String, question: String = "Lá bàng mùa thu có màu gì?") = ExtractedItem(
            question = question,
            answer = "Màu đỏ.",
            hint = "Đoạn nói về mùa thu.",
            criteria = "Nói được màu đỏ.",
            sourceQuote = "Mùa thu, lá bàng chuyển sang màu đỏ.",
            origin = ReviewOrigin.GENERATED,
            id = id,
        )

        fun extract(
            items: List<ExtractedItem>,
            quality: ImageQuality = ImageQuality.CLEAR,
            sourceText: String = SOURCE_TEXT,
        ) = LessonExtract(quality, Subject.TIENG_VIET, "Bài 1: Cây bàng", sourceText, items)
    }
}
