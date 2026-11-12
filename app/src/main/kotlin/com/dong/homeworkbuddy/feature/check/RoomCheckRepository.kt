package com.dong.homeworkbuddy.feature.check

import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.AttemptEntity
import com.dong.homeworkbuddy.core.data.entities.CheckSessionEntity
import com.dong.homeworkbuddy.core.data.entities.PhotoEntity
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.sync.Bootstrap
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.core.time.SystemAppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * [CheckRepository] with Room for the rows and filesDir for the photo files.
 * - Lists and MathItem are saved as JSON text with [json] (see RowMapping.kt).
 * - [clock] gives the time for new sessions and attempts.
 * - [bootstrap] (v2): before the sample profiles are made, it asks the server for the profiles of an
 *   earlier install. Null (tests, no server): the sample profiles are made as before.
 */
class RoomCheckRepository(
    private val db: AppDatabase,
    private val filesDir: File,
    private val json: Json,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: AppClock = SystemAppClock(),
    private val bootstrap: Bootstrap? = null,
) : CheckRepository {
    override suspend fun profiles(): List<KidProfile> = db.profileDao().all().map { it.toKidProfile() }

    /**
     * Profiles already there → nothing changes. Else the server's profiles come back ([Bootstrap]), or,
     * when the server has none or cannot be reached, the two sample profiles are made.
     */
    override suspend fun ensureSampleProfiles(): AppResult<Unit> {
        val seed: suspend () -> Unit = {
            db.profileDao().insertIfEmpty(
                listOf(
                    ProfileEntity(id = newId(), nickname = "Bé lớp 2", grade = 2),
                    ProfileEntity(id = newId(), nickname = "Bé lớp 4", grade = 4),
                ),
            )
        }
        if (bootstrap == null) {
            seed()
            return AppResult.Ok(Unit)
        }
        return bootstrap.ensureProfiles(seed)
    }

    override suspend fun profile(id: String): KidProfile? = db.profileDao().byId(id)?.toKidProfile()

    override suspend fun updateProfile(profile: KidProfile) {
        db.profileDao().update(profile.id, profile.nickname.trim(), profile.grade)
    }

    override suspend fun startSession(profileId: String): CheckSession {
        val entity = CheckSessionEntity(id = newId(), profileId = profileId, startedAt = now(), completedAt = null)
        db.checkSessionDao().insert(entity)
        return CheckSession(entity.id, entity.profileId, entity.startedAt, entity.completedAt)
    }

    override suspend fun savePhoto(sessionId: String, kind: PhotoKind, source: File): AppResult<File> {
        val photoId = newId()
        val relativePath = "$PHOTOS_DIR/$sessionId/$photoId.jpg"
        val target = File(filesDir, relativePath)
        val copied = withContext(io) {
            try {
                target.parentFile?.mkdirs()
                source.copyTo(target)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        if (!copied) return AppResult.Error(AppError.Unexpected(SAVE_PHOTO_ERROR))
        return try {
            db.photoDao().insert(PhotoEntity(id = photoId, sessionId = sessionId, kind = kind, path = relativePath))
            AppResult.Ok(target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // For example an unknown sessionId (foreign key). Do not keep a file that no row points to.
            withContext(io) { target.delete() }
            AppResult.Error(AppError.Unexpected(SAVE_PHOTO_ERROR))
        }
    }

    override suspend fun photos(sessionId: String, kind: PhotoKind): List<File> =
        db.photoDao().forSession(sessionId, kind).map { File(filesDir, it.path) }

    override suspend fun saveReadResult(sessionId: String, result: ReadResult): List<CheckQuestion> {
        val questions = result.questions.mapIndexed { index, read ->
            CheckQuestion(
                id = newId(),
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
        db.questionDao().replaceForSession(sessionId, questions.map { it.toEntity(json) })
        return questions
    }

    override suspend fun updateQuestion(question: CheckQuestion) {
        db.questionDao().update(question.toEntity(json))
    }

    override suspend fun addAttempt(questionId: String, answer: String, source: AttemptSource, correct: Boolean?) {
        db.attemptDao().insert(
            AttemptEntity(
                id = newId(),
                questionId = questionId,
                answer = answer,
                source = source,
                correct = correct,
                at = now(),
            ),
        )
    }

    override suspend fun questions(sessionId: String): List<CheckQuestion> =
        db.questionDao().forSession(sessionId).map { it.toCheckQuestion(json) }

    override suspend fun completeSession(sessionId: String, at: Instant) {
        db.checkSessionDao().complete(sessionId, at)
    }

    /** Millis only, because the database keeps millis. So a returned value equals the saved one. */
    private fun now(): Instant = clock.now().truncatedTo(ChronoUnit.MILLIS)

    private fun newId(): String = UUID.randomUUID().toString()

    private companion object {
        const val PHOTOS_DIR = "photos"
        const val SAVE_PHOTO_ERROR = "cannot save photo"
    }
}
