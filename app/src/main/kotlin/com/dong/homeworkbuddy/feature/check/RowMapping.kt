package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.data.entities.QuestionEntity
import com.dong.homeworkbuddy.core.data.entities.kidLookOf
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

// Maps Room rows to the contract types and back.
// Shared by RoomCheckRepository and RoomHelpRepository, so both read a question the same way.

private val stringList = ListSerializer(String.serializer())

internal fun ProfileEntity.toKidProfile() =
    KidProfile(id = id, nickname = nickname, grade = grade, look = kidLookOf(animal, color))

/** Lists and MathItem become JSON text with [json]. */
internal fun CheckQuestion.toEntity(json: Json) = QuestionEntity(
    id = id,
    sessionId = sessionId,
    index = index,
    label = label,
    type = type,
    taskText = taskText,
    passageText = passageText,
    readAnswer = readAnswer,
    mathJson = json.encodeToString(MathItem.serializer(), math),
    unsureJson = json.encodeToString(stringList, unsure),
    confirmedAnswer = confirmedAnswer,
    confirmedMathJson = confirmedMath?.let { json.encodeToString(MathItem.serializer(), it) },
    readFixedByKid = readFixedByKid,
    status = status,
    outcome = outcome,
    helpLevel = helpLevel,
    hintsJson = json.encodeToString(stringList, hints),
    messageForKid = messageForKid,
    wrongAttempts = wrongAttempts,
)

internal fun QuestionEntity.toCheckQuestion(json: Json) = CheckQuestion(
    id = id,
    sessionId = sessionId,
    index = index,
    label = label,
    type = type,
    taskText = taskText,
    passageText = passageText,
    readAnswer = readAnswer,
    math = json.decodeFromString(MathItem.serializer(), mathJson),
    unsure = json.decodeFromString(stringList, unsureJson),
    confirmedAnswer = confirmedAnswer,
    confirmedMath = confirmedMathJson?.let { json.decodeFromString(MathItem.serializer(), it) },
    readFixedByKid = readFixedByKid,
    status = status,
    outcome = outcome,
    helpLevel = helpLevel,
    hints = json.decodeFromString(stringList, hintsJson),
    messageForKid = messageForKid,
    wrongAttempts = wrongAttempts,
)
