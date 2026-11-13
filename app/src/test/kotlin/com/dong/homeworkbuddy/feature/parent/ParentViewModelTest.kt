package com.dong.homeworkbuddy.feature.parent

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.ai.ImageQuality
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.sync.Change
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.DecidedStatus
import com.dong.homeworkbuddy.core.sync.Decision
import com.dong.homeworkbuddy.core.sync.DecisionAnswer
import com.dong.homeworkbuddy.core.sync.DecisionItem
import com.dong.homeworkbuddy.core.sync.PatchStatus
import com.dong.homeworkbuddy.core.sync.QuestionPatch
import com.dong.homeworkbuddy.core.sync.SyncJson
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.FakeCheckRepository
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.ImagePrep
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.Outcome
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.help.FakeHelpRepository
import com.dong.homeworkbuddy.feature.help.FakeParentDataSource
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.review.FakeLessonRepository
import com.dong.homeworkbuddy.feature.review.LessonStatus
import com.dong.homeworkbuddy.feature.review.ReviewItemDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.Base64

// PinStore uses a real DataStore on IO threads, so an action can end after the call returns.
// Each test waits with idle() before it reads the state. The other fakes answer at once.
// The decision "server" is FakeDecisionSender; FakeChangeSink applies answers like RoomSyncStore.
@OptIn(ExperimentalCoroutinesApi::class)
class ParentViewModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var pinStore: PinStore
    private val clock = FixedAppClock(Instant.parse("2026-11-11T09:30:00Z"))
    private val checkRepo = FakeCheckRepository(
        listOf(
            KidProfile(id = "kid-2", nickname = "Na", grade = 2),
            KidProfile(id = "kid-4", nickname = "Bin", grade = 4),
        ),
    )
    private val helpRepo = FakeHelpRepository(
        profileOf = { checkRepo.profile(it.profileId) },
        questionOf = { request ->
            val sessionId = request.sessionId
            val questionId = request.questionId
            if (sessionId == null || questionId == null) {
                null
            } else {
                checkRepo.questions(sessionId).firstOrNull { it.id == questionId }
            }
        },
    )
    private val parentData = FakeParentDataSource()
    private val lessonRepo = FakeLessonRepository(
        profiles = listOf(KidProfile(id = "kid-2", nickname = "Na", grade = 2), KidProfile("kid-4", "Bin", 4)),
    )
    private val lessonAi = FakeExtractAi()
    private val sender = FakeDecisionSender(now = { clock.now() })
    private val changes = FakeChangeSink(helpRepo, checkRepo, lessonRepo, sender)
    private val notices = FakeSyncNotices()
    private val sync = FakeParentSync()
    private var ids = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = storeScope) {
            tmp.newFolder().resolve("parent_pin.preferences_pb")
        }
        // Low iteration count so the tests run fast.
        pinStore = PinStore(dataStore, now = { clock.now() }, iterations = 1_000)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        storeScope.cancel()
    }

    private fun newViewModel() = ParentViewModel(
        pinStore = pinStore,
        helpRepository = helpRepo,
        checkRepository = checkRepo,
        parentData = parentData,
        lessonRepository = lessonRepo,
        lessonAi = lessonAi,
        imagePrep = ImagePrep { file ->
            AppResult.Ok(PreparedImage(file.nameWithoutExtension, byteArrayOf(1), 10, 10))
        },
        decisions = sender,
        changes = changes,
        notices = notices,
        sync = sync,
        clock = clock,
        newId = { "decision-${++ids}" },
    )

    /** Waits until every action has ended, then returns the state. */
    private suspend fun ParentViewModel.idle(): ParentUiState = uiState.first { !it.busy }

    /** A view model on Home, after the right PIN. */
    private suspend fun home(): ParentViewModel {
        pinStore.set(PIN)
        val vm = newViewModel()
        vm.idle()
        vm.onEnterPin(PIN)
        assertEquals(ParentStep.Home, vm.idle().step)
        return vm
    }

    /** A view model on the detail of [requestId]. */
    private suspend fun detail(requestId: String = "h1"): ParentViewModel {
        val vm = home()
        vm.onOpenHelp(requestId)
        assertEquals(ParentStep.HelpDetail(requestId), vm.idle().step)
        return vm
    }

    private suspend fun addQuestion(question: CheckQuestion) {
        checkRepo.updateQuestion(question)
        checkRepo.updates.clear()
    }

    private fun addRequest(
        id: String = "h1",
        questionId: String? = "q0",
        reason: HelpReason = HelpReason.CANNOT_GRADE,
        createdAt: Instant = Instant.parse("2026-11-11T09:00:00Z"),
    ) = helpRepo.add(
        FakeHelpRepository.openRequest(id = id, questionId = questionId, reason = reason, createdAt = createdAt),
    )

    // ---------- PIN ----------

    @Test
    fun noPinStartsOnSetPin() = runTest {
        assertEquals(ParentStep.SetPin, newViewModel().idle().step)
    }

    @Test
    fun setPinChecksFormatAndMatchThenOpensHome() = runTest {
        val vm = newViewModel()
        vm.idle()

        vm.onSetPin("12", "12")
        assertEquals("Mã PIN gồm 4–6 chữ số.", vm.idle().pinMessage)
        vm.onSetPin("1234", "1235")
        assertEquals("Hai lần nhập không giống nhau.", vm.idle().pinMessage)
        assertTrue(!pinStore.hasPin())

        vm.onSetPin("1234", "1234")

        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertNull(state.pinMessage)
        assertEquals(PinCheck.Ok, pinStore.verify("1234"))
    }

    @Test
    fun setPinNeverReplacesAnExistingPin() = runTest {
        val vm = newViewModel()
        vm.idle()
        // Another screen set a PIN after this one opened.
        pinStore.set(PIN)

        vm.onSetPin("9999", "9999")

        assertEquals(ParentStep.EnterPin, vm.idle().step)
        assertEquals(PinCheck.Ok, pinStore.verify(PIN))
    }

    @Test
    fun withPinStartsOnEnterPinAndWrongPinShowsMessage() = runTest {
        pinStore.set(PIN)
        val vm = newViewModel()
        assertEquals(ParentStep.EnterPin, vm.idle().step)

        vm.onEnterPin("0000")

        val state = vm.idle()
        assertEquals(ParentStep.EnterPin, state.step)
        assertEquals("Sai mã PIN.", state.pinMessage)
    }

    @Test
    fun fiveWrongPinsLockForOneMinute() = runTest {
        pinStore.set(PIN)
        val vm = newViewModel()
        vm.idle()
        val until = clock.now().plus(Duration.ofMinutes(1))

        repeat(5) {
            vm.onEnterPin("0000")
            vm.idle()
        }
        assertEquals(ParentStep.Locked(until), vm.idle().step)

        clock.instant = clock.instant.plusSeconds(59)
        vm.onEnterPin(PIN)
        assertEquals(ParentStep.Locked(until), vm.idle().step)

        clock.instant = until
        vm.onEnterPin(PIN)
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    @Test
    fun newViewModelAsksForThePinAgain() = runTest {
        home()

        assertEquals(ParentStep.EnterPin, newViewModel().idle().step)
    }

    // ---------- Sync when parent mode opens ----------

    @Test
    fun openingParentModeSyncsOnce() = runTest {
        newViewModel().idle()

        assertEquals(1, sync.calls)
    }

    @Test
    fun pinSetOnTheWebDuringTheFirstSyncShowsEnterPin() = runTest {
        sync.onSync = {
            val salt = PinHasher.newSalt()
            val hash = PinHasher.hash("8642", salt, 100_000)
            pinStore.setHash(
                Base64.getEncoder().encodeToString(salt),
                Base64.getEncoder().encodeToString(hash),
                100_000,
            )
        }

        val vm = newViewModel()

        // The sync writes the PIN on an IO thread after the first PIN check, so wait for the step to change.
        // If it never changes, runTest fails on its timeout.
        vm.uiState.first { it.step == ParentStep.EnterPin && !it.busy }
        vm.onEnterPin("8642")
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    @Test
    fun syncErrorStillOpensParentMode() = runTest {
        sync.onSync = { throw IllegalStateException("database is locked") }
        pinStore.set(PIN)

        val vm = newViewModel()

        assertEquals(ParentStep.EnterPin, vm.idle().step)
        assertNull(vm.idle().message)
    }

    // ---------- Home ----------

    @Test
    fun homeShowsOpenRequestsStatsAndProfiles() = runTest {
        addQuestion(question(label = "Bài 2a", type = QuestionType.ARITHMETIC))
        addRequest(id = "h1")
        addRequest(
            id = "h2",
            questionId = null,
            reason = HelpReason.UNREADABLE,
            createdAt = Instant.parse("2026-11-11T09:10:00Z"),
        )

        val state = home().idle()

        assertEquals(
            listOf(
                HelpRequestSummary(
                    "h2",
                    "Na",
                    HelpReason.UNREADABLE,
                    null,
                    null,
                    Instant.parse("2026-11-11T09:10:00Z"),
                ),
                HelpRequestSummary(
                    "h1",
                    "Na",
                    HelpReason.CANNOT_GRADE,
                    "Bài 2a",
                    "Toán",
                    Instant.parse("2026-11-11T09:00:00Z"),
                ),
            ),
            state.openRequests,
        )
        assertEquals(parentData.stats, state.stats)
        assertEquals(listOf("Na", "Bin"), state.profiles.map { it.nickname })
    }

    @Test
    fun homeDoesNotListOrCountReviewExplainRequests() = runTest {
        addRequest(id = "h1")
        helpRepo.add(
            FakeHelpRepository.openRequest(
                id = "h2",
                sessionId = null,
                questionId = null,
                reason = HelpReason.REVIEW_EXPLAIN,
                createdAt = Instant.parse("2026-11-11T09:30:00Z"),
                reviewItemId = "i1",
                reviewSessionId = "rs1",
            ),
        )

        val state = home().idle()

        // The parent answers "Nhờ anh/chị giải thích" on the web only (server/CONTRACT.md §16).
        assertEquals(listOf("h1"), state.openRequests.map { it.id })
    }

    @Test
    fun homeShowsUnseenNoticesUntilDismissed() = runTest {
        notices.add("Bài này đã được xử lý trên web", clock.now())
        val vm = home()
        assertEquals(listOf("Bài này đã được xử lý trên web"), vm.idle().notices.map { it.text })

        vm.onDismissNotice("n1")

        assertTrue(vm.idle().notices.isEmpty())
        assertEquals(setOf("n1"), notices.seen)
        // Still gone after Home loads again.
        vm.onOpenProfiles()
        vm.idle()
        vm.onBack()
        assertTrue(vm.idle().notices.isEmpty())
    }

    @Test
    fun loadErrorStillShowsHomeWithMessage() = runTest {
        helpRepo.openError = IllegalStateException("database is locked")

        val state = home().idle()

        assertEquals(ParentStep.Home, state.step)
        assertEquals("Có lỗi, anh/chị thử lại nhé.", state.message)
    }

    @Test
    fun openingMissingRequestShowsMessage() = runTest {
        val vm = home()

        vm.onOpenHelp("missing")

        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertEquals("Không tìm thấy yêu cầu này.", state.message)
    }

    // ---------- Đúng / Sai: decision first ----------

    @Test
    fun markCorrectOnWrongMathAsksFirstThenCancelSendsNothing() = runTest {
        addQuestion(question()) // 27 + 18 = 44 is wrong
        addRequest()
        val vm = detail()

        vm.onMarkCorrect("h1")

        assertEquals(WrongMathWarning("h1", "27 + 18 = 44", "45"), vm.idle().wrongMathWarning)
        assertTrue(sender.sent.isEmpty())

        vm.onCancelMarkCorrect()

        assertNull(vm.idle().wrongMathWarning)
        assertTrue(sender.sent.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    @Test
    fun markCorrectOnWrongMathThenConfirmSendsTheDecision() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onMarkCorrect("h1")
        vm.onConfirmMarkCorrect("h1")

        assertNull(vm.idle().wrongMathWarning)
        assertEquals(listOf(Decision.HelpCorrect("decision-1", "h1")), sender.sent)
        assertEquals(QuestionStatus.CORRECT, checkRepo.question("q0").status)
    }

    @Test
    fun confirmWithoutWarningDoesNothing() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onConfirmMarkCorrect("h1")

        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun markCorrectSendsFirstThenAppliesTheAnswer() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT), hints = listOf("Gợi ý cũ")))
        addRequest()
        // Nothing may change on the tablet before the server answered.
        checkRepo.onUpdate = { assertEquals(1, sender.sent.size) }
        val vm = detail()

        vm.onMarkCorrect("h1")

        assertEquals(listOf(Decision.HelpCorrect("decision-1", "h1")), sender.sent)
        assertEquals(listOf(1), changes.sentBeforeEachApply)
        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.CORRECT, saved.status)
        assertEquals(Outcome.BY_PARENT, saved.outcome)
        assertTrue(saved.hints.isEmpty())
        assertEquals(listOf(FakeHelpRepository.Resolved("h1", "", clock.now())), helpRepo.resolved)
        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertTrue(state.openRequests.isEmpty())
    }

    @Test
    fun markWrongSendsTheTrimmedNote() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onMarkWrong("h1", "  Em xem lại hàng chục nhé.  ")

        assertEquals(listOf(Decision.HelpWrong("decision-1", "h1", "Em xem lại hàng chục nhé.")), sender.sent)
        assertEquals(QuestionStatus.INCORRECT, checkRepo.question("q0").status)
        assertEquals("Em xem lại hàng chục nhé.", checkRepo.question("q0").messageForKid)
        assertEquals(HelpStatus.RESOLVED, helpRepo.request("h1").status)
    }

    @Test
    fun longNoteIsCutToTheServerLimit() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onMarkWrong("h1", "a".repeat(600))

        assertEquals(500, (sender.sent.single() as Decision.HelpWrong).note.length)
    }

    @Test
    fun networkErrorChangesNothingAndShowsMessage() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        sender.answers.addLast(AppResult.Error(AppError.Network))
        val vm = detail()

        vm.onMarkCorrect("h1")

        val state = vm.idle()
        assertEquals("Chưa gửi được, kiểm tra mạng rồi thử lại.", state.message)
        assertEquals(ParentStep.HelpDetail("h1"), state.step)
        assertTrue(changes.applied.isEmpty())
        assertTrue(checkRepo.updates.isEmpty())
        assertEquals(HelpStatus.OPEN, helpRepo.request("h1").status)
    }

    @Test
    fun retryAfterNetworkErrorKeepsTheDecisionId() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        addRequest(id = "h2")
        sender.answers.addLast(AppResult.Error(AppError.Network))
        val vm = detail()

        vm.onMarkCorrect("h1")
        vm.idle()
        // The parent tries again, even with another button: the same decision for the server.
        vm.onMarkWrong("h1", "")
        vm.idle()
        vm.onOpenHelp("h2")
        vm.idle()
        vm.onMarkWrong("h2", "")
        vm.idle()

        assertEquals(listOf("decision-1", "decision-1", "decision-2"), sender.sent.map { it.decisionId })
        assertEquals(HelpStatus.RESOLVED, helpRepo.request("h1").status)
    }

    @Test
    fun alreadyDecidedOnTheWebAppliesTheWinnerAndAddsANotice() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        val winner = ChangeEntry(
            seq = 40,
            decisionId = "web-1",
            change = Change.HelpResolved(
                helpId = "h1",
                questionId = "q0",
                note = "Từ web",
                resolvedAt = 1_000,
                questionPatch = QuestionPatch(PatchStatus.INCORRECT, null, null, null, "Từ web", listOf("G1")),
            ),
        )
        sender.answers.addLast(AppResult.Error(AppError.Rejected("ALREADY_DECIDED", alreadyDecided(winner))))
        val vm = detail()

        vm.onMarkCorrect("h1")

        val state = vm.idle()
        assertEquals(listOf(winner), changes.applied)
        assertEquals(QuestionStatus.INCORRECT, checkRepo.question("q0").status)
        assertEquals("Từ web", helpRepo.request("h1").parentNote)
        assertEquals(ParentStep.Home, state.step)
        assertEquals(listOf("Câu này đã được xử lý trên web"), state.notices.map { it.text })
    }

    @Test
    fun alreadyDecidedWithABrokenBodyChangesNothing() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        sender.answers.addLast(AppResult.Error(AppError.Rejected("ALREADY_DECIDED", "{}")))
        val vm = detail()

        vm.onMarkCorrect("h1")

        assertEquals("Có lỗi, anh/chị thử lại nhé.", vm.idle().message)
        assertTrue(changes.applied.isEmpty())
    }

    @Test
    fun answerForARequestThatIsNotOpenAnyMoreDoesNotChangeTheQuestion() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        val vm = detail()
        // A pull resolved it meanwhile.
        helpRepo.resolve("h1", "web", clock.now())
        helpRepo.resolved.clear()

        vm.onMarkCorrect("h1")

        assertEquals(1, changes.applied.size)
        assertTrue(checkRepo.updates.isEmpty())
        assertTrue(helpRepo.resolved.isEmpty())
    }

    @Test
    fun notFoundPushesOnceAndSendsTheSameDecisionAgain() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        // The request was still in the outbox: the server did not know it yet.
        sender.answers.addLast(
            AppResult.Error(AppError.Rejected("NOT_FOUND", """{"code":"NOT_FOUND","message":"x"}""")),
        )
        val vm = detail()
        val syncsBefore = sync.calls

        vm.onMarkCorrect("h1")

        assertEquals(syncsBefore + 1, sync.calls)
        assertEquals(listOf("decision-1", "decision-1"), sender.sent.map { it.decisionId })
        assertEquals(HelpStatus.RESOLVED, helpRepo.request("h1").status)
    }

    @Test
    fun notFoundTwiceShowsMessage() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT)))
        addRequest()
        repeat(2) { sender.answers.addLast(AppResult.Error(AppError.Rejected("NOT_FOUND", "{}"))) }
        val vm = detail()

        vm.onMarkCorrect("h1")

        assertEquals("Không tìm thấy yêu cầu này.", vm.idle().message)
        assertTrue(changes.applied.isEmpty())
    }

    @Test
    fun markCorrectOnOtherRequestDoesNothing() = runTest {
        addQuestion(question())
        addRequest(id = "h1")
        addRequest(id = "h2")
        val vm = detail("h1")

        vm.onMarkCorrect("h2")

        assertTrue(sender.sent.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    // ---------- Regrade (help.regrade) ----------

    @Test
    fun regradeSendsTheTypedAnswerAndAppliesThePatch() = runTest {
        val math = MathItem("27", "+", "18", "44", MathBlank.RESULT)
        addQuestion(question(math = math, confirmedMath = math, readFixedByKid = true))
        addRequest()
        val fixed = math.copy(result = "45")
        sender.answers.addLast(
            AppResult.Ok(
                sender.applied(
                    Change.HelpResolved(
                        helpId = "h1",
                        questionId = "q0",
                        note = "Anh/chị đã sửa chữ app đọc.",
                        resolvedAt = clock.now().toEpochMilli(),
                        questionPatch = QuestionPatch(
                            PatchStatus.CORRECT,
                            Outcome.BY_PARENT,
                            "27 + 18 = 45",
                            fixed,
                            "Anh/chị đã xem: em làm đúng rồi!",
                            emptyList(),
                        ),
                    ),
                ),
            ),
        )
        val vm = detail()

        vm.onRegrade("h1", " 45 ")

        assertEquals(listOf(Decision.HelpRegrade("decision-1", "h1", "45")), sender.sent)
        val saved = checkRepo.question("q0")
        assertEquals(QuestionStatus.CORRECT, saved.status)
        assertEquals("27 + 18 = 45", saved.confirmedAnswer)
        assertEquals(fixed, saved.confirmedMath)
        assertTrue(saved.readFixedByKid)
        assertEquals("Anh/chị đã sửa chữ app đọc.", helpRepo.resolved.single().note)
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    @Test
    fun regradeNotAppliedShowsTheServerMessageAndStaysOpen() = runTest {
        addQuestion(question(type = QuestionType.READING, math = NO_MATH))
        addRequest()
        sender.answers.addLast(AppResult.Ok(DecisionAnswer(applied = false, change = null, message = "Chữ chưa rõ")))
        sender.answers.addLast(AppResult.Ok(DecisionAnswer(applied = false, change = null, message = null)))
        val vm = detail()

        vm.onRegrade("h1", "Lan vui")
        val first = vm.idle()
        vm.onRegrade("h1", "Lan rất vui")
        val second = vm.idle()

        assertEquals(ParentStep.HelpDetail("h1"), first.step)
        assertEquals("Chữ chưa rõ", first.message)
        assertEquals("AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.", second.message)
        assertTrue(changes.applied.isEmpty())
        assertEquals(HelpStatus.OPEN, helpRepo.request("h1").status)
        // applied = false is an answer: the next try is a new decision.
        assertNotEquals(sender.sent[0].decisionId, sender.sent[1].decisionId)
    }

    @Test
    fun regradeWithBlankAnswerSendsNothing() = runTest {
        addQuestion(question(type = QuestionType.READING, math = NO_MATH))
        addRequest()
        val vm = detail()

        vm.onRegrade("h1", "  ")

        assertTrue(sender.sent.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    // ---------- Page requests ----------

    @Test
    fun pageRequestIsResolvedWithNote() = runTest {
        addRequest(id = "h2", questionId = null, reason = HelpReason.UNREADABLE)
        sender.questionOf = { null }
        val vm = detail("h2")

        // No question: Đúng does nothing.
        vm.onMarkCorrect("h2")
        assertTrue(sender.sent.isEmpty())

        vm.onResolvePage("h2", " Anh/chị đã xem ảnh. ")

        assertEquals(listOf(Decision.HelpResolvePage("decision-1", "h2", "Anh/chị đã xem ảnh.")), sender.sent)
        assertEquals(listOf(FakeHelpRepository.Resolved("h2", "Anh/chị đã xem ảnh.", clock.now())), helpRepo.resolved)
        assertTrue(checkRepo.updates.isEmpty())
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    @Test
    fun resolvePageIsIgnoredForQuestionRequest() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onResolvePage("h1", "")

        assertTrue(sender.sent.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    // ---------- Profiles, AI log, back ----------

    @Test
    fun saveProfileChecksNicknameAndGradeBeforeSending() = runTest {
        val vm = home()
        vm.onOpenProfiles()
        assertEquals(ParentStep.Profiles, vm.idle().step)

        vm.onSaveProfile(KidProfile("kid-2", "   ", 2))
        assertEquals("Biệt danh cần từ 1 đến 20 ký tự.", vm.idle().message)
        vm.onSaveProfile(KidProfile("kid-2", "a".repeat(21), 2))
        assertEquals("Biệt danh cần từ 1 đến 20 ký tự.", vm.idle().message)
        vm.onSaveProfile(KidProfile("kid-2", "Bông", 6))
        assertEquals("Lớp phải từ 1 đến 5.", vm.idle().message)

        assertTrue(sender.sent.isEmpty())
        assertEquals(KidProfile("kid-2", "Na", 2), checkRepo.profile("kid-2"))
    }

    @Test
    fun saveProfileSendsTheDecisionThenShowsTheSavedValues() = runTest {
        val vm = home()
        vm.onOpenProfiles()
        vm.idle()

        vm.onSaveProfile(KidProfile("kid-2", "  Bông  ", 3))

        assertEquals(listOf(Decision.ProfileUpdate("decision-1", "kid-2", "Bông", 3)), sender.sent)
        val state = vm.idle()
        assertEquals(KidProfile("kid-2", "Bông", 3), checkRepo.profile("kid-2"))
        assertEquals(listOf("Bông", "Bin"), state.profiles.map { it.nickname })
        assertNull(state.message)
    }

    @Test
    fun saveProfileNetworkErrorKeepsTheOldValues() = runTest {
        sender.answers.addLast(AppResult.Error(AppError.Network))
        val vm = home()
        vm.onOpenProfiles()
        vm.idle()

        vm.onSaveProfile(KidProfile("kid-2", "Bông", 3))

        assertEquals("Chưa gửi được, kiểm tra mạng rồi thử lại.", vm.idle().message)
        assertEquals(KidProfile("kid-2", "Na", 2), checkRepo.profile("kid-2"))
        // Other values after the error: "last one wins" for profiles, so it is a new decision.
        vm.onSaveProfile(KidProfile("kid-2", "Bông", 4))
        vm.idle()
        assertEquals(listOf("decision-1", "decision-2"), sender.sent.map { it.decisionId })
    }

    @Test
    fun aiLogShowsTheLatest50Calls() = runTest {
        parentData.aiCalls = List(60) { aiCall(it) }
        val vm = home()

        vm.onOpenAiLog()

        val state = vm.idle()
        assertEquals(ParentStep.AiLog, state.step)
        assertEquals(50, state.aiLog.size)
    }

    @Test
    fun backGoesToHomeAndHomeStays() = runTest {
        addQuestion(question())
        addRequest()
        val vm = home()

        vm.onOpenHelp("h1")
        vm.idle()
        vm.onBack()
        assertEquals(ParentStep.Home, vm.idle().step)

        vm.onOpenProfiles()
        vm.idle()
        vm.onBack()
        assertEquals(ParentStep.Home, vm.idle().step)

        vm.onBack()
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    // ---------- M3: lessons ----------

    private val pageA = File("lessons/l1/a.jpg")
    private val pageB = File("lessons/l1/b.jpg")

    private fun draft(question: String = "Lá bàng mùa thu màu gì?", answer: String = "Màu đỏ.") = ReviewItemDraft(
        question = question,
        answer = answer,
        hint = "Đoạn nói về mùa thu.",
        criteria = "Nói được màu đỏ.",
        sourceQuote = "Mùa thu, lá bàng chuyển sang màu đỏ.",
        origin = ReviewOrigin.GENERATED,
    )

    private fun addLesson(
        id: String = "l1",
        status: LessonStatus = LessonStatus.PENDING_REVIEW,
        submittedAt: Instant = Instant.parse("2026-11-11T09:00:00Z"),
        items: List<ReviewItemDraft> = listOf(draft()),
    ) = lessonRepo.add(
        FakeLessonRepository.lesson(
            id = id,
            status = status,
            title = "Bài 1: Cây bàng",
            extracted = true,
            submittedAt = submittedAt,
            pages = listOf(pageA, pageB),
        ),
        items,
    )

    private suspend fun lessonDetail(lessonId: String = "l1"): ParentViewModel {
        val vm = home()
        vm.onOpenLesson(lessonId)
        assertEquals(ParentStep.LessonDetail(lessonId), vm.idle().step)
        return vm
    }

    @Test
    fun homeShowsPendingLessonsNewestFirst() = runTest {
        addLesson(id = "l1", submittedAt = Instant.parse("2026-11-11T09:00:00Z"))
        addLesson(id = "l2", submittedAt = Instant.parse("2026-11-11T09:10:00Z"))
        addLesson(id = "l3", status = LessonStatus.DRAFT)
        addLesson(id = "l4", status = LessonStatus.READY)

        val state = home().idle()

        assertEquals(listOf("l2", "l1"), state.pendingLessons.map { it.id })
    }

    @Test
    fun openLessonShowsTheEditor() = runTest {
        addLesson(items = listOf(draft("Câu 1"), draft("Câu 2")))

        val editor = lessonDetail().idle().lessonEditor!!

        assertEquals("l1", editor.lesson.id)
        assertEquals(KidProfile("kid-2", "Na", 2), editor.profile)
        assertEquals(listOf("Câu 1", "Câu 2"), editor.items.map { it.question })
        assertEquals(0, editor.version)
    }

    @Test
    fun openLessonThatIsNotPendingShowsMessage() = runTest {
        addLesson(status = LessonStatus.READY)
        val vm = home()

        vm.onOpenLesson("l1")

        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertEquals("Không tìm thấy bài này.", state.message)
    }

    @Test
    fun approveSendsTrimmedItemsFirstThenStoresTheServersItems() = runTest {
        addLesson()
        val vm = lessonDetail()
        val parentItem = draft(
            question = "  Cây bàng ở đâu?  ",
            answer = " Giữa sân trường. ",
        ).copy(origin = ReviewOrigin.PARENT)

        vm.onApproveLesson(
            "l1",
            "  Bài 1: Cây bàng  ",
            Subject.TIENG_VIET,
            listOf(parentItem, draft(question = "  "), draft(answer = "")),
        )

        val sent = sender.sent.single() as Decision.LessonApprove
        assertEquals("decision-1", sent.decisionId)
        assertEquals("Bài 1: Cây bàng", sent.title)
        assertEquals(Subject.TIENG_VIET, sent.subject)
        assertEquals(
            listOf(
                DecisionItem(
                    null,
                    "Cây bàng ở đâu?",
                    "Giữa sân trường.",
                    parentItem.hint,
                    parentItem.criteria,
                    parentItem.sourceQuote,
                    ReviewOrigin.PARENT,
                ),
            ),
            sent.items,
        )
        // The tablet never sets similarOf, and the JSON body has no "similarOf" key (not even null).
        val body = SyncJson.encodeToString(Decision.serializer(), sent)
        assertFalse(body.contains("similarOf"))
        assertEquals(listOf(1), changes.sentBeforeEachApply)
        val approved = lessonRepo.approved.single()
        assertEquals(listOf("Cây bàng ở đâu?"), approved.items.map { it.question })
        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertTrue(state.pendingLessons.isEmpty())
    }

    @Test
    fun approveWithoutAnItemStaysWithMessage() = runTest {
        addLesson()
        val vm = lessonDetail()

        vm.onApproveLesson("l1", "Bài 1", Subject.TIENG_VIET, listOf(draft(question = ""), draft(answer = " ")))

        assertEquals("Bài cần ít nhất 1 câu hỏi có đáp án.", vm.idle().message)
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun approveWithMoreThan30ItemsStaysWithMessage() = runTest {
        addLesson()
        val vm = lessonDetail()

        vm.onApproveLesson("l1", "Bài 1", Subject.TIENG_VIET, List(31) { draft("Câu $it") })

        assertEquals("Bài có tối đa 30 câu hỏi.", vm.idle().message)
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun approveNetworkErrorKeepsTheLessonAsItWas() = runTest {
        addLesson()
        sender.answers.addLast(AppResult.Error(AppError.Network))
        val vm = lessonDetail()

        vm.onApproveLesson("l1", "Bài 1", Subject.TIENG_VIET, listOf(draft()))

        val state = vm.idle()
        assertEquals("Chưa gửi được, kiểm tra mạng rồi thử lại.", state.message)
        assertEquals(ParentStep.LessonDetail("l1"), state.step)
        assertTrue(lessonRepo.approved.isEmpty())
        assertEquals(LessonStatus.PENDING_REVIEW, lessonRepo.stored("l1")!!.status)
    }

    @Test
    fun approveAfterTheWebRejectedAppliesTheWinnerAndAddsANotice() = runTest {
        addLesson()
        val winner = ChangeEntry(
            seq = 8,
            decisionId = "web-1",
            change = Change.LessonDecided(
                "l1",
                DecidedStatus.REJECTED,
                "Bài 1: Cây bàng",
                Subject.KHAC,
                5_000,
                emptyList(),
            ),
        )
        sender.answers.addLast(AppResult.Error(AppError.Rejected("ALREADY_DECIDED", alreadyDecided(winner))))
        val vm = lessonDetail()

        vm.onApproveLesson("l1", "Bài 1", Subject.TIENG_VIET, listOf(draft()))

        val state = vm.idle()
        assertEquals(listOf("l1"), lessonRepo.rejected)
        assertTrue(lessonRepo.approved.isEmpty())
        assertEquals(ParentStep.Home, state.step)
        assertEquals(listOf("Bài này đã được xử lý trên web"), state.notices.map { it.text })
    }

    @Test
    fun approveForAnotherLessonDoesNothing() = runTest {
        addLesson(id = "l1")
        addLesson(id = "l2")
        val vm = lessonDetail("l1")

        vm.onApproveLesson("l2", "Bài", Subject.TOAN, listOf(draft()))
        vm.onRejectLesson("l2")
        vm.onRereadLesson("l2")

        assertTrue(sender.sent.isEmpty())
        assertTrue(lessonAi.calls.isEmpty())
        assertEquals(ParentStep.LessonDetail("l1"), vm.idle().step)
    }

    @Test
    fun rejectSendsTheDecisionAndGoesHome() = runTest {
        addLesson()
        val vm = lessonDetail()

        vm.onRejectLesson("l1")

        assertEquals(listOf(Decision.LessonReject("decision-1", "l1")), sender.sent)
        assertEquals(listOf("l1"), lessonRepo.rejected)
        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertTrue(state.pendingLessons.isEmpty())
    }

    @Test
    fun rereadSendsTheLessonIdAndStoresTheItemsWithTheirIds() = runTest {
        addLesson(items = listOf(draft("Câu cũ")))
        val vm = lessonDetail()
        lessonAi.extracts.addLast(
            AppResult.Ok(
                FakeExtractAi.extract(listOf(FakeExtractAi.item("srv-a"), FakeExtractAi.item("srv-b", "Câu 2"))),
            ),
        )

        vm.onRereadLesson("l1")

        assertEquals(listOf(FakeExtractAi.Call("l1", listOf("a", "b"), 2)), lessonAi.calls)
        assertEquals(listOf("srv-a", "srv-b"), lessonRepo.extractions.single().items.map { it.id })
        val state = vm.idle()
        val editor = state.lessonEditor!!
        assertEquals(1, editor.version)
        assertEquals(listOf("Lá bàng mùa thu có màu gì?", "Câu 2"), editor.items.map { it.question })
        assertEquals(FakeExtractAi.SOURCE_TEXT, editor.lesson.sourceText)
        assertNull(state.message)
    }

    @Test
    fun rereadUnreadableErrorOrNoItemKeepsTheItems() = runTest {
        addLesson(items = listOf(draft("Câu cũ")))
        val vm = lessonDetail()
        lessonAi.extracts.addLast(AppResult.Ok(FakeExtractAi.extract(emptyList(), ImageQuality.UNREADABLE, "")))
        lessonAi.extracts.addLast(AppResult.Error(AppError.Network))
        lessonAi.extracts.addLast(AppResult.Ok(FakeExtractAi.extract(emptyList())))

        repeat(3) {
            vm.onRereadLesson("l1")
            val state = vm.idle()
            assertEquals("AI chưa đọc lại được bài này. Anh/chị sửa câu hỏi bằng tay nhé.", state.message)
            assertEquals(0, state.lessonEditor!!.version)
            vm.onDismissMessage()
        }
        assertTrue(lessonRepo.extractions.isEmpty())
        assertEquals(listOf("Câu cũ"), lessonRepo.draftItems("l1").map { it.question })
    }

    @Test
    fun backFromLessonGoesHome() = runTest {
        addLesson()
        val vm = lessonDetail()

        vm.onBack()

        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertNull(state.lessonEditor)
    }

    // ---------- Helpers ----------

    /** The 409 body: the error envelope plus the winner (server/src/shared/api.ts AlreadyDecidedBody). */
    private fun alreadyDecided(winner: ChangeEntry): String = buildJsonObject {
        put("code", "ALREADY_DECIDED")
        put("message", "already decided")
        put("winner", SyncJson.encodeToJsonElement(ChangeEntry.serializer(), winner))
    }.toString()

    private fun question(
        label: String = "Bài 2a",
        type: QuestionType = QuestionType.ARITHMETIC,
        math: MathItem = MathItem("27", "+", "18", "44", MathBlank.RESULT),
        confirmedMath: MathItem? = null,
        readFixedByKid: Boolean = false,
        hints: List<String> = emptyList(),
    ) = CheckQuestion(
        id = "q0",
        sessionId = "s1",
        index = 0,
        label = label,
        type = type,
        taskText = "Tính",
        passageText = "",
        readAnswer = "27 + 18 = 44",
        math = math,
        unsure = emptyList(),
        confirmedAnswer = "27 + 18 = 44",
        confirmedMath = confirmedMath,
        readFixedByKid = readFixedByKid,
        status = QuestionStatus.NEEDS_HELP,
        outcome = null,
        helpLevel = 0,
        hints = hints,
        messageForKid = "",
        wrongAttempts = 0,
    )

    private fun aiCall(index: Int) = AiCallRecord(
        kind = AiCallKind.GRADE,
        model = "claude-haiku-5-5",
        inputTokens = 100,
        outputTokens = 50,
        costMicroUsd = 10,
        ok = true,
        errorKind = null,
        errorDetail = null,
        at = Instant.EPOCH.plusSeconds(index.toLong()),
        durationMs = 500,
        responseText = null,
    )

    private companion object {
        const val PIN = "2468"
        val NO_MATH = MathItem("", "", "", "", MathBlank.NONE)
    }
}
