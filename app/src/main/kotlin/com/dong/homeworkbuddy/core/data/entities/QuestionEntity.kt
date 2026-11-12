package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.feature.check.Outcome
import com.dong.homeworkbuddy.feature.check.QuestionStatus

/**
 * One question of a session. Same fields as [com.dong.homeworkbuddy.feature.check.CheckQuestion].
 * - The *Json columns hold kotlinx-serialization JSON. RoomCheckRepository encodes and decodes them.
 */
@Entity(
    tableName = "questions",
    foreignKeys = [
        ForeignKey(
            entity = CheckSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionId"])],
)
data class QuestionEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    // 0-based order in the session. The column is not called "index" because INDEX is an SQL keyword.
    @ColumnInfo(name = "questionIndex") val index: Int,
    val label: String,
    val type: QuestionType,
    val taskText: String,
    val passageText: String,
    val readAnswer: String,
    // MathItem as JSON.
    val mathJson: String,
    // List<String> as JSON.
    val unsureJson: String,
    val confirmedAnswer: String?,
    // MathItem as JSON, or null until the child confirms.
    val confirmedMathJson: String?,
    val readFixedByKid: Boolean,
    val status: QuestionStatus,
    val outcome: Outcome?,
    val helpLevel: Int,
    // List<String> as JSON.
    val hintsJson: String,
    val messageForKid: String,
    val wrongAttempts: Int,
)
