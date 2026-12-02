@file:OptIn(ExperimentalSerializationApi::class)

package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.feature.check.Outcome
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonElement

// The sync, decision and bootstrap shapes of server/src/shared/api.ts. Field names, enum values and
// nullability must be the same as there. `kind` is the type field of Decision and Change.

/**
 * The Json for every sync body. SyncApi encodes and decodes with it, and Backend only moves JsonElement.
 * Why our own Json: nullable fields like PushRow.row must always be written ("row": null), and an
 * optional field like DecisionItem.id must be left out when null. This must not depend on the Json
 * settings of the Backend implementation.
 */
val SyncJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = false
}

// ---------- Push ----------

/**
 * One outbox entry. [op] "U": [row] is the full SQLite row (values as stored, plus `_rowid`).
 * [op] "D": [row] is JSON null. review_items rows are the whole row too (the server adopts v1 items with it,
 * server/CONTRACT.md §6). An older app sent only id + box + dueDate + lastResultCorrect + `_rowid`.
 * [row] is a JsonElement (an object or JsonNull) so it is always written, also when it is null.
 */
@Serializable
data class PushRow(val table: String, val id: String, val op: String, val seq: Long, val row: JsonElement)

@Serializable
data class PushRequest(val installId: String, val appVersion: String, val rows: List<PushRow>)

/** Keys `${table}:${id}:${seq}` of the rows the server stored or ignored on purpose. */
@Serializable
data class PushAnswer(val acked: List<String>)

fun ackKey(table: String, id: String, seq: Long): String = "$table:$id:$seq"

// ---------- Changes (pull, decision answers) ----------

@Serializable
enum class DecidedStatus { READY, REJECTED }

@Serializable
enum class PatchStatus { CORRECT, INCORRECT }

/** The fields of a tablet question that a help decision changes. Null confirmed* = keep the tablet's value. */
@Serializable
data class QuestionPatch(
    val status: PatchStatus,
    val outcome: Outcome?,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val confirmedAnswer: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val confirmedMath: MathItem? = null,
    val messageForKid: String,
    val hints: List<String>,
)

/**
 * The review queue state of one item (server/CONTRACT.md §17).
 * - [retired]: the item never comes in a review session again. Its history stays.
 * - A skip is pending while [skipRevision] > [skippedRevision]. The child's next session uses it.
 * - [retiredByParent] (§18): the parent retired it on the web, so it is never a bonus card.
 *   Missing from an older server, so the default is false.
 */
@Serializable
data class ReviewQueueState(
    val itemId: String,
    val retired: Boolean,
    val skipRevision: Int,
    val skippedRevision: Int,
    val retiredByParent: Boolean = false,
)

/**
 * One READY variant of a review item (server/CONTRACT.md §18.2). Only READY variants reach the tablet.
 * [itemId] is the root review item. [position]: 1, 2, 3 in creation order.
 */
@Serializable
data class ReviewVariantDto(
    val id: String,
    val itemId: String,
    val position: Int,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
)

/** A review item as the tablet stores it after approval (ids from the server). */
@Serializable
data class ReviewItemDto(
    val id: String,
    val lessonId: String,
    val profileId: String,
    val position: Int,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
    val sourceQuote: String,
    val origin: ReviewOrigin,
    val box: Int,
    /** Vietnam date as epoch day (same as the Room column). Null = not scheduled. */
    val dueDate: Long?,
    val lastResultCorrect: Boolean?,
    val createdOrder: Long,
    /**
     * SIMILAR items: the id of the item it was made from (an item of the same lesson). Null = no group.
     * Missing in change_feed rows written before server/CONTRACT.md §16, so the default is null.
     */
    val similarOf: String? = null,
    val queue: ReviewQueueState? = null,
    /** §18: true after a wrong answer. Missing from an older server: false. */
    val everWrong: Boolean = false,
    /** §18: Vietnam date as epoch day of the bonus review. Null = never (also when missing). */
    val bonusDate: Long? = null,
)

/**
 * An earned reward as the tablet stores it (server/CONTRACT.md §15). Bootstrap sends these.
 * emoji, title and streakDays are a copy from the moment the child earned it.
 */
