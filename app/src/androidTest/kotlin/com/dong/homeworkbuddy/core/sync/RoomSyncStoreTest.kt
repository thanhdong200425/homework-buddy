package com.dong.homeworkbuddy.core.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.Outcome
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.check.RoomCheckRepository
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.review.LessonStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

/** [RoomSyncStore] on a real database: the batch read, the ack delete, and how server changes are applied. */
@RunWith(AndroidJUnit4::class)
class RoomSyncStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var store: RoomSyncStore

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(context)
        store = RoomSyncStore(db, json)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun baseRows() {
        db.profileDao().insertAll(listOf(profile()))
        db.checkSessionDao().insert(session())
        db.questionDao().insertAll(listOf(question()))
    }

    // ---------- readBatch / deleteAcked ----------

    @Test
    fun batchHasTheRowsAsStoredParentsFirst() = runBlocking {
        baseRows()
        db.attemptDao().insert(attempt(correct = null))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1")))
        db.reviewItemDao().updateSchedule("i1", 2, LocalDate.ofEpochDay(20_405), true)

        val batch = store.readBatch(100)

        assertEquals(db.syncDao().state()!!.installId, batch.installId)
        assertEquals("profiles", batch.rows.first().table)
        assertEquals("attempts", batch.rows.last().table)
        val q = batch.rows.single { it.table == "questions" }.row.jsonObject
        assertEquals(JsonPrimitive("q1"), q["id"])
        assertTrue(q.containsKey("_rowid"))
        assertEquals(JsonPrimitive(0L), q["questionIndex"])
        assertEquals(JsonPrimitive(MATH_JSON), q["mathJson"]) // JSON columns stay JSON text
        assertEquals(JsonPrimitive(0L), q["readFixedByKid"]) // booleans as 0/1
        assertEquals(JsonPrimitive("NEEDS_HELP"), q["status"]) // enums by name
        assertEquals(JsonNull, q["outcome"])
        val a = batch.rows.single { it.table == "attempts" }.row.jsonObject
        assertEquals(JsonPrimitive(1_500L), a["at"]) // epoch millis
        assertEquals(JsonNull, a["correct"])
        // review_items: the whole row (the server adopts v1 items with it, CONTRACT §6).
        val i = batch.rows.single { it.table == "review_items" }.row.jsonObject
        assertEquals(
            setOf(
                "_rowid", "id", "lessonId", "profileId", "position", "question", "answer", "hint", "criteria",
                "sourceQuote", "origin", "box", "dueDate", "lastResultCorrect", "createdOrder", "similarOf",
                "retired", "skipRevision", "skippedRevision", "everWrong", "bonusDate", "retiredByParent",
            ),
            i.keys,
        )
        assertEquals(JsonNull, i["similarOf"])
        assertEquals(JsonPrimitive("l1"), i["lessonId"])
        assertEquals(JsonPrimitive("Hỏi"), i["question"])
        assertEquals(JsonPrimitive("Đáp"), i["answer"])
        assertEquals(JsonPrimitive("BOOK"), i["origin"]) // enums by name
        assertEquals(JsonPrimitive(0L), i["position"])
        assertEquals(JsonPrimitive(0L), i["createdOrder"])
        assertEquals(JsonPrimitive(2L), i["box"])
        assertEquals(JsonPrimitive(20_405L), i["dueDate"])
        assertEquals(JsonPrimitive(1L), i["lastResultCorrect"])
        // §18.2: everWrong as 0/1, bonusDate as epoch day or null.
        assertEquals(JsonPrimitive(0L), i["everWrong"])
        assertEquals(JsonNull, i["bonusDate"])
    }

    @Test
    fun batchLimitAndDeleteOfAMissingRow() = runBlocking {
        baseRows()
        db.attemptDao().insert(attempt())
        // The row goes away while applying = 1 (no delete entry), so the old U entry has no row now.
        db.syncDao().setApplying(true)
        db.exec("DELETE FROM attempts WHERE id = 'a1'")
        db.syncDao().setApplying(false)

        assertEquals(2, store.readBatch(2).rows.size)
        val missing = store.readBatch(100).rows.single { it.table == "attempts" }
        assertEquals("D", missing.op)
        assertEquals(JsonNull, missing.row)
    }

    @Test
    fun explainRequestIsPushedWithItsReviewColumns() = runBlocking {
        baseRows()
        db.helpRequestDao().insert(helpRequest())
        db.helpRequestDao().insert(explainRequest(itemId = "i1"))

        val rows = store.readBatch(100).rows.filter { it.table == "help_requests" }.associateBy { it.id }

        // SELECT *: the v6 columns go too. A request of another reason has them as null.
        val explain = rows.getValue("h9").row.jsonObject
        assertEquals(JsonPrimitive("REVIEW_EXPLAIN"), explain["reason"])
        assertEquals(JsonPrimitive("i1"), explain["reviewItemId"])
        assertEquals(JsonPrimitive("rs1"), explain["reviewSessionId"])
        assertEquals(JsonNull, explain["sessionId"])
        assertEquals(JsonNull, explain["questionId"])
        val other = rows.getValue("h1").row.jsonObject
        assertEquals(JsonNull, other["reviewItemId"])
        assertEquals(JsonNull, other["reviewSessionId"])
    }

    @Test
    fun deleteAckedKeepsAnEntryThatChangedAfterTheRead() = runBlocking {
        baseRows()
        val batch = store.readBatch(100)
        db.questionDao().update(question(label = "Bài 1b")) // during the push

        store.deleteAcked(batch.rows)

        assertEquals(listOf(Triple("questions", "q1", "U")), db.outboxKeys())
    }

    // ---------- apply ----------

    private fun resolved(helpId: String = "h1", patch: QuestionPatch? = correctPatch) =
        ChangeEntry(5, "d-$helpId", Change.HelpResolved(helpId, "q1", "ghi chú", 7_000, patch))

    private val correctPatch = QuestionPatch(
        status = PatchStatus.CORRECT,
        outcome = Outcome.BY_PARENT,
        confirmedAnswer = "27 + 18 = 45",
        confirmedMath = MathItem("27", "+", "18", "45", MathBlank.RESULT),
        messageForKid = "Anh/chị đã xem: em làm đúng rồi!",
        hints = emptyList(),
    )

    @Test
    fun helpResolvedPatchesTheQuestionResolvesAndQueuesNothing() = runBlocking {
        baseRows()
        db.helpRequestDao().insert(helpRequest())
        db.exec("DELETE FROM sync_outbox")

        val skipped = store.apply(listOf(resolved()), cursor = 5)

        assertTrue(skipped.isEmpty())
        val q = db.questionDao().byId("q1")!!
        assertEquals(QuestionStatus.CORRECT, q.status)
        assertEquals(Outcome.BY_PARENT, q.outcome)
        assertEquals("27 + 18 = 45", q.confirmedAnswer)
        assertEquals("[]", q.hintsJson)
        val h = db.helpRequestDao().byId("h1")!!
        assertEquals(HelpStatus.RESOLVED, h.status)
        assertEquals("ghi chú", h.parentNote)
        assertEquals(Instant.ofEpochMilli(7_000), h.resolvedAt)
        assertEquals(5L, store.pullCursor())
        assertTrue(db.outboxKeys().isEmpty())
        assertEquals(false, db.syncDao().state()!!.applying)
    }

    @Test
    fun helpResolvedChangesNothingWhenTheRequestIsNotOpen() = runBlocking {
        baseRows()
        db.helpRequestDao().insert(helpRequest(status = HelpStatus.RESOLVED))

        store.apply(listOf(resolved()), cursor = null)

        assertEquals(QuestionStatus.NEEDS_HELP, db.questionDao().byId("q1")!!.status)
        assertEquals("", db.helpRequestDao().byId("h1")!!.parentNote)
    }

    @Test
    fun pageRequestIsResolvedWithoutAQuestion() = runBlocking {
        baseRows()
        db.helpRequestDao().insert(helpRequest(questionId = null))

        store.apply(listOf(resolved(patch = null)), cursor = null)

        assertEquals(HelpStatus.RESOLVED, db.helpRequestDao().byId("h1")!!.status)
        assertEquals(QuestionStatus.NEEDS_HELP, db.questionDao().byId("q1")!!.status)
    }

    @Test
    fun reviewExplainIsResolvedWithTheNote_noQuestionNoPatch() = runBlocking {
        baseRows()
        db.helpRequestDao().insert(explainRequest(id = "h9"))
        db.exec("DELETE FROM sync_outbox")
        val change = Change.HelpResolved("h9", null, "Voi con thích sừng của hươu.", 7_000, null)

        val skipped = store.apply(listOf(ChangeEntry(6, "d6", change)), cursor = 6)

        assertTrue(skipped.isEmpty())
        val h = db.helpRequestDao().byId("h9")!!
        assertEquals(HelpStatus.RESOLVED, h.status)
        assertEquals("Voi con thích sừng của hươu.", h.parentNote)
        assertEquals(Instant.ofEpochMilli(7_000), h.resolvedAt)
        assertEquals("i1", h.reviewItemId)
        assertEquals(QuestionStatus.NEEDS_HELP, db.questionDao().byId("q1")!!.status)
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun lessonReadyKeepsSimilarOf() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.PENDING_REVIEW))
        db.exec("DELETE FROM sync_outbox")
        val change = Change.LessonDecided(
            lessonId = "l1",
            status = DecidedStatus.READY,
            title = "Bài 1",
            subject = Subject.TOAN,
            reviewedAt = 8_000,
            items = listOf(
                serverItem("srv-1", position = 0, createdOrder = 8_000_000),
                serverItem("srv-2", position = 1, createdOrder = 8_000_001)
                    .copy(origin = ReviewOrigin.SIMILAR, similarOf = "srv-1"),
            ),
        )

        store.apply(listOf(ChangeEntry(9, "d9", change)), cursor = null)

        val items = db.reviewItemDao().forLesson("l1")
        assertEquals(listOf(null, "srv-1"), items.map { it.similarOf })
        assertEquals(listOf(ReviewOrigin.BOOK, ReviewOrigin.SIMILAR), items.map { it.origin })
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun lessonReadyReplacesTheDraftsWithTheServersItems() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.PENDING_REVIEW))
        db.reviewItemDao().insertAll(listOf(item("draft-1")))
        db.exec("DELETE FROM sync_outbox")
        val change = Change.LessonDecided(
            lessonId = "l1",
            status = DecidedStatus.READY,
            title = "Bài 1",
            subject = Subject.TOAN,
            reviewedAt = 8_000,
            items = listOf(
                serverItem("srv-1", position = 0, createdOrder = 8_000_000),
                serverItem("srv-2", position = 1, createdOrder = 8_000_001),
            ),
        )

        store.apply(listOf(ChangeEntry(9, "d9", change)), cursor = null)

        val lesson = db.lessonDao().byId("l1")!!
        assertEquals(LessonStatus.READY, lesson.status)
        assertEquals("Bài 1", lesson.title)
        assertEquals(Subject.TOAN, lesson.subject)
        assertEquals(Instant.ofEpochMilli(8_000), lesson.reviewedAt)
        assertEquals(listOf("srv-1", "srv-2"), db.reviewItemDao().forLesson("l1").map { it.id })
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun lessonRejectedKeepsTheDraftsAndAReadyLessonDoesNotChange() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(id = "l1", status = LessonStatus.PENDING_REVIEW))
        db.lessonDao().insert(lesson(id = "l2", status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("draft-1", "l1"), item("card-1", "l2")))

        store.apply(
            listOf(
                ChangeEntry(1, "a", rejected("l1")),
                ChangeEntry(2, "b", rejected("l2")),
            ),
            cursor = null,
        )

        assertEquals(LessonStatus.REJECTED, db.lessonDao().byId("l1")!!.status)
        assertEquals(listOf("draft-1"), db.reviewItemDao().forLesson("l1").map { it.id })
        assertEquals(LessonStatus.READY, db.lessonDao().byId("l2")!!.status)
        assertEquals(listOf("card-1"), db.reviewItemDao().forLesson("l2").map { it.id })
    }

    @Test
    fun profileUpdatedChangesNicknameAndGrade() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))

        store.apply(listOf(ChangeEntry(1, "a", Change.ProfileUpdated("p1", "Bông", 3))), cursor = 1)

        assertEquals("Bông", db.profileDao().byId("p1")!!.nickname)
        assertEquals(3, db.profileDao().byId("p1")!!.grade)
    }

    @Test
    fun profileLookSetChangesOnlyTheLook_andQueuesNothing() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.exec("DELETE FROM sync_outbox")

        store.apply(
            listOf(ChangeEntry(1, "a", Change.ProfileLookSet("p1", KidAnimal.DRAGON, KidColor.PURPLE))),
            cursor = 1,
        )

        val row = db.profileDao().byId("p1")!!
        assertEquals(KidAnimal.DRAGON, row.animal)
        assertEquals(KidColor.PURPLE, row.color)
        assertEquals(profile().nickname, row.nickname)
        // Data from the server is never pushed back (applying = 1), and profiles are insert-only anyway.
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun profileLookSetForAMissingProfileChangesNothing() = runBlocking {
        val skipped = store.apply(
            listOf(ChangeEntry(1, "a", Change.ProfileLookSet("nobody", KidAnimal.RAT, KidColor.BLUE))),
            cursor = 1,
        )

        assertTrue(skipped.isEmpty())
        assertEquals(1L, store.pullCursor())
    }

    @Test
    fun failingChangeIsRolledBackAloneAndTheRestIsSaved() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.PENDING_REVIEW))
        // Two items with the same id: the insert fails inside the change.
        val dup = serverItem("x", position = 0, createdOrder = 1)
        val ready = Change.LessonDecided("l1", DecidedStatus.READY, "T", Subject.TOAN, 1, listOf(dup, dup))
        val bad = ChangeEntry(1, "a", ready)
        val good = ChangeEntry(2, "b", Change.ProfileUpdated("p1", "Bông", 3))

        val skipped = store.apply(listOf(bad, good), cursor = 2)

        assertEquals(listOf("LESSON_DECIDED"), skipped)
        assertEquals(LessonStatus.PENDING_REVIEW, db.lessonDao().byId("l1")!!.status)
        assertEquals("Bông", db.profileDao().byId("p1")!!.nickname)
        assertEquals(2L, store.pullCursor())
        assertEquals(false, db.syncDao().state()!!.applying)
    }

    // ---------- review queue (server/CONTRACT.md §17) ----------

    @Test
    fun reviewItemManagedMergesUpOnly_andQueuesNothing() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1")))
        // The tablet already used skip 1 (skippedRevision = 1).
        db.reviewItemDao().applyQueue("i1", retired = false, skipRevision = 1, skippedRevision = 1)
        db.exec("DELETE FROM sync_outbox")

        // An old web change (skip 1 not used yet) must not bring the used skip back.
        val old = ReviewQueueState("i1", retired = false, skipRevision = 1, skippedRevision = 0)
        val newer = ReviewQueueState("i1", retired = true, skipRevision = 2, skippedRevision = 0)
        val skipped = store.apply(
            listOf(
                ChangeEntry(1, "a", Change.ReviewItemManaged(old)),
                ChangeEntry(2, "b", Change.ReviewItemManaged(newer)),
            ),
            cursor = 2,
        )

        assertTrue(skipped.isEmpty())
        val row = db.reviewItemDao().byId("i1")!!
        assertEquals(true, row.retired)
        assertEquals(2, row.skipRevision)
        assertEquals(1, row.skippedRevision)
        assertTrue(db.outboxKeys().isEmpty())
        assertEquals(false, db.syncDao().state()!!.applying)
    }

    @Test
    fun restoreReviewQueueAppliesTheSnapshotOnce_unknownIdsAreSkipped_andQueuesNothing() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1"), item("i2")))
        db.exec("DELETE FROM sync_outbox")
        assertTrue(store.needsReviewQueueRestore())

        store.restoreReviewQueue(
            listOf(
                ReviewQueueState("i1", retired = true, skipRevision = 0, skippedRevision = 0),
                ReviewQueueState("i2", retired = false, skipRevision = 1, skippedRevision = 0),
                ReviewQueueState("gone", retired = true, skipRevision = 0, skippedRevision = 0),
            ),
        )

        assertFalse(store.needsReviewQueueRestore())
        assertTrue(db.reviewItemDao().byId("i1")!!.retired)
        assertEquals(1, db.reviewItemDao().byId("i2")!!.skipRevision)
        assertNull(db.reviewItemDao().byId("gone"))
        assertTrue(db.outboxKeys().isEmpty())
        assertEquals(false, db.syncDao().state()!!.applying)
    }

    // ---------- review variants (server/CONTRACT.md §18) ----------

    private fun variantDto(id: String, itemId: String, position: Int) =
        ReviewVariantDto(id, itemId, position, "Hỏi $id", "Đáp $id", "Gợi ý $id", "Tiêu chí $id")

    @Test
    fun reviewVariantsChangedReplacesOnlyThatItem_andQueuesNothing() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1"), item("i2", position = 1)))
        db.exec("DELETE FROM sync_outbox")
        store.apply(
            listOf(
                ChangeEntry(1, "a", Change.ReviewVariantsChanged("i1", listOf(variantDto("v1", "i1", 1)))),
                ChangeEntry(2, "b", Change.ReviewVariantsChanged("i2", listOf(variantDto("w1", "i2", 1)))),
            ),
            cursor = 2,
        )

        // i1 now has v2 and v3 (v1 was rejected): replace, not add. i2 keeps w1.
        val skipped = store.apply(
            listOf(
                ChangeEntry(
                    3,
                    "c",
                    Change.ReviewVariantsChanged("i1", listOf(variantDto("v3", "i1", 3), variantDto("v2", "i1", 2))),
                ),
            ),
            cursor = 3,
        )

        assertTrue(skipped.isEmpty())
        assertEquals(listOf("v2", "v3"), db.reviewVariantDao().forItem("i1").map { it.id })
        assertEquals("Hỏi v2", db.reviewVariantDao().byId("v2")!!.question)
        assertEquals(listOf("w1"), db.reviewVariantDao().forItem("i2").map { it.id })
        assertTrue(db.outboxKeys().isEmpty())

        // An empty list removes every variant of the item.
        store.apply(listOf(ChangeEntry(4, "d", Change.ReviewVariantsChanged("i1", emptyList()))), cursor = 4)
        assertTrue(db.reviewVariantDao().forItem("i1").isEmpty())
    }

    @Test
    fun restoreReviewVariantsReplacesAll_marksItStored_andQueuesNothing() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1")))
        db.exec("DELETE FROM sync_outbox")
        store.apply(
            listOf(ChangeEntry(1, "a", Change.ReviewVariantsChanged("i1", listOf(variantDto("old", "i1", 1))))),
            cursor = 1,
        )
        assertTrue(store.needsReviewVariantsRestore())

        store.restoreReviewVariants(listOf(variantDto("v1", "i1", 1), variantDto("v2", "i1", 2)))

        assertFalse(store.needsReviewVariantsRestore())
        assertEquals(listOf("v1", "v2"), db.reviewVariantDao().forItem("i1").map { it.id })
        assertNull(db.reviewVariantDao().byId("old"))
        assertTrue(db.outboxKeys().isEmpty())
        assertEquals(false, db.syncDao().state()!!.applying)
    }

    @Test
    fun reviewItemManagedSetsRetiredByParent_andAnOlderChangeNeverClearsIt() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1")))
        db.exec("DELETE FROM sync_outbox")

        store.apply(
            listOf(
                ChangeEntry(
                    1,
                    "a",
                    Change.ReviewItemManaged(ReviewQueueState("i1", true, 0, 0, retiredByParent = true)),
                ),
                ChangeEntry(2, "b", Change.ReviewItemManaged(ReviewQueueState("i1", true, 0, 0))),
            ),
            cursor = 2,
        )

        val row = db.reviewItemDao().byId("i1")!!
        assertTrue(row.retired)
        assertTrue(row.retiredByParent)
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun everWrongAndBonusDateUpdatesAreQueuedAndPushed() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.lessonDao().insert(lesson(status = LessonStatus.READY))
        db.reviewItemDao().insertAll(listOf(item("i1")))
        db.exec("DELETE FROM sync_outbox")

        db.reviewItemDao().markBonus("i1", LocalDate.ofEpochDay(20_410), everWrong = true)

        val row = store.readBatch(100).rows.single { it.table == "review_items" }.row.jsonObject
        assertEquals(JsonPrimitive(1L), row["everWrong"])
        assertEquals(JsonPrimitive(20_410L), row["bonusDate"])
        assertEquals(JsonPrimitive(0L), row["retiredByParent"])
    }

    @Test
    fun emptyRestoreStillMarksTheSnapshotAsStored() = runBlocking {
        store.restoreReviewQueue(emptyList())

        assertFalse(store.needsReviewQueueRestore())
    }

    // ---------- rewards ----------

    private fun earned(grantId: String = "g1", profileId: String = "p1", title: String = "Ăn kem") =
        Change.RewardEarned(grantId, profileId, "🍦", title, 3, 20_404, 9_000)

    @Test
    fun rewardEarnedAddsANewUnseenGrant_andTheSameGrantAgainChangesNothing() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        db.exec("DELETE FROM sync_outbox")

        assertTrue(store.apply(listOf(ChangeEntry(1, "a", earned())), cursor = 1).isEmpty())
        val grant = db.rewardGrantDao().byId("g1")!!
        assertEquals(rewardGrant("g1", earnedAt = 9_000).copy(earnedOn = LocalDate.ofEpochDay(20_404)), grant)
        db.rewardGrantDao().markSeen(listOf("g1"))

        // The same change again (a repeated pull): the grant keeps its values and stays seen.
        val skipped = store.apply(listOf(ChangeEntry(1, "a", earned(title = "Khác"))), cursor = 1)

        assertTrue(skipped.isEmpty())
        val again = db.rewardGrantDao().forProfile("p1").single()
        assertEquals("Ăn kem", again.title)
        assertTrue(again.seenByKid)
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun rewardUsedSetsUsedAtOnce_andAMissingGrantIsNoError() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))
        store.apply(listOf(ChangeEntry(1, "a", earned())), cursor = null)

        val skipped = store.apply(
            listOf(
                ChangeEntry(2, "b", Change.RewardUsed("g1", 12_000)),
                // A second use keeps the first time (first use wins on the server too).
                ChangeEntry(3, "c", Change.RewardUsed("g1", 13_000)),
                ChangeEntry(4, "d", Change.RewardUsed("not-here", 14_000)),
            ),
            cursor = 4,
        )

        assertTrue(skipped.isEmpty())
        assertEquals(Instant.ofEpochMilli(12_000), db.rewardGrantDao().byId("g1")!!.usedAt)
        assertNull(db.rewardGrantDao().byId("not-here"))
        assertEquals(4L, store.pullCursor())
    }

    @Test
    fun rewardOfAProfileThatIsNotHereIsSkipped() = runBlocking {
        db.profileDao().insertAll(listOf(profile()))

        val skipped = store.apply(
            listOf(ChangeEntry(1, "a", earned("gx", profileId = "missing")), ChangeEntry(2, "b", earned("g1"))),
            cursor = 2,
        )

        // The foreign key fails for that change only. The rest is saved.
        assertEquals(listOf("REWARD_EARNED"), skipped)
        assertNull(db.rewardGrantDao().byId("gx"))
        assertEquals(listOf("g1"), db.rewardGrantDao().forProfile("p1").map { it.id })
        assertEquals(false, db.syncDao().state()!!.applying)
    }

    private fun serverItem(id: String, position: Int, createdOrder: Long) = ReviewItemDto(
        id = id,
        lessonId = "l1",
        profileId = "p1",
        position = position,
        question = "Q$position",
        answer = "A$position",
        hint = "",
        criteria = "",
        sourceQuote = "",
        origin = ReviewOrigin.BOOK,
        box = 1,
        dueDate = null,
        lastResultCorrect = null,
        createdOrder = createdOrder,
    )

    private fun rejected(lessonId: String) =
        Change.LessonDecided(lessonId, DecidedStatus.REJECTED, "", Subject.KHAC, 1, emptyList())

    // ---------- bootstrap ----------

    private val serverData = BootstrapAnswer(
        profiles = listOf(BootstrapProfile("p1", "Na", 2), BootstrapProfile("p2", "Bin", 4)),
        lessons = listOf(
            BootstrapLesson("l1", "p1", Subject.TIENG_VIET, "Bài 1", "Văn bản", true, 1_000, 2_000, 3_000),
            BootstrapLesson("lx", "missing", Subject.TOAN, "?", "", false, 1, null, null),
        ),
        items = listOf(
            ReviewItemDto("i1", "l1", "p1", 0, "Q", "A", "", "", "", ReviewOrigin.BOOK, 2, 20_405, true, 3_000_000),
            ReviewItemDto("ix", "lx", "p1", 0, "Q", "A", "", "", "", ReviewOrigin.BOOK, 1, null, null, 1),
            ReviewItemDto(
                "i2", "l1", "p1", 1, "Q2", "A2", "", "", "", ReviewOrigin.SIMILAR, 1, null, null, 3_000_001, "i1",
            ),
        ),
        cursor = 77,
        grants = listOf(
            RewardGrantDto("g1", "p1", "🍦", "Ăn kem", 3, 20_404, 9_000, null),
            RewardGrantDto("g2", "p2", "🍕", "Pizza", 5, 20_410, 10_000, 11_000),
            RewardGrantDto("gx", "missing", "🎁", "?", 1, 20_400, 1, null),
        ),
    )

    @Test
    fun restoreKeepsTheKidLook_aHalfLookIsNoLook() = runBlocking {
        val answer = serverData.copy(
            profiles = listOf(
                BootstrapProfile("p1", "Na", 2, KidAnimal.CAT, KidColor.PINK),
                BootstrapProfile("p2", "Bin", 4, KidAnimal.DOG, null),
            ),
        )

        assertTrue(store.restore(answer))

        val (na, bin) = db.profileDao().all()
        assertEquals(KidAnimal.CAT to KidColor.PINK, na.animal to na.color)
        assertEquals(null to null, bin.animal to bin.color)
    }

    @Test
    fun restoreWritesProfilesLessonsItemsAndCursorWithoutOutbox() = runBlocking {
        assertTrue(store.restore(serverData))

        assertEquals(listOf("p1", "p2"), db.profileDao().all().map { it.id })
        assertEquals(LessonStatus.READY, db.lessonDao().byId("l1")!!.status)
        assertNull(db.lessonDao().byId("lx")) // its profile is not there
        val (restored, similar) = db.reviewItemDao().forLesson("l1")
        assertEquals(2, restored.box)
        assertEquals(LocalDate.ofEpochDay(20_405), restored.dueDate)
        assertEquals(true, restored.lastResultCorrect)
        assertNull(restored.similarOf)
        assertEquals(ReviewOrigin.SIMILAR, similar.origin)
        assertEquals("i1", similar.similarOf)
        assertEquals(77L, store.pullCursor())
        assertTrue(db.outboxKeys().isEmpty())
        assertFalse(store.restore(serverData)) // profiles are there now
    }

    @Test
    fun restoreWritesTheVariantsAndTheNewItemColumns() = runBlocking {
        val item = serverData.items.first { it.lessonId == "l1" }
        val data = serverData.copy(
            items = serverData.items.map {
                if (it.id == item.id) {
                    it.copy(
                        everWrong = true,
                        bonusDate = 20_410,
                        queue = ReviewQueueState(it.id, true, 0, 0, retiredByParent = true),
                    )
                } else {
                    it
                }
            },
            reviewVariants = listOf(variantDto("v1", item.id, 1)),
        )

        assertTrue(store.restore(data))

        val row = db.reviewItemDao().byId(item.id)!!
        assertTrue(row.everWrong)
        assertEquals(LocalDate.ofEpochDay(20_410), row.bonusDate)
        assertTrue(row.retiredByParent)
        assertEquals(listOf("v1"), db.reviewVariantDao().forItem(item.id).map { it.id })
        assertTrue(db.outboxKeys().isEmpty())
        // The marker stays: the first pull still asks for the full list once.
        assertTrue(store.needsReviewVariantsRestore())
    }

    @Test
    fun restoreWritesTheGrantsAsSeen() = runBlocking {
        assertTrue(store.restore(serverData))

        // Seen: after a reinstall the child gets no popup for old rewards.
        val g1 = db.rewardGrantDao().byId("g1")!!
        assertEquals(LocalDate.ofEpochDay(20_404), g1.earnedOn)
        assertNull(g1.usedAt)
        assertTrue(g1.seenByKid)
        val g2 = db.rewardGrantDao().byId("g2")!!
        assertEquals("p2", g2.profileId)
        assertEquals(Instant.ofEpochMilli(11_000), g2.usedAt)
        assertTrue(g2.seenByKid)
        assertNull(db.rewardGrantDao().byId("gx")) // its profile is not there
        assertTrue(db.outboxKeys().isEmpty())
    }

    @Test
    fun ensureSampleProfilesUsesBootstrapFirst() = runBlocking {
        val withServer = RoomCheckRepository(
            db,
            tmp.newFolder(),
            json,
            bootstrap = Bootstrap(remote = { AppResult.Ok(serverData) }, store = store),
        )

        withServer.ensureSampleProfiles()

        assertEquals(listOf(KidProfile("p1", "Na", 2), KidProfile("p2", "Bin", 4)), withServer.profiles())
    }

    @Test
    fun ensureSampleProfilesCreatesNothingWhenOffline() = runBlocking {
        val offline = RoomCheckRepository(
            db,
            tmp.newFolder(),
            json,
            bootstrap = Bootstrap(remote = { AppResult.Error(AppError.Network) }, store = store),
        )

        val result = offline.ensureSampleProfiles()

        // No new ids while the server cannot be asked: a reinstall would otherwise make 4 children.
        assertEquals(AppResult.Error(AppError.Network), result)
        assertEquals(emptyList<KidProfile>(), offline.profiles())
        assertEquals(0, db.outboxKeys().count { it.first == "profiles" })
    }

    @Test
    fun ensureSampleProfilesSeedsWhenTheServerIsEmpty() = runBlocking {
        val empty = BootstrapAnswer(profiles = emptyList(), lessons = emptyList(), items = emptyList(), cursor = 0)
        val firstInstall = RoomCheckRepository(
            db,
            tmp.newFolder(),
            json,
            bootstrap = Bootstrap(remote = { AppResult.Ok(empty) }, store = store),
        )

        firstInstall.ensureSampleProfiles()

        assertEquals(listOf("Bé lớp 2", "Bé lớp 4"), firstInstall.profiles().map { it.nickname })
        // The sample profiles are kid data: they go to the server.
        assertEquals(2, db.outboxKeys().count { it.first == "profiles" })
    }
}
