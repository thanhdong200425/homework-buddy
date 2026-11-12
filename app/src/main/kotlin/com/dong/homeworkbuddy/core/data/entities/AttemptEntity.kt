package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.feature.check.AttemptSource
import java.time.Instant

/** One answer the child gave for a question (a fix on the number pad or a new photo). Never updated. */
@Entity(
    tableName = "attempts",
    foreignKeys = [
        ForeignKey(
            entity = QuestionEntity::class,
            parentColumns = ["id"],
            childColumns = ["questionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["questionId"])],
)
data class AttemptEntity(
    @PrimaryKey val id: String,
    val questionId: String,
    val answer: String,
    // Saved by name: "PHOTO" or "KEYPAD".
    val source: AttemptSource,
    // Null when the answer was not graded yet.
    val correct: Boolean?,
    val at: Instant,
)