@Serializable
data class RewardGrantDto(
    val grantId: String,
    val profileId: String,
    val emoji: String,
    val title: String,
    val streakDays: Int,
    /** Vietnam date as epoch day: the day the streak reached [streakDays]. */
    val earnedOn: Long,
    /** Epoch millis: when the server made the grant. */
    val earnedAt: Long,
    /** Epoch millis. Null = not used yet. */
    val usedAt: Long?,
)

/** One applied decision (change_feed.payload). */
@Serializable
@JsonClassDiscriminator("kind")
sealed interface Change {
    @Serializable
    @SerialName("LESSON_DECIDED")
    data class LessonDecided(
        val lessonId: String,
        val status: DecidedStatus,
        val title: String,
        val subject: Subject,
        /** Epoch millis. */
        val reviewedAt: Long,
        /** Empty when REJECTED. */
        val items: List<ReviewItemDto>,
    ) : Change

    @Serializable
    @SerialName("HELP_RESOLVED")
    data class HelpResolved(
        val helpId: String,
        val questionId: String?,
        val note: String,
        /** Epoch millis. */
        val resolvedAt: Long,
        /** Null for a page-level request (no question) and for a REVIEW_EXPLAIN request. */
        val questionPatch: QuestionPatch?,
    ) : Change

    @Serializable
    @SerialName("PROFILE_UPDATED")
    data class ProfileUpdated(val profileId: String, val nickname: String, val grade: Int) : Change

    /** The child picked a friend and a color (server/CONTRACT.md §20). */
    @Serializable
    @SerialName("PROFILE_LOOK_SET")
    data class ProfileLookSet(val profileId: String, val animal: KidAnimal, val color: KidColor) : Change

    /** [salt] and [hash] are null after this tablet pulled past it once. */
    @Serializable
    @SerialName("PIN_SET")
    data class PinSet(val salt: String?, val hash: String?, val iterations: Int) : Change

    /** The server made a grant after a push (source "server"). The fields of [RewardGrantDto] without usedAt. */
    @Serializable
    @SerialName("REWARD_EARNED")
    data class RewardEarned(
        val grantId: String,
        val profileId: String,
        val emoji: String,
        val title: String,
        val streakDays: Int,
        /** Vietnam date as epoch day. */
        val earnedOn: Long,
        /** Epoch millis. */
        val earnedAt: Long,
    ) : Change

    /** The child used a reward (the reward.use decision). */
    @Serializable
    @SerialName("REWARD_USED")
    data class RewardUsed(
        val grantId: String,
        /** Epoch millis. */
        val usedAt: Long,
    ) : Change

    @Serializable
    @SerialName("REVIEW_ITEM_MANAGED")
    data class ReviewItemManaged(val queue: ReviewQueueState) : Change

    /**
     * §18: [variants] are now ALL the READY variants of [itemId], by position (replace, not add).
     * The server sends it only when the pull has `variants=1` (or `restore`).
     */
    @Serializable
    @SerialName("REVIEW_VARIANTS_CHANGED")
    data class ReviewVariantsChanged(val itemId: String, val variants: List<ReviewVariantDto>) : Change
}

@Serializable
data class ChangeEntry(val seq: Long, val decisionId: String, val change: Change)

/**
 * [reviewQueue] and [reviewVariants] come only with `reviewQueue=restore` / `variants=restore`, on the
 * last page. [reviewVariants] = all READY variants of READY lessons (§18.2).
 */
@Serializable
data class PullAnswer(
    val changes: List<ChangeEntry>,
    val cursor: Long,
    val reviewQueue: List<ReviewQueueState>? = null,
    val reviewVariants: List<ReviewVariantDto>? = null,
)

// ---------- Decisions ----------

/**
 * The final item list of an approval. [id] = the server's draft item id, or null for a new item.
 * [similarOf]: the server schema has it as optional, NOT nullable, so a null must never be written.
 * The tablet's own approval never sets it (similar items are made and approved on the web only).
 */
