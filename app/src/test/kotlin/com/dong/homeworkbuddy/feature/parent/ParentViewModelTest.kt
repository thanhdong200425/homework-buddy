package com.dong.homeworkbuddy.feature.parent

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.ai.FakeStructuredAi
import com.dong.homeworkbuddy.core.ai.HomeworkAi
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.PromptSource
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.core.time.FixedAppClock
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.FakeCheckRepository
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.ImagePrep
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.MathHints
import com.dong.homeworkbuddy.feature.check.Outcome
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.help.FakeHelpRepository
import com.dong.homeworkbuddy.feature.help.FakeParentDataSource
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.review.FakeLessonAi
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Duration
import java.time.Instant

// PinStore uses a real DataStore on IO threads, so an action can end after the call returns.
// Each test waits with idle() before it reads the state. The other fakes answer at once.
@OptIn(ExperimentalCoroutinesApi::class)
class ParentViewModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var pinStore: PinStore
    private val clock = FixedAppClock(Instant.parse("2026-11-11T09:30:00Z"))
    private val prompts = PromptSource { name -> File("src/main/assets/prompts/$name.md").readText() }
    private val fakeAi = FakeStructuredAi()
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
    private val lessonAi = FakeLessonAi()
    private val image = PreparedImage(base64 = "AAAA", width = 10, height = 10)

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
        ai = HomeworkAi(ai = fakeAi, prompts = prompts),
        lessonRepository = lessonRepo,
        lessonAi = lessonAi,
        imagePrep = ImagePrep { AppResult.Ok(image) },
        clock = clock,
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
        assertFalse(pinStore.hasPin())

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

        // The right PIN does not open during the lock.
        clock.instant = clock.instant.plusSeconds(59)
        vm.onEnterPin(PIN)
        assertEquals(ParentStep.Locked(until), vm.idle().step)

        clock.instant = until
        vm.onEnterPin(PIN)
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    @Test
    fun enterPinFromLockedAfterLockTimeWorksAsUsual() = runTest {
        pinStore.set(PIN)
        val vm = newViewModel()
        vm.idle()
        repeat(5) {
            vm.onEnterPin("0000")
            vm.idle()
        }
        assertTrue(vm.idle().step is ParentStep.Locked)
        clock.instant = clock.instant.plus(Duration.ofMinutes(1))

        // The screen stays on Locked and calls onEnterPin when the time is over.
        vm.onEnterPin("0000")
        val wrong = vm.idle()
        assertEquals(ParentStep.EnterPin, wrong.step)
        assertEquals("Sai mã PIN.", wrong.pinMessage)

        // 5 new tries, then locked again.
        repeat(4) {
            vm.onEnterPin("0000")
            vm.idle()
        }
        assertEquals(ParentStep.Locked(clock.now().plus(Duration.ofMinutes(1))), vm.idle().step)
        assertNull(vm.idle().pinMessage)
    }

    @Test
    fun newViewModelAsksForThePinAgain() = runTest {
        home()

        assertEquals(ParentStep.EnterPin, newViewModel().idle().step)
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
                    label = null,
                    subject = null,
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
        assertEquals(listOf(clock.now()), parentData.statsCalls)
        assertEquals(listOf("Na", "Bin"), state.profiles.map { it.nickname })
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

        vm.onDismissMessage()
        assertNull(vm.idle().message)
    }

    // ---------- Đúng / Sai ----------

    @Test
    fun markCorrectOnWrongMathAsksFirstThenCancelSavesNothing() = runTest {
        addQuestion(question()) // 27 + 18 = 44 is wrong
        addRequest()
        val vm = detail()

        vm.onMarkCorrect("h1")

        assertEquals(WrongMathWarning("h1", "27 + 18 = 44", "45"), vm.idle().wrongMathWarning)
        assertTrue(checkRepo.updates.isEmpty())
        assertTrue(helpRepo.resolved.isEmpty())

        vm.onCancelMarkCorrect()

        assertNull(vm.idle().wrongMathWarning)
        assertTrue(checkRepo.updates.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    @Test
    fun markCorrectOnWrongMathThenConfirmSaves() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onMarkCorrect("h1")
        vm.onConfirmMarkCorrect("h1")

        assertNull(vm.idle().wrongMathWarning)
        assertEquals(QuestionStatus.CORRECT, checkRepo.updates.single().status)
        assertEquals("h1", helpRepo.resolved.single().id)
    }

    @Test
    fun confirmWithoutWarningDoesNothing() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onConfirmMarkCorrect("h1")

        assertTrue(checkRepo.updates.isEmpty())
        assertTrue(helpRepo.resolved.isEmpty())
    }

    @Test
    fun markCorrectOnReadingQuestionNeedsNoWarning() = runTest {
        addQuestion(question(type = QuestionType.READING, math = MathItem("", "", "", "", MathBlank.NONE)))
        addRequest()
        val vm = detail()

        vm.onMarkCorrect("h1")

        assertNull(vm.idle().wrongMathWarning)
        assertEquals(QuestionStatus.CORRECT, checkRepo.updates.single().status)
    }

    @Test
    fun markCorrectSavesQuestionThenResolves() = runTest {
        addQuestion(question(math = MathItem("27", "+", "18", "45", MathBlank.RESULT), hints = listOf("Gợi ý cũ")))
        addRequest()
        var resolvedBeforeSave = -1
        checkRepo.onUpdate = { resolvedBeforeSave = helpRepo.resolved.size }
        val vm = detail()

        vm.onMarkCorrect("h1")

        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.CORRECT, saved.status)
        assertEquals(Outcome.BY_PARENT, saved.outcome)
        assertTrue(saved.hints.isEmpty())
        assertEquals("Anh/chị đã xem: em làm đúng rồi!", saved.messageForKid)
        assertEquals(0, resolvedBeforeSave)
        assertEquals(listOf(FakeHelpRepository.Resolved("h1", "", clock.now())), helpRepo.resolved)
        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertNull(state.detail)
        assertTrue(state.openRequests.isEmpty())
    }

    @Test
    fun markWrongUsesTheNoteForTheChild() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onMarkWrong("h1", "  Em xem lại hàng chục nhé.  ")

        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.INCORRECT, saved.status)
        assertNull(saved.outcome)
        assertEquals("Em xem lại hàng chục nhé.", saved.messageForKid)
        assertEquals("Em xem lại hàng chục nhé.", helpRepo.resolved.single().note)
        assertEquals(HelpStatus.RESOLVED, helpRepo.request("h1").status)
    }

    @Test
    fun markWrongWithBlankNoteUsesDefaultText() = runTest {
        addQuestion(question())
        addRequest()
        val vm = detail()

        vm.onMarkWrong("h1", "   ")

        assertEquals("Anh/chị đã xem: câu này chưa đúng.", checkRepo.updates.single().messageForKid)
        assertEquals("", helpRepo.resolved.single().note)
    }

    @Test
    fun markCorrectOnOtherRequestDoesNothing() = runTest {
        addQuestion(question())
        addRequest(id = "h1")
        addRequest(id = "h2")
        val vm = detail("h1")

        vm.onMarkCorrect("h2")

        assertTrue(checkRepo.updates.isEmpty())
        assertTrue(helpRepo.resolved.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    // ---------- Regrade ----------

    @Test
    fun regradeMathIsGradedByCode() = runTest {
        val math = MathItem("27", "+", "18", "44", MathBlank.RESULT)
        addQuestion(question(math = math, confirmedMath = math, readFixedByKid = true))
        addRequest()
        val vm = detail()

        vm.onRegrade("h1", " 45 ")

        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.CORRECT, saved.status)
        assertEquals(Outcome.BY_PARENT, saved.outcome)
        assertEquals("27 + 18 = 45", saved.confirmedAnswer)
        assertEquals("45", saved.confirmedMath?.result)
        assertTrue(saved.readFixedByKid)
        assertTrue(fakeAi.requests.isEmpty())
        assertEquals("Anh/chị đã sửa chữ app đọc.", helpRepo.resolved.single().note)
        assertEquals(ParentStep.Home, vm.idle().step)
    }

    @Test
    fun regradeMathWrongGivesCodeHints() = runTest {
        val math = MathItem("27", "+", "18", "44", MathBlank.RESULT)
        addQuestion(question(math = math, confirmedMath = math))
        addRequest()
        val vm = detail()

        vm.onRegrade("h1", "46")

        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.INCORRECT, saved.status)
        assertNull(saved.outcome)
        assertEquals("27 + 18 = 46", saved.confirmedAnswer)
        assertEquals(MathHints.hintsFor(math.copy(result = "46"), QuestionType.ARITHMETIC), saved.hints)
        assertFalse(saved.readFixedByKid)
        assertTrue(fakeAi.requests.isEmpty())
        assertEquals(HelpStatus.RESOLVED, helpRepo.request("h1").status)
    }

    @Test
    fun regradeMathThatCodeCannotParseUsesAi() = runTest {
        val math = MathItem("2,5", "+", "1", "", MathBlank.RESULT)
        addQuestion(question(math = math))
        addRequest()
        fakeAi.enqueue(gradeJson("CORRECT", "Đúng rồi!"))
        val vm = detail()

        vm.onRegrade("h1", "3,5")

        assertEquals(listOf(AiCallKind.GRADE), fakeAi.requests.map { it.kind })
        assertTrue(fakeAi.requests.single().text.contains("2,5 + 1 = 3,5"))
        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.CORRECT, saved.status)
        assertEquals("2,5 + 1 = 3,5", saved.confirmedAnswer)
        assertEquals("Đúng rồi!", saved.messageForKid)
    }

    @Test
    fun regradeTextIsGradedByAi() = runTest {
        addQuestion(question(type = QuestionType.READING, label = "Câu 1", math = NO_MATH))
        addRequest()
        fakeAi.enqueue(gradeJson("INCORRECT", "Em đọc lại đoạn 2 nhé.", listOf("G1", "G2", "G3")))
        val vm = detail()

        vm.onRegrade("h1", "Vì Lan được đi chơi")

        assertTrue(fakeAi.requests.single().text.contains("Vì Lan được đi chơi"))
        val saved = checkRepo.updates.single()
        assertEquals(QuestionStatus.INCORRECT, saved.status)
        assertEquals("Vì Lan được đi chơi", saved.confirmedAnswer)
        assertNull(saved.confirmedMath)
        assertEquals("Em đọc lại đoạn 2 nhé.", saved.messageForKid)
        assertEquals(listOf("G1", "G2", "G3"), saved.hints)
        assertEquals("Anh/chị đã sửa chữ app đọc.", helpRepo.resolved.single().note)
    }

    @Test
    fun regradeCannotGradeStaysOpenWithMessage() = runTest {
        addQuestion(question(type = QuestionType.READING, math = NO_MATH))
        addRequest()
        fakeAi.enqueue(gradeJson("CANNOT_GRADE", reason = "unclear"))
        val vm = detail()

        vm.onRegrade("h1", "Lan vui")

        val state = vm.idle()
        assertEquals(ParentStep.HelpDetail("h1"), state.step)
        assertEquals("AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.", state.message)
        assertTrue(checkRepo.updates.isEmpty())
        assertTrue(helpRepo.resolved.isEmpty())
    }

    @Test
    fun regradeAiErrorStaysOpenWithMessage() = runTest {
        addQuestion(question(type = QuestionType.OTHER, math = NO_MATH))
        addRequest()
        fakeAi.enqueue(AppError.Network)
        val vm = detail()

        vm.onRegrade("h1", "Con mèo")

        assertEquals("AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.", vm.idle().message)
        assertTrue(helpRepo.resolved.isEmpty())
    }

    @Test
    fun regradeWithBlankAnswerDoesNothing() = runTest {
        addQuestion(question(type = QuestionType.READING, math = NO_MATH))
        addRequest()
        val vm = detail()

        vm.onRegrade("h1", "  ")

        assertTrue(fakeAi.requests.isEmpty())
        assertTrue(checkRepo.updates.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    // ---------- Page requests ----------

    @Test
    fun pageRequestIsResolvedWithNote() = runTest {
        addRequest(id = "h2", questionId = null, reason = HelpReason.UNREADABLE)
        val vm = detail("h2")

        // No question: Đúng does nothing.
        vm.onMarkCorrect("h2")
        assertTrue(helpRepo.resolved.isEmpty())

        vm.onResolvePage("h2", " Anh/chị đã xem ảnh. ")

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

        assertTrue(helpRepo.resolved.isEmpty())
        assertEquals(ParentStep.HelpDetail("h1"), vm.idle().step)
    }

    // ---------- Profiles, AI log, back ----------

    @Test
    fun saveProfileChecksNicknameAndGrade() = runTest {
        val vm = home()
        vm.onOpenProfiles()
        assertEquals(ParentStep.Profiles, vm.idle().step)

        vm.onSaveProfile(KidProfile("kid-2", "   ", 2))
        assertEquals("Biệt danh cần từ 1 đến 20 ký tự.", vm.idle().message)
        vm.onSaveProfile(KidProfile("kid-2", "a".repeat(21), 2))
        assertEquals("Biệt danh cần từ 1 đến 20 ký tự.", vm.idle().message)
        vm.onSaveProfile(KidProfile("kid-2", "Bông", 6))
        assertEquals("Lớp phải từ 1 đến 5.", vm.idle().message)
        vm.onSaveProfile(KidProfile("kid-2", "Bông", 0))
        assertEquals("Lớp phải từ 1 đến 5.", vm.idle().message)
        assertEquals(KidProfile("kid-2", "Na", 2), checkRepo.profile("kid-2"))

        vm.onSaveProfile(KidProfile("kid-2", "  Bông  ", 3))

        val state = vm.idle()
        assertEquals(KidProfile("kid-2", "Bông", 3), checkRepo.profile("kid-2"))
        assertEquals(listOf("Bông", "Bin"), state.profiles.map { it.nickname })
        assertNull(state.message)
    }

    @Test
    fun aiLogShowsTheLatest50Calls() = runTest {
        parentData.aiCalls = List(60) { aiCall(it) }
        val vm = home()

        vm.onOpenAiLog()

        val state = vm.idle()
        assertEquals(ParentStep.AiLog, state.step)
        assertEquals(50, state.aiLog.size)
        assertEquals(listOf(50), parentData.aiLogLimits)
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

        vm.onOpenAiLog()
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

    /** A view model on the detail of lesson [lessonId]. */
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
        assertEquals("Na", state.pendingLessons.first().nickname)
    }

    @Test
    fun openLessonShowsTheEditor() = runTest {
        addLesson(items = listOf(draft("Câu 1"), draft("Câu 2")))

        val state = lessonDetail().idle()

        val editor = state.lessonEditor!!
        assertEquals("l1", editor.lesson.id)
        assertEquals(KidProfile("kid-2", "Na", 2), editor.profile)
        assertEquals(listOf("Câu 1", "Câu 2"), editor.items.map { it.question })
        assertEquals(0, editor.version)
        assertNull(state.message)
    }

    @Test
    fun openLessonThatIsNotPendingShowsMessage() = runTest {
        addLesson(status = LessonStatus.READY)
        val vm = home()

        vm.onOpenLesson("l1")
        vm.onOpenLesson("missing")

        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertNull(state.lessonEditor)
        assertEquals("Không tìm thấy bài này.", state.message)
    }

    @Test
    fun approveTrimsDropsBlankItemsAndGoesHome() = runTest {
        addLesson()
        val vm = lessonDetail()
        val parentItem = draft(question = "  Cây bàng ở đâu?  ", answer = " Giữa sân trường. ")
            .copy(origin = ReviewOrigin.PARENT)

        vm.onApproveLesson(
            "l1",
            "  Bài 1: Cây bàng  ",
            Subject.TIENG_VIET,
            listOf(parentItem, draft(question = "  "), draft(answer = "")),
        )

        val approved = lessonRepo.approved.single()
        assertEquals("Bài 1: Cây bàng", approved.title)
        assertEquals(Subject.TIENG_VIET, approved.subject)
        assertEquals(clock.now(), approved.at)
        assertEquals(
            listOf(parentItem.copy(question = "Cây bàng ở đâu?", answer = "Giữa sân trường.")),
            approved.items,
        )
        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertNull(state.lessonEditor)
        assertTrue(state.pendingLessons.isEmpty())
    }

    @Test
    fun approveWithoutAnItemStaysWithMessage() = runTest {
        addLesson()
        val vm = lessonDetail()

        vm.onApproveLesson("l1", "Bài 1", Subject.TIENG_VIET, listOf(draft(question = ""), draft(answer = " ")))

        val state = vm.idle()
        assertEquals(ParentStep.LessonDetail("l1"), state.step)
        assertEquals("Bài cần ít nhất 1 câu hỏi có đáp án.", state.message)
        assertTrue(lessonRepo.approved.isEmpty())
    }

    @Test
    fun approveOfALessonThatChangedMeanwhileGoesHomeWithMessage() = runTest {
        addLesson()
        val vm = lessonDetail()
        lessonRepo.reject("l1", clock.now()) // for example from another parent-mode screen

        vm.onApproveLesson("l1", "Bài 1", Subject.TIENG_VIET, listOf(draft()))

        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertEquals("Không lưu được bài này, anh/chị mở lại nhé.", state.message)
    }

    @Test
    fun approveForAnotherLessonDoesNothing() = runTest {
        addLesson(id = "l1")
        addLesson(id = "l2")
        val vm = lessonDetail("l1")

        vm.onApproveLesson("l2", "Bài", Subject.TOAN, listOf(draft()))
        vm.onRejectLesson("l2")
        vm.onRereadLesson("l2")

        assertTrue(lessonRepo.approved.isEmpty())
        assertTrue(lessonRepo.rejected.isEmpty())
        assertTrue(lessonAi.extractCalls.isEmpty())
        assertEquals(ParentStep.LessonDetail("l1"), vm.idle().step)
    }

    @Test
    fun rejectGoesHomeAndTheLessonLeavesTheList() = runTest {
        addLesson()
        val vm = lessonDetail()

        vm.onRejectLesson("l1")

        assertEquals(listOf("l1"), lessonRepo.rejected)
        val state = vm.idle()
        assertEquals(ParentStep.Home, state.step)
        assertTrue(state.pendingLessons.isEmpty())
    }

    @Test
    fun rereadReplacesItemsAndGrowsTheVersion() = runTest {
        addLesson(items = listOf(draft("Câu cũ")))
        val vm = lessonDetail()
        val invented = FakeLessonAi.item(question = "Câu bịa?", quote = "Câu này không có trong bài.")
        lessonAi.extracts.addLast(AppResult.Ok(FakeLessonAi.extract(items = listOf(FakeLessonAi.item(), invented))))

        vm.onRereadLesson("l1")

        assertEquals(listOf(FakeLessonAi.ExtractCall(pageCount = 2, grade = 2)), lessonAi.extractCalls)
        val state = vm.idle()
        val editor = state.lessonEditor!!
        assertEquals(ParentStep.LessonDetail("l1"), state.step)
        assertEquals(1, editor.version)
        // The invented question is dropped, like when the child added the lesson.
        assertEquals(listOf(FakeLessonAi.item().question), editor.items.map { it.question })
        assertEquals(LessonStatus.PENDING_REVIEW, editor.lesson.status)
        assertEquals(FakeLessonAi.SOURCE_TEXT, editor.lesson.sourceText)
        assertNull(state.message)
    }

    @Test
    fun rereadUnreadableErrorOrNoItemKeepsTheItems() = runTest {
        addLesson(items = listOf(draft("Câu cũ")))
        val vm = lessonDetail()
        lessonAi.extracts.addLast(AppResult.Ok(FakeLessonAi.unreadable()))
        lessonAi.extracts.addLast(AppResult.Error(AppError.Network))
        val noSupport = FakeLessonAi.item(quote = "Không có trong bài.")
        lessonAi.extracts.addLast(AppResult.Ok(FakeLessonAi.extract(items = listOf(noSupport))))

        repeat(3) {
            vm.onRereadLesson("l1")
            val state = vm.idle()
            assertEquals("AI chưa đọc lại được bài này. Anh/chị sửa câu hỏi bằng tay nhé.", state.message)
            assertEquals(0, state.lessonEditor!!.version)
            assertEquals(listOf("Câu cũ"), state.lessonEditor!!.items.map { it.question })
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

    private fun gradeJson(
        verdict: String,
        message: String = "",
        hints: List<String> = emptyList(),
        reason: String = "",
    ): String {
        val hintArray = hints.joinToString(",") { "\"$it\"" }
        return """{"verdict":"$verdict","messageForKid":"$message","hints":[$hintArray],""" +
            """"cannotGradeReason":"$reason"}"""
    }

    private companion object {
        const val PIN = "2468"
        val NO_MATH = MathItem("", "", "", "", MathBlank.NONE)
    }
}
