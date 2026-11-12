package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import java.io.File
import java.time.Instant

/** An in-memory [CheckRepository] for tests. It records every call that changes data. */
class FakeCheckRepository(
    private var profileList: List<KidProfile> = listOf(KidProfile(id = "kid-2", nickname = "Bé lớp 2", grade = 2)),
) : CheckRepository {
    data class SavedPhoto(val sessionId: String, val kind: PhotoKind, val source: File, val saved: File)

    data class SavedAttempt(
        val questionId: String,
        val answer: String,
        val source: AttemptSource,
        val correct: Boolean?,
    )

    val sessions = mutableListOf<CheckSession>()
    val savedPhotos = mutableListOf<SavedPhoto>()
    val attempts = mutableListOf<SavedAttempt>()

    /** Every question passed to [updateQuestion], in order. */
    val updates = mutableListOf<CheckQuestion>()
    private val questionsById = linkedMapOf<String, CheckQuestion>()

    /** When set, [savePhoto] returns this error. */
    var photoError: AppError? = null

    /** Runs at the start of [updateQuestion]. Tests use it to check what the screen shows at that time. */
    var onUpdate: (CheckQuestion) -> Unit = {}

    override suspend fun profiles(): List<KidProfile> = profileList

    override suspend fun ensureSampleProfiles(): AppResult<Unit> = AppResult.Ok(Unit)

    override suspend fun profile(id: String): KidProfile? = profileList.firstOrNull { it.id == id }

    override suspend fun updateProfile(profile: KidProfile) {
        profileList = profileList.map { if (it.id == profile.id) profile else it }
    }

    override suspend fun startSession(profileId: String): CheckSession {
        val session = CheckSession(
            id = "s${sessions.size + 1}",
            profileId = profileId,
            startedAt = Instant.EPOCH,
            completedAt = null,
        )
        sessions += session
        return session
    }

    override suspend fun savePhoto(sessionId: String, kind: PhotoKind, source: File): AppResult<File> {
        photoError?.let { return AppResult.Error(it) }
        val saved = File("photos/$sessionId/photo${savedPhotos.size + 1}.jpg")
        savedPhotos += SavedPhoto(sessionId, kind, source, saved)
        return AppResult.Ok(saved)
    }

    override suspend fun photos(sessionId: String, kind: PhotoKind): List<File> =
        savedPhotos.filter { it.sessionId == sessionId && it.kind == kind }.map { it.saved }

    override suspend fun saveReadResult(sessionId: String, result: ReadResult): List<CheckQuestion> {
        questionsById.values.removeAll { it.sessionId == sessionId }
        val questions = result.questions.mapIndexed { index, read ->
            CheckQuestion(
                id = "q$index",
                sessionId = sessionId,
                index = index,
                label = read.label,
                type = read.type,
                taskText = read.taskText,
                passageText = result.passageText,
                readAnswer = read.answerLines.joinToString("\n"),
                math = read.math,
                unsure = read.unsure,
                confirmedAnswer = null,
                confirmedMath = null,
                readFixedByKid = false,
                status = QuestionStatus.READ,
                outcome = null,
                helpLevel = 0,
                hints = emptyList(),
                messageForKid = "",
                wrongAttempts = 0,
            )
        }
        questions.forEach { questionsById[it.id] = it }
        return questions
    }

    override suspend fun updateQuestion(question: CheckQuestion) {
        onUpdate(question)
        updates += question
        questionsById[question.id] = question
    }

    override suspend fun addAttempt(questionId: String, answer: String, source: AttemptSource, correct: Boolean?) {
        attempts += SavedAttempt(questionId, answer, source, correct)
    }

    override suspend fun questions(sessionId: String): List<CheckQuestion> =
        questionsById.values.filter { it.sessionId == sessionId }.sortedBy { it.index }

    override suspend fun completeSession(sessionId: String, at: Instant) {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index >= 0) sessions[index] = sessions[index].copy(completedAt = at)
    }

    /** The saved version of one question. */
    fun question(id: String): CheckQuestion = questionsById.getValue(id)
}
