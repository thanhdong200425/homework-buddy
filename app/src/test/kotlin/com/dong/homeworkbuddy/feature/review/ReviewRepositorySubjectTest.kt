package com.dong.homeworkbuddy.feature.review

import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * The English-only session (server/CONTRACT.md §19) through the default methods of [ReviewRepository]:
 * [ReviewRepository.availability] and [ReviewRepository.openSession] with a subject.
 */
class ReviewRepositorySubjectTest {
    private val today = LocalDate.parse("2026-12-03")
    private val at = Instant.parse("2026-12-03T09:00:00Z")
    private val repo = FakeReviewRepository()

    private fun entry(id: String, subject: Subject, order: Long, skip: Boolean = false, due: Boolean = false) =
        ReviewEntry(
            item = ReviewItem(
                id = id,
                lessonId = "l-$subject",
                profileId = "kid-2",
                question = "Câu $id?",
                answer = if (subject == Subject.TIENG_ANH) "Monday" else "Màu đỏ.",
                hint = "",
                criteria = "",
                sourceQuote = "",
                origin = ReviewOrigin.GENERATED,
                box = if (due) 2 else 1,
                dueDate = if (due) today else null,
                lastResultCorrect = if (due) true else null,
                createdOrder = order,
                similarOf = null,
                skipNext = skip,
            ),
            lessonTitle = "Bài",
            subject = subject,
            lessonText = "",
        )

    private fun skipOf(id: String) = repo.entryList.single { it.item.id == id }.item.skipNext

    @Test
    fun openSessionWithEnglish_picksOnlyEnglishCards_andConsumesOnlyEnglishSkips() = runTest {
        repo.entryList = listOf(
            entry("math", Subject.TOAN, order = 1),
            entry("en-1", Subject.TIENG_ANH, order = 2),
            entry("math-skip", Subject.TOAN, order = 3, skip = true, due = true),
            entry("en-skip", Subject.TIENG_ANH, order = 4, skip = true, due = true),
            entry("en-2", Subject.TIENG_ANH, order = 5),
        )

        val opened = repo.openSession("kid-2", today, at, Subject.TIENG_ANH)

        assertEquals(listOf("en-1", "en-2"), opened?.entries?.map { it.item.id })
        assertEquals("rs1", opened?.sessionId)
        assertEquals(listOf<Subject?>(Subject.TIENG_ANH), repo.consumedSubjects)
        assertEquals(false, skipOf("en-skip"))
        // A Math skip waits for the next normal session.
        assertEquals(true, skipOf("math-skip"))
    }

    @Test
    fun openSessionWithoutSubject_isTheSameAsBefore() = runTest {
        repo.entryList = listOf(
            entry("math", Subject.TOAN, order = 1),
            entry("en-1", Subject.TIENG_ANH, order = 2),
            entry("math-skip", Subject.TOAN, order = 3, skip = true, due = true),
            entry("en-skip", Subject.TIENG_ANH, order = 4, skip = true, due = true),
        )

        val opened = repo.openSession("kid-2", today, at)

        assertEquals(listOf("math", "en-1"), opened?.entries?.map { it.item.id })
        assertEquals(listOf<Subject?>(null), repo.consumedSubjects)
        assertEquals(false, skipOf("en-skip"))
        assertEquals(false, skipOf("math-skip"))
    }

    @Test
    fun openSessionWithEnglish_noEnglishSkip_consumesNothing() = runTest {
        repo.entryList = listOf(
            entry("en-1", Subject.TIENG_ANH, order = 1),
            entry("math-skip", Subject.TOAN, order = 2, skip = true, due = true),
        )

        repo.openSession("kid-2", today, at, Subject.TIENG_ANH)

        assertTrue(repo.consumedSubjects.isEmpty())
        assertEquals(true, skipOf("math-skip"))
    }

    @Test
    fun openSessionWithEnglish_allEnglishSkipped_consumesThemWithoutASession() = runTest {
        repo.entryList = listOf(
            entry("math", Subject.TOAN, order = 1),
            entry("en-skip", Subject.TIENG_ANH, order = 2, skip = true, due = true),
        )

        val opened = repo.openSession("kid-2", today, at, Subject.TIENG_ANH)

        assertEquals(ReviewOpening(sessionId = null, entries = emptyList()), opened)
        assertTrue(repo.sessions.isEmpty())
        assertEquals(false, skipOf("en-skip"))
    }

    @Test
    fun openSessionWithEnglish_noEnglishCards_isNull() = runTest {
        repo.entryList = listOf(entry("math", Subject.TOAN, order = 1))

        assertNull(repo.openSession("kid-2", today, at, Subject.TIENG_ANH))
        assertTrue(repo.sessions.isEmpty())
    }

    @Test
    fun availabilityWithEnglish_countsOnlyEnglishCards() = runTest {
        repo.entryList = listOf(
            entry("math-1", Subject.TOAN, order = 1),
            entry("math-2", Subject.TOAN, order = 2),
            entry("en-1", Subject.TIENG_ANH, order = 3),
            entry("en-skip", Subject.TIENG_ANH, order = 4, skip = true, due = true),
        )

        assertEquals(ReviewAvailability(count = 1), repo.availability("kid-2", today, Subject.TIENG_ANH))
        assertEquals(ReviewAvailability(count = 3), repo.availability("kid-2", today))
        assertEquals(ReviewAvailability(count = 2), repo.availability("kid-2", today, Subject.TOAN))
    }

    @Test
    fun availabilityWithEnglish_allSkipped() = runTest {
        repo.entryList = listOf(
            entry("math", Subject.TOAN, order = 1),
            entry("en-skip", Subject.TIENG_ANH, order = 2, skip = true, due = true),
        )

        assertEquals(
            ReviewAvailability(count = 0, allSkipped = true),
            repo.availability("kid-2", today, Subject.TIENG_ANH),
        )
    }

    @Test
    fun onlyKeepsTheOtherPoolFields() {
        val pool = ReviewPool(
            entries = listOf(entry("math", Subject.TOAN, order = 1), entry("en", Subject.TIENG_ANH, order = 2)),
            answeredToday = setOf("math"),
        )

        val english = pool.only(Subject.TIENG_ANH)

        assertEquals(listOf("en"), english.entries.map { it.item.id })
        assertEquals(setOf("math"), english.answeredToday)
        assertEquals(pool, pool.only(null))
    }
}
