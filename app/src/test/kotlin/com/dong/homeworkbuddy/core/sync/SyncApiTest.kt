package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.feature.check.Outcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

// The JSON must match server/src/shared/api.ts exactly: the zod schemas reject other shapes.
class SyncApiTest {
    private val backend = RecordingBackend()
    private val api = SyncApi(backend)

    private fun lastBody(): JsonObject = Json.parseToJsonElement(backend.calls.last().body!!).jsonObject

    @Test
    fun approveHasKindAndLeavesOutAMissingItemId() = runTest {
        backend.enqueue("""{"applied":true,"change":null,"message":null}""")

        api.decide(
            Decision.LessonApprove(
                decisionId = "d1",
                lessonId = "l1",
                title = "Bài 1",
                subject = Subject.TIENG_VIET,
                items = listOf(
                    DecisionItem(
                        question = "Hỏi",
                        answer = "Đáp",
                        hint = "",
                        criteria = "",
                        sourceQuote = "",
                        origin = ReviewOrigin.PARENT,
                    ),
                    DecisionItem("srv-1", "Hỏi 2", "Đáp 2", "G", "T", "Q", ReviewOrigin.BOOK),
                ),
            ),
        )

        assertEquals(
            RecordingBackend.Call("POST", "/api/device/decisions", backend.calls.single().body),
            backend.calls.single(),
        )
        val body = lastBody()
        assertEquals("lesson.approve", body["kind"]!!.jsonPrimitive.content)
        assertEquals("d1", body["decisionId"]!!.jsonPrimitive.content)
        assertEquals("TIENG_VIET", body["subject"]!!.jsonPrimitive.content)
        val items = body["items"]!!.jsonArray
        // zod: id is optional, so null is not allowed. A missing id must be left out.
        assertFalse(items[0].jsonObject.containsKey("id"))
        assertEquals("srv-1", items[1].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("PARENT", items[0].jsonObject["origin"]!!.jsonPrimitive.content)
        // zod: similarOf is optional, not nullable. The tablet never sets it, so the key is never there.
        assertTrue(items.none { it.jsonObject.containsKey("similarOf") })
        assertEquals(
            setOf("question", "answer", "hint", "criteria", "sourceQuote", "origin"),
            items[0].jsonObject.keys,
        )
    }

    @Test
    fun decisionItemWritesSimilarOfOnlyWhenSet() {
        val item = DecisionItem("n1", "Hỏi", "Đáp", "", "", "", ReviewOrigin.SIMILAR, similarOf = "root-1")

        val withValue = Json.parseToJsonElement(SyncJson.encodeToString(DecisionItem.serializer(), item)).jsonObject
        val without = Json.parseToJsonElement(
            SyncJson.encodeToString(DecisionItem.serializer(), item.copy(similarOf = null)),
        ).jsonObject

        assertEquals(JsonPrimitive("root-1"), withValue["similarOf"])
        assertEquals(JsonPrimitive("SIMILAR"), withValue["origin"])
        // SyncJson has explicitNulls = true, but @EncodeDefault(NEVER) still leaves a null out.
        assertFalse(without.containsKey("similarOf"))
    }

    @Test
    fun reviewItemReadsSimilarOf_missingOrNullIsNoGroup() {
        val base = """"lessonId":"l1","profileId":"p1","position":0,"question":"Q","answer":"A","hint":"",
            "criteria":"","sourceQuote":"","box":1,"dueDate":null,"lastResultCorrect":null,"createdOrder":5"""

        val old = SyncJson.decodeFromString(ReviewItemDto.serializer(), """{"id":"i1",$base,"origin":"BOOK"}""")
        val nullValue = SyncJson.decodeFromString(
            ReviewItemDto.serializer(),
            """{"id":"i2",$base,"origin":"PARENT","similarOf":null}""",
        )
        val similar = SyncJson.decodeFromString(
            ReviewItemDto.serializer(),
            """{"id":"i3",$base,"origin":"SIMILAR","similarOf":"i1"}""",
        )

        // A change_feed row from before §16 has no similarOf key.
        assertNull(old.similarOf)
        assertNull(nullValue.similarOf)
        assertEquals(ReviewOrigin.SIMILAR, similar.origin)
        assertEquals("i1", similar.similarOf)
    }

    @Test
    fun reviewItemEntityKeepsSimilarOf_forLessonDecidedAndBootstrap() {
        val dto =
            ReviewItemDto("i3", "l1", "p-dto", 1, "Q", "A", "H", "C", "S", ReviewOrigin.SIMILAR, 1, null, null, 7, "i1")

        val entity = dto.toEntity(profileId = "p-lesson")

        assertEquals("i1", entity.similarOf)
        assertEquals(ReviewOrigin.SIMILAR, entity.origin)
        assertEquals("p-lesson", entity.profileId)
        assertNull(dto.copy(similarOf = null).toEntity("p-lesson").similarOf)
    }

    @Test
    fun everyDecisionKindHasTheContractName() = runTest {
        val decisions = listOf(
            Decision.LessonReject("d", "l") to "lesson.reject",
            Decision.HelpCorrect("d", "h") to "help.correct",
            Decision.HelpWrong("d", "h", "ghi chú") to "help.wrong",
            Decision.HelpRegrade("d", "h", "45") to "help.regrade",
            Decision.HelpResolvePage("d", "h", "") to "help.resolve_page",
            Decision.ProfileUpdate("d", "p", "Na", 2) to "profile.update",
            Decision.RewardUse("d", "g") to "reward.use",
            Decision.ProfileLook("d", "p", KidAnimal.CAT, KidColor.PINK) to "profile.look",
        )
        for ((decision, kind) in decisions) {
            backend.enqueue("""{"applied":true,"change":null,"message":null}""")
            api.decide(decision)
            assertEquals(kind, lastBody()["kind"]!!.jsonPrimitive.content)
        }
        assertEquals(
            "45",
            Json.parseToJsonElement(backend.calls[3].body!!).jsonObject["answer"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun rewardUseHasOnlyKindDecisionIdAndGrantId() = runTest {
        backend.enqueue(
            """{"applied":true,"message":null,"change":{"seq":21,"decisionId":"d1","change":{"kind":"REWARD_USED",
              "grantId":"g1","usedAt":1700}}}""",
        )

        val answer = (api.decide(Decision.RewardUse("d1", "g1")) as AppResult.Ok).value

        assertEquals("/api/device/decisions", backend.calls.single().path)
        // zod object: kind, decisionId and grantId, nothing else.
        assertEquals(
            JsonObject(
                mapOf(
                    "kind" to JsonPrimitive("reward.use"),
                    "decisionId" to JsonPrimitive("d1"),
                    "grantId" to JsonPrimitive("g1"),
                ),
            ),
            lastBody(),
        )
        assertEquals(ChangeEntry(21, "d1", Change.RewardUsed("g1", 1_700)), answer.change)
    }

    @Test
    fun profileLookSendsTheContractShapeAndReadsTheChange() = runTest {
        backend.enqueue(
            """{"applied":true,"message":null,"change":{"seq":30,"decisionId":"d1","change":{"kind":"PROFILE_LOOK_SET",
              "profileId":"p1","animal":"TIGER","color":"BLUE"}}}""",
        )

        val answer = (
            api.decide(
                Decision.ProfileLook("d1", "p1", KidAnimal.TIGER, KidColor.BLUE),
            ) as AppResult.Ok
            ).value

        // CONTRACT.md §20.3: kind, decisionId, profileId, animal, color, nothing else. Enum names as text.
        assertEquals(
            JsonObject(
                mapOf(
                    "kind" to JsonPrimitive("profile.look"),
                    "decisionId" to JsonPrimitive("d1"),
                    "profileId" to JsonPrimitive("p1"),
                    "animal" to JsonPrimitive("TIGER"),
                    "color" to JsonPrimitive("BLUE"),
                ),
            ),
            lastBody(),
        )
        assertEquals(ChangeEntry(30, "d1", Change.ProfileLookSet("p1", KidAnimal.TIGER, KidColor.BLUE)), answer.change)
    }

    @Test
    fun pushWritesNullRowForADelete() = runTest {
        backend.enqueue("""{"acked":["questions:q1:7"]}""")
        val row = JsonObject(mapOf("_rowid" to JsonPrimitive(3), "id" to JsonPrimitive("a1"), "correct" to JsonNull))

        val answer = api.push(
            PushRequest(
                installId = "i1",
                appVersion = "0.1.0",
                rows = listOf(PushRow("questions", "q1", "D", 7, JsonNull), PushRow("attempts", "a1", "U", 8, row)),
            ),
        )

        assertEquals(AppResult.Ok(PushAnswer(listOf("questions:q1:7"))), answer)
        assertEquals("/api/device/sync/push", backend.calls.single().path)
        val rows = lastBody()["rows"]!!.jsonArray
        assertTrue(rows[0].jsonObject.containsKey("row"))
        assertEquals(JsonNull, rows[0].jsonObject["row"])
        assertEquals(JsonNull, rows[1].jsonObject["row"]!!.jsonObject["correct"])
        assertEquals(7L, rows[0].jsonObject["seq"]!!.jsonPrimitive.content.toLong())
        assertEquals("i1", lastBody()["installId"]!!.jsonPrimitive.content)
    }

    @Test
    fun pullReadsEveryChangeKind() = runTest {
        backend.enqueue(
            """
            {"changes":[
              {"seq":11,"decisionId":"00000000-0000-4000-8000-000000000001","change":{"kind":"LESSON_DECIDED",
                "lessonId":"l1","status":"READY","title":"Bài 1","subject":"TOAN","reviewedAt":1000,
                "items":[{"id":"i1","lessonId":"l1","profileId":"p1","position":0,"question":"Q","answer":"A",
                  "hint":"","criteria":"","sourceQuote":"","origin":"GENERATED","box":1,"dueDate":null,
                  "lastResultCorrect":null,"createdOrder":1000000},
                  {"id":"i2","lessonId":"l1","profileId":"p1","position":1,"question":"Q2","answer":"A2",
                  "hint":"","criteria":"","sourceQuote":"","origin":"SIMILAR","box":1,"dueDate":null,
                  "lastResultCorrect":null,"createdOrder":1000001,"similarOf":"i1"}]}},
              {"seq":12,"decisionId":"00000000-0000-4000-8000-000000000002","change":{"kind":"HELP_RESOLVED",
                "helpId":"h1","questionId":"q1","note":"","resolvedAt":2000,
                "questionPatch":{"status":"CORRECT","outcome":"BY_PARENT","messageForKid":"Đúng","hints":[]}}},
              {"seq":13,"decisionId":"00000000-0000-4000-8000-000000000003","change":{"kind":"HELP_RESOLVED",
                "helpId":"h2","questionId":null,"note":"Đã xem","resolvedAt":3000,"questionPatch":null}},
              {"seq":14,"decisionId":"00000000-0000-4000-8000-000000000004","change":{"kind":"PROFILE_UPDATED",
                "profileId":"p1","nickname":"Bông","grade":3}},
              {"seq":15,"decisionId":"00000000-0000-4000-8000-000000000005","change":{"kind":"PIN_SET",
                "salt":null,"hash":null,"iterations":120000}}
            ],"cursor":15,"extra":"ignored"}
            """.trimIndent(),
        )

        val answer = (api.pull(10) as AppResult.Ok).value

        assertEquals("/api/device/sync/pull?after=10&reviewQueue=1&variants=1", backend.calls.single().path)
        assertEquals(15L, answer.cursor)
        val lesson = answer.changes[0].change as Change.LessonDecided
        assertEquals(DecidedStatus.READY, lesson.status)
        assertEquals(Subject.TOAN, lesson.subject)
        assertNull(lesson.items[0].dueDate)
        assertNull(lesson.items[0].similarOf)
        assertEquals(ReviewOrigin.SIMILAR, lesson.items[1].origin)
        assertEquals("i1", lesson.items[1].similarOf)
        val help = answer.changes[1].change as Change.HelpResolved
        assertEquals(
            QuestionPatch(PatchStatus.CORRECT, Outcome.BY_PARENT, null, null, "Đúng", emptyList()),
            help.questionPatch,
        )
        assertNull((answer.changes[2].change as Change.HelpResolved).questionPatch)
        assertEquals(Change.ProfileUpdated("p1", "Bông", 3), answer.changes[3].change)
        assertEquals(Change.PinSet(null, null, 120_000), answer.changes[4].change)
    }

    @Test
    fun pullReadsTheRewardChanges() = runTest {
        backend.enqueue(
            """
            {"changes":[
              {"seq":16,"decisionId":"00000000-0000-4000-8000-000000000006","change":{"kind":"REWARD_EARNED",
                "grantId":"g1","profileId":"p1","emoji":"🍦","title":"Ăn kem","streakDays":3,
                "earnedOn":20404,"earnedAt":1762920000000}},
              {"seq":17,"decisionId":"00000000-0000-4000-8000-000000000007","change":{"kind":"REWARD_USED",
                "grantId":"g1","usedAt":1763000000000}}
            ],"cursor":17}
            """.trimIndent(),
        )

        val answer = (api.pull(15) as AppResult.Ok).value

        assertEquals(
            Change.RewardEarned("g1", "p1", "🍦", "Ăn kem", 3, 20_404, 1_762_920_000_000),
            answer.changes[0].change,
        )
        assertEquals(Change.RewardUsed("g1", 1_763_000_000_000), answer.changes[1].change)
    }

    // ---------- §18: review variants ----------

    @Test
    fun pullAsksForVariants_andRestoreModesAreSeparate() = runTest {
        repeat(3) { backend.enqueue("""{"changes":[],"cursor":0}""") }

        api.pull(0, restoreReviewQueue = true, restoreVariants = false)
        api.pull(0, restoreReviewQueue = false, restoreVariants = true)
        api.pull(0, restoreReviewQueue = true, restoreVariants = true)

        assertEquals(
            listOf(
                "/api/device/sync/pull?after=0&reviewQueue=restore&variants=1",
                "/api/device/sync/pull?after=0&reviewQueue=1&variants=restore",
                "/api/device/sync/pull?after=0&reviewQueue=restore&variants=restore",
            ),
            backend.calls.map { it.path },
        )
    }

    @Test
    fun pullReadsReviewVariantsChanged_theRestoreList_andRetiredByParent() = runTest {
        backend.enqueue(
            """
            {"changes":[
              {"seq":21,"decisionId":"d21","change":{"kind":"REVIEW_VARIANTS_CHANGED","itemId":"i1","variants":[
                {"id":"v1","itemId":"i1","position":1,"question":"Q1","answer":"A1","hint":"H1","criteria":"C1"},
                {"id":"v2","itemId":"i1","position":2,"question":"Q2","answer":"A2","hint":"","criteria":""}]}},
              {"seq":22,"decisionId":"d22","change":{"kind":"REVIEW_VARIANTS_CHANGED","itemId":"i2","variants":[]}},
              {"seq":23,"decisionId":"d23","change":{"kind":"REVIEW_ITEM_MANAGED","queue":{"itemId":"i3",
                "retired":true,"skipRevision":0,"skippedRevision":0,"retiredByParent":true}}},
              {"seq":24,"decisionId":"d24","change":{"kind":"REVIEW_ITEM_MANAGED","queue":{"itemId":"i4",
                "retired":false,"skipRevision":1,"skippedRevision":0}}}
            ],"cursor":24,
            "reviewVariants":[{"id":"v1","itemId":"i1","position":1,"question":"Q1","answer":"A1","hint":"H1",
              "criteria":"C1"}]}
            """.trimIndent(),
        )

        val answer = (api.pull(20) as AppResult.Ok).value

        val v1 = ReviewVariantDto("v1", "i1", 1, "Q1", "A1", "H1", "C1")
        assertEquals(
            Change.ReviewVariantsChanged("i1", listOf(v1, ReviewVariantDto("v2", "i1", 2, "Q2", "A2", "", ""))),
            answer.changes[0].change,
        )
        // An empty list: the item has no READY variant any more.
        assertEquals(Change.ReviewVariantsChanged("i2", emptyList()), answer.changes[1].change)
        assertEquals(
            ReviewQueueState("i3", retired = true, skipRevision = 0, skippedRevision = 0, retiredByParent = true),
            (answer.changes[2].change as Change.ReviewItemManaged).queue,
        )
        // An older server sends no retiredByParent: false.
        assertFalse((answer.changes[3].change as Change.ReviewItemManaged).queue.retiredByParent)
        assertEquals(listOf(v1), answer.reviewVariants)
        assertNull(answer.reviewQueue)
    }

    @Test
    fun pullWithoutTheVariantsField_hasNoRestoreList() = runTest {
        backend.enqueue("""{"changes":[],"cursor":3}""")

        assertNull((api.pull(3) as AppResult.Ok).value.reviewVariants)
    }

    @Test
    fun reviewItemReadsEverWrongAndBonusDate_missingMeansFalseAndNull() {
        val base = """"lessonId":"l1","profileId":"p1","position":0,"question":"Q","answer":"A","hint":"",
            "criteria":"","sourceQuote":"","origin":"BOOK","box":3,"dueDate":20405,"lastResultCorrect":false,
            "createdOrder":1"""

        val old = SyncJson.decodeFromString(ReviewItemDto.serializer(), """{"id":"i1",$base}""")
        val new = SyncJson.decodeFromString(
            ReviewItemDto.serializer(),
            """{"id":"i2",$base,"everWrong":true,"bonusDate":20410,
              "queue":{"itemId":"i2","retired":true,"skipRevision":0,"skippedRevision":0,"retiredByParent":true}}""",
        )

        assertFalse(old.everWrong)
        assertNull(old.bonusDate)
        assertTrue(new.everWrong)
        assertEquals(20_410L, new.bonusDate)
        val entity = new.toEntity(profileId = "p1")
        assertTrue(entity.everWrong)
        assertEquals(LocalDate.ofEpochDay(20_410), entity.bonusDate)
        assertTrue(entity.retiredByParent)
        assertTrue(entity.retired)
        val oldEntity = old.toEntity(profileId = "p1")
        assertFalse(oldEntity.everWrong || oldEntity.retiredByParent)
        assertNull(oldEntity.bonusDate)
    }

    @Test
    fun bootstrapReadsTheVariants_missingIsNull() = runTest {
        backend.enqueue(
            """{"profiles":[],"lessons":[],"items":[],"cursor":5,"reviewVariants":[
              {"id":"v1","itemId":"i1","position":1,"question":"Q","answer":"A","hint":"H","criteria":"C"}]}""",
        )
        backend.enqueue("""{"profiles":[],"lessons":[],"items":[],"cursor":5}""")

        val answer = (api.bootstrap() as AppResult.Ok).value
        val older = (api.bootstrap() as AppResult.Ok).value

        assertEquals(listOf(ReviewVariantDto("v1", "i1", 1, "Q", "A", "H", "C")), answer.reviewVariants)
        assertNull(older.reviewVariants)
    }

    @Test
    fun patchWithConfirmedMathIsRead() = runTest {
        backend.enqueue(
            """{"applied":true,"message":null,"change":{"seq":1,"decisionId":"x","change":{"kind":"HELP_RESOLVED",
              "helpId":"h1","questionId":"q1","note":"Anh/chị đã sửa chữ app đọc.","resolvedAt":5,
              "questionPatch":{"status":"INCORRECT","outcome":null,"confirmedAnswer":"27 + 18 = 46",
              "confirmedMath":{"left":"27","op":"+","right":"18","result":"46","blank":"RESULT"},
              "messageForKid":"Chưa đúng","hints":["a","b"]}}}}
            """.trimIndent(),
        )

        val answer = (api.decide(Decision.HelpRegrade("x", "h1", "46")) as AppResult.Ok).value

        val patch = (answer.change!!.change as Change.HelpResolved).questionPatch!!
        assertEquals("27 + 18 = 46", patch.confirmedAnswer)
        assertEquals(MathItem("27", "+", "18", "46", MathBlank.RESULT), patch.confirmedMath)
        assertNull(patch.outcome)
    }

    @Test
    fun bootstrapIsRead() = runTest {
        backend.enqueue(
            """{"profiles":[{"id":"p1","nickname":"Na","grade":2}],
              "lessons":[{"id":"l1","profileId":"p1","subject":"TIENG_VIET","title":"T","sourceText":"S",
                "extracted":true,"createdAt":1,"submittedAt":2,"reviewedAt":null}],
              "items":[],"cursor":42}""",
        )

        val answer = (api.bootstrap() as AppResult.Ok).value

        assertEquals("/api/device/bootstrap", backend.calls.single().path)
        assertEquals(listOf(BootstrapProfile("p1", "Na", 2)), answer.profiles)
        assertNull(answer.lessons.single().reviewedAt)
        assertEquals(42L, answer.cursor)
        // An older server sends no grants field: still a valid answer.
        assertEquals(emptyList<RewardGrantDto>(), answer.grants)
    }

    @Test
    fun bootstrapReadsTheKidLook_nullOrMissingIsNoLook() = runTest {
        backend.enqueue(
            """{"profiles":[{"id":"p1","nickname":"Na","grade":2,"animal":"CAT","color":"PURPLE"},
              {"id":"p2","nickname":"Bin","grade":4,"animal":null,"color":null}],"lessons":[],"items":[],"cursor":1}""",
        )

        val answer = (api.bootstrap() as AppResult.Ok).value

        assertEquals(
            listOf(
                BootstrapProfile("p1", "Na", 2, KidAnimal.CAT, KidColor.PURPLE),
                BootstrapProfile("p2", "Bin", 4, null, null),
            ),
            answer.profiles,
        )
    }

    @Test
    fun bootstrapReadsSimilarItems() = runTest {
        backend.enqueue(
            """{"profiles":[],"lessons":[],"cursor":6,"items":[
              {"id":"i1","lessonId":"l1","profileId":"p1","position":0,"question":"Q","answer":"A","hint":"",
                "criteria":"","sourceQuote":"","origin":"BOOK","box":2,"dueDate":20405,"lastResultCorrect":true,
                "createdOrder":1,"similarOf":null},
              {"id":"i2","lessonId":"l1","profileId":"p1","position":1,"question":"Q2","answer":"A2","hint":"",
                "criteria":"","sourceQuote":"","origin":"SIMILAR","box":1,"dueDate":null,"lastResultCorrect":null,
                "createdOrder":2,"similarOf":"i1"}]}""",
        )

        val answer = (api.bootstrap() as AppResult.Ok).value

        assertEquals(listOf(null, "i1"), answer.items.map { it.similarOf })
        assertEquals(listOf(ReviewOrigin.BOOK, ReviewOrigin.SIMILAR), answer.items.map { it.origin })
    }

    @Test
    fun bootstrapReadsTheGrants() = runTest {
        backend.enqueue(
            """{"profiles":[],"lessons":[],"items":[],"cursor":5,"grants":[
              {"grantId":"g1","profileId":"p1","emoji":"🍦","title":"Ăn kem","streakDays":3,"earnedOn":20404,
                "earnedAt":1000,"usedAt":null},
              {"grantId":"g2","profileId":"p1","emoji":"🍕","title":"Pizza","streakDays":5,"earnedOn":20410,
                "earnedAt":2000,"usedAt":3000}]}""",
        )

        val answer = (api.bootstrap() as AppResult.Ok).value

        assertEquals(
            listOf(
                RewardGrantDto("g1", "p1", "🍦", "Ăn kem", 3, 20_404, 1_000, null),
                RewardGrantDto("g2", "p1", "🍕", "Pizza", 5, 20_410, 2_000, 3_000),
            ),
            answer.grants,
        )
    }

    @Test
    fun answerOfTheWrongShapeIsBadResponse() = runTest {
        backend.enqueue("""{"acked":"not a list"}""")

        val answer = api.push(PushRequest("i", "v", emptyList()))

        assertTrue((answer as AppResult.Error).error is AppError.BadResponse)
    }

    @Test
    fun errorsPassThrough() = runTest {
        backend.enqueue(AppError.Network)

        assertEquals(AppResult.Error(AppError.Network), api.pull(0))
    }

    @Test
    fun winnerOfAlreadyDecided() {
        val body = """{"code":"ALREADY_DECIDED","message":"x","winner":{"seq":9,"decisionId":"w",
            "change":{"kind":"LESSON_DECIDED","lessonId":"l1","status":"REJECTED","title":"T","subject":"KHAC",
            "reviewedAt":7,"items":[]}}}"""

        val winner = SyncApi.winnerOf(AppError.Rejected("ALREADY_DECIDED", body))

        assertEquals(9L, winner!!.seq)
        assertEquals(DecidedStatus.REJECTED, (winner.change as Change.LessonDecided).status)
        assertNull(SyncApi.winnerOf(AppError.Rejected("ALREADY_DECIDED", """{"code":"ALREADY_DECIDED"}""")))
        assertNull(SyncApi.winnerOf(AppError.Rejected("ALREADY_DECIDED", "not json")))
    }
}