@Serializable
data class DecisionItem(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val id: String? = null,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
    val sourceQuote: String,
    val origin: ReviewOrigin,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val similarOf: String? = null,
)

/**
 * A decision made on the tablet (POST /api/device/decisions): by the parent, or reward.use by the child.
 * `pin.set` is web only, so it is not here. Always encode it with `Decision.serializer()`, so the
 * `kind` field is written.
 */
@Serializable
@JsonClassDiscriminator("kind")
sealed interface Decision {
    /** UUID. The same id again = the same decision (the server answers the first result again). */
    val decisionId: String

    @Serializable
    @SerialName("lesson.approve")
    data class LessonApprove(
        override val decisionId: String,
        val lessonId: String,
        val title: String,
        val subject: Subject,
        val items: List<DecisionItem>,
    ) : Decision

    @Serializable
    @SerialName("lesson.reject")
    data class LessonReject(override val decisionId: String, val lessonId: String) : Decision

    @Serializable
    @SerialName("help.correct")
    data class HelpCorrect(override val decisionId: String, val helpId: String) : Decision

    @Serializable
    @SerialName("help.wrong")
    data class HelpWrong(override val decisionId: String, val helpId: String, val note: String) : Decision

    @Serializable
    @SerialName("help.regrade")
    data class HelpRegrade(override val decisionId: String, val helpId: String, val answer: String) : Decision

    /** A request with no question (page-level): close it with a note. */
    @Serializable
    @SerialName("help.resolve_page")
    data class HelpResolvePage(override val decisionId: String, val helpId: String, val note: String) : Decision

    @Serializable
    @SerialName("profile.update")
    data class ProfileUpdate(
        override val decisionId: String,
        val profileId: String,
        val nickname: String,
        val grade: Int,
    ) : Decision

    /** The child picked a friend and a color. Tablet only; the last one wins (server/CONTRACT.md §20). */
    @Serializable
    @SerialName("profile.look")
    data class ProfileLook(
        override val decisionId: String,
        val profileId: String,
        val animal: KidAnimal,
        val color: KidColor,
    ) : Decision

    /** The child uses an earned reward. First use wins (server/CONTRACT.md §15). */
    @Serializable
    @SerialName("reward.use")
    data class RewardUse(override val decisionId: String, val grantId: String) : Decision
}

/** 200 answer of POST /api/device/decisions. */
@Serializable
data class DecisionAnswer(
    /** False only for help.regrade when the AI still cannot grade: nothing changed, the request stays OPEN. */
    val applied: Boolean,
    /** Null when [applied] is false. */
    val change: ChangeEntry?,
    /** For help.regrade with applied = false: the text to show. */
    val message: String?,
)

/** 409 ALREADY_DECIDED body: the error envelope plus the decision that won. */
@Serializable
data class AlreadyDecidedBody(val code: String, val message: String, val winner: ChangeEntry)

// ---------- Bootstrap ----------

@Serializable
data class BootstrapProfile(
    val id: String,
    val nickname: String,
    val grade: Int,
    /** Null when the child has no look yet, or the server is older than §20. */
    val animal: KidAnimal? = null,
    val color: KidColor? = null,
)

/** A READY lesson. */
@Serializable
data class BootstrapLesson(
    val id: String,
    val profileId: String,
    val subject: Subject,
    val title: String,
    val sourceText: String,
    val extracted: Boolean,
    val createdAt: Long,
    val submittedAt: Long?,
    val reviewedAt: Long?,
)

@Serializable
data class BootstrapAnswer(
    val profiles: List<BootstrapProfile>,
    val lessons: List<BootstrapLesson>,
    val items: List<ReviewItemDto>,
    /** The latest change_feed seq. Saved as the pull cursor. */
    val cursor: Long,
    /**
     * Every reward grant, used and not used. Empty when an older server sends no field.
     * Last in the list, so the calls without it keep their order.
     */
    val grants: List<RewardGrantDto> = emptyList(),
    /** §18: all READY variants. Null when an older server sends no field. */
    val reviewVariants: List<ReviewVariantDto>? = null,
)
