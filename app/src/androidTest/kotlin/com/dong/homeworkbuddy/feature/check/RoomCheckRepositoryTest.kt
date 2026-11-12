package com.dong.homeworkbuddy.feature.check

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReadQuestion
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity
import com.dong.homeworkbuddy.core.time.FixedAppClock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class RoomCheckRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var filesDir: File
    private val clock = FixedAppClock(Instant.parse("2026-11-11T08:00:00.123Z"))
    private lateinit var repo: RoomCheckRepository

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        filesDir = tmp.newFolder("files")
        repo = RoomCheckRepository(db, filesDir, Json { ignoreUnknownKeys = true }, clock = clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun ensureSampleProfiles_insertsTwoProfilesOnlyOnce() = runTest {
        repo.ensureSampleProfiles()
        repo.ensureSampleProfiles()

        val profiles = repo.profiles()
        assertEquals(listOf("Bé lớp 2" to 2, "Bé lớp 4" to 4), profiles.map { it.nickname to it.grade })
        assertEquals(profiles[1], repo.profile(profiles[1].id))
        assertNull(repo.profile("missing"))
    }

    @Test
    fun ensureSampleProfiles_doesNothingWhenAProfileExists() = runTest {
        db.profileDao().insertAll(listOf(ProfileEntity(id = "p1", nickname = "Mèo", grade = 3)))

        repo.ensureSampleProfiles()

        assertEquals(listOf(KidProfile("p1", "Mèo", 3)), repo.profiles())
    }

    @Test
    fun startSession_savesAnOpenSession() = runTest {
        val profileId = sampleProfileId()

        val session = repo.startSession(profileId)

        assertEquals(profileId, session.profileId)
        assertEquals(clock.instant, session.startedAt)
        assertNull(session.completedAt)
        val row = db.checkSessionDao().byId(session.id)!!
        assertEquals(session.startedAt, row.startedAt)
        assertNull(row.completedAt)
    }

    @Test
    fun savePhoto_copiesTheFileAndListsItByKind() = runTest {
        val session = repo.startSession(sampleProfileId())
        val page1 = sourceFile("page1.jpg", byteArrayOf(1, 2, 3))
        val page2 = sourceFile("page2.jpg", byteArrayOf(4, 5))
        val answer = sourceFile("answer.jpg", byteArrayOf(6))

        val saved1 = (repo.savePhoto(session.id, PhotoKind.TASK, page1) as AppResult.Ok).value
        val saved2 = (repo.savePhoto(session.id, PhotoKind.TASK, page2) as AppResult.Ok).value
        val savedAnswer = (repo.savePhoto(session.id, PhotoKind.ANSWER, answer) as AppResult.Ok).value

        assertEquals(File(filesDir, "photos/${session.id}"), saved1.parentFile)
        assertTrue(saved1.name.endsWith(".jpg"))
        assertArrayEquals(byteArrayOf(1, 2, 3), saved1.readBytes())
        assertArrayEquals(byteArrayOf(4, 5), saved2.readBytes())
        // A copy: the source file stays where it was.
        assertTrue(page1.exists())
        assertEquals(listOf(saved1, saved2), repo.photos(session.id, PhotoKind.TASK))
        assertEquals(listOf(savedAnswer), repo.photos(session.id, PhotoKind.ANSWER))
        assertEquals(emptyList<File>(), repo.photos(session.id, PhotoKind.FIX))
    }

    @Test
    fun savePhoto_missingSource_returnsErrorAndSavesNothing() = runTest {
        val session = repo.startSession(sampleProfileId())

        val result = repo.savePhoto(session.id, PhotoKind.ANSWER, File(tmp.root, "nope.jpg"))

        assertEquals(AppResult.Error(AppError.Unexpected("cannot save photo")), result)
        assertEquals(emptyList<File>(), repo.photos(session.id, PhotoKind.ANSWER))
    }

    @Test
    fun savePhoto_unknownSession_returnsErrorAndDeletesTheCopy() = runTest {
        val result = repo.savePhoto("no-session", PhotoKind.TASK, sourceFile("p.jpg", byteArrayOf(9)))

        assertEquals(AppResult.Error(AppError.Unexpected("cannot save photo")), result)
        assertEquals(0, File(filesDir, "photos/no-session").list()?.size ?: 0)
    }

    @Test
    fun saveReadResult_mapsEveryField() = runTest {
        val session = repo.startSession(sampleProfileId())

        val saved = repo.saveReadResult(session.id, readResult)

        assertEquals(saved, repo.questions(session.id))
        assertEquals(listOf(0, 1), saved.map { it.index })
        val math = saved[0]
        assertEquals(session.id, math.sessionId)
        assertEquals("Bài 1a", math.label)
        assertEquals(QuestionType.ARITHMETIC, math.type)
        assertEquals("Tính:", math.taskText)
        assertEquals("27 + 18 = 35", math.readAnswer)
        assertEquals(MathItem("27", "+", "18", "35", MathBlank.RESULT), math.math)
        assertEquals(listOf("35"), math.unsure)
        assertEquals("Ngày xưa có một chú mèo.", math.passageText)
        val reading = saved[1]
        assertEquals("Chú mèo tên là Mun.\nMun rất ngoan.", reading.readAnswer)
        assertEquals(emptyMath, reading.math)
        assertEquals(emptyList<String>(), reading.unsure)
        assertEquals("Ngày xưa có một chú mèo.", reading.passageText)
        // Fields that are new for every read question.
        for (q in saved) {
            assertEquals(QuestionStatus.READ, q.status)
            assertNull(q.confirmedAnswer)
            assertNull(q.confirmedMath)
            assertFalse(q.readFixedByKid)
            assertNull(q.outcome)
            assertEquals(0, q.helpLevel)
            assertEquals(emptyList<String>(), q.hints)
            assertEquals("", q.messageForKid)
            assertEquals(0, q.wrongAttempts)
        }
    }

    @Test
    fun saveReadResult_replacesTheOldQuestionsAndTheirAttempts() = runTest {
        val session = repo.startSession(sampleProfileId())
        val old = repo.saveReadResult(session.id, readResult)
        repo.addAttempt(old[0].id, "45", AttemptSource.KEYPAD, true)

        val new = repo.saveReadResult(session.id, readResult.copy(questions = readResult.questions.take(1)))

        assertEquals(new, repo.questions(session.id))
        assertEquals(1, new.size)
        assertNotEquals(old[0].id, new[0].id)
        // The attempt of the old question is gone too (CASCADE).
        assertEquals(emptyList<Any>(), db.attemptDao().forQuestion(old[0].id))
    }

    @Test
    fun saveReadResult_otherSessionsKeepTheirQuestions() = runTest {
        val profileId = sampleProfileId()
        val first = repo.startSession(profileId)
        val second = repo.startSession(profileId)
        val firstQuestions = repo.saveReadResult(first.id, readResult)

        repo.saveReadResult(second.id, readResult)

        assertEquals(firstQuestions, repo.questions(first.id))
    }

    @Test
    fun updateQuestion_savesEveryField() = runTest {
        val session = repo.startSession(sampleProfileId())
        val (q, other) = repo.saveReadResult(session.id, readResult)
        val changed = q.copy(
            label = "Bài 1b",
            type = QuestionType.FILL_BLANK,
            taskText = "Điền số:",
            passageText = "",
            readAnswer = "27 + 18 = 45",
            math = MathItem("27", "+", "18", "45", MathBlank.RESULT),
            unsure = listOf("27", "18"),
            confirmedAnswer = "27 + 18 = 45",
            confirmedMath = MathItem("27", "+", "18", "45", MathBlank.RESULT),
            readFixedByKid = true,
            status = QuestionStatus.CORRECT,
            outcome = Outcome.AFTER_HINT,
            helpLevel = 2,
            hints = listOf("Gợi ý 1", "Gợi ý 2", "Gợi ý 3"),
            messageForKid = "Giỏi lắm!",
            wrongAttempts = 1,
        )

        repo.updateQuestion(changed)

        // The other question does not change.
        assertEquals(listOf(changed, other), repo.questions(session.id))
    }

    @Test
    fun updateQuestion_everyStatusAndOutcomeRoundTrips() = runTest {
        val session = repo.startSession(sampleProfileId())
        val q = repo.saveReadResult(session.id, readResult)[0]

        for (status in QuestionStatus.entries) {
            for (outcome in Outcome.entries + listOf(null)) {
                val changed = q.copy(status = status, outcome = outcome)
                repo.updateQuestion(changed)
                assertEquals(changed, repo.questions(session.id)[0])
            }
        }
    }

    @Test
    fun addAttempt_savesTheAttempt() = runTest {
        val session = repo.startSession(sampleProfileId())
        val q = repo.saveReadResult(session.id, readResult)[0]

        repo.addAttempt(q.id, "40", AttemptSource.KEYPAD, false)
        clock.instant = clock.instant.plusSeconds(30)
        repo.addAttempt(q.id, "Mun rất ngoan.", AttemptSource.PHOTO, null)

        val attempts = db.attemptDao().forQuestion(q.id)
        assertEquals(listOf("40", "Mun rất ngoan."), attempts.map { it.answer })
        assertEquals(listOf(AttemptSource.KEYPAD, AttemptSource.PHOTO), attempts.map { it.source })
        assertEquals(listOf(false, null), attempts.map { it.correct })
        assertEquals(listOf(Instant.parse("2026-11-11T08:00:00.123Z"), clock.instant), attempts.map { it.at })
    }

    @Test
    fun completeSession_isInTheFinishedSessionsQuery() = runTest {
        repo.ensureSampleProfiles()
        val (kid2, kid4) = repo.profiles()
        val done = repo.startSession(kid2.id)
        val open = repo.startSession(kid2.id)
        val otherKid = repo.startSession(kid4.id)
        val doneAt = Instant.parse("2026-11-11T09:30:00Z")
        val laterAt = Instant.parse("2026-11-12T09:30:00Z")

        repo.completeSession(done.id, doneAt)
        repo.completeSession(otherKid.id, laterAt)

        assertEquals(doneAt, db.checkSessionDao().byId(done.id)!!.completedAt)
        assertNull(db.checkSessionDao().byId(open.id)!!.completedAt)
        assertEquals(listOf(doneAt), db.checkSessionDao().completedAtOfFinished(kid2.id))
        assertEquals(listOf(laterAt), db.checkSessionDao().completedAtOfFinished(kid4.id))
    }

    private suspend fun sampleProfileId(): String {
        repo.ensureSampleProfiles()
        return repo.profiles().first().id
    }

    private fun sourceFile(name: String, bytes: ByteArray): File = File(tmp.root, name).apply { writeBytes(bytes) }

    private val emptyMath = MathItem("", "", "", "", MathBlank.NONE)

    private val readResult = ReadResult(
        imageQuality = ImageQuality.CLEAR,
        passageText = "Ngày xưa có một chú mèo.",
        questions = listOf(
            ReadQuestion(
                label = "Bài 1a",
                type = QuestionType.ARITHMETIC,
                taskText = "Tính:",
                answerLines = listOf("27 + 18 = 35"),
                math = MathItem("27", "+", "18", "35", MathBlank.RESULT),
                unsure = listOf("35"),
            ),
            ReadQuestion(
                label = "Bài 2",
                type = QuestionType.READING,
                taskText = "Chú mèo tên là gì?",
                answerLines = listOf("Chú mèo tên là Mun.", "Mun rất ngoan."),
                math = emptyMath,
                unsure = emptyList(),
            ),
        ),
    )
}
