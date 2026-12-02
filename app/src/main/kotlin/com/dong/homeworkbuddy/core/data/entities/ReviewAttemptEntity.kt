package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.core.ai.Verdict
import com.dong.homeworkbuddy.feature.review.AnswerSource
import java.time.Instant

/**
 * One answer of the child in a review session. Never updated.
 * - session deleted → the attempt is deleted (CASCADE).
 * - item deleted → the attempt is deleted (CASCADE), not SET NULL.
 *   Why: an answer without its question tells nothing (the grade came from the question's criteria).
 *   The streak (M4) counts review_sessions, and the session stays. With SET NULL, itemId would be
 *   nullable and every reader would need a case for "no question".
 *   Today only draft items are replaced (saveExtraction, approve), and drafts never have attempts:
 *   sessions use only items of READY lessons. So this changes nothing yet.
 */
@Entity(
    tableName = "review_attempts",
    foreignKeys = [
        ForeignKey(
            entity = ReviewSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ReviewItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["itemId"]),
    ],
)
data class ReviewAttemptEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    val sessionId: String,
    val itemId: String,
    // The text the child confirmed. "" for DONT_KNOW.
    val answer: String,
    // Saved by name: "VOICE", "TYPED" or "DONT_KNOW".
    val source: AnswerSource,
    // Saved by name. Null for DONT_KNOW or when grading failed.
    val verdict: Verdict?,
    // "" or the cannot-grade reason.
    val note: String,
    val at: Instant,
    // v8 (§18): the variant the child saw. Null = the root question.
    val variantId: String? = null,
)
