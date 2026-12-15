package com.dong.homeworkbuddy.feature.check

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.character.moodFor
import com.dong.homeworkbuddy.ui.CornerOwl
import com.dong.homeworkbuddy.ui.CornerOwlBox
import com.dong.homeworkbuddy.ui.NumberPad
import com.dong.homeworkbuddy.ui.NumberPadMode
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.SummaryOwl
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File

private const val HELP_POPUP_TEXT = "Câu này mình chưa chấm được. Em gọi anh/chị nhé! Mình đã nhắn cho anh/chị rồi."
private const val UNREADABLE_TEXT = "Mình chưa đọc rõ ảnh. Em chụp lại thẳng và đủ sáng nhé."

/** After this many unreadable answer photos, the child can call an adult. */
private const val UNREADABLE_CALL_PARENT_AFTER = 2

/** The 3 hint levels from grading (gentle → direct → worked example). */
private const val MAX_HINTS = 3

/** Fix attempts that were still wrong before "Gọi anh/chị" shows. */
private const val MAX_WRONG_ATTEMPTS = 3

/** Types where the child's part is a number or a sign in [MathItem], so the number pad can edit it. */
private val MATH_TYPES = setOf(QuestionType.ARITHMETIC, QuestionType.FILL_BLANK, QuestionType.COMPARE)

/**
 * The whole "check homework" flow. It only reads [state] and calls [actions]. All logic is in the ViewModel.
 * @param events one-shot events (the help popup). Collected only while the screen is started.
 */
@Composable
fun CheckFlowScreen(
    state: CheckUiState,
    actions: CheckActions,
    events: Flow<CheckEvent>,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speaker = rememberSpeaker()
    var showHelpPopup by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(events, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            events.collect { event ->
                when (event) {
                    is CheckEvent.ShowHelpPopup -> showHelpPopup = true
                }
            }
        }
    }

    // Grading shows its error on the screen with "Thử lại". Other steps show it in a snackbar.
    val snackbar = remember { SnackbarHostState() }
    val error = state.error
    val errorShownInline = state.step is CheckStep.Grading
    LaunchedEffect(error, errorShownInline) {
        if (error != null && !errorShownInline) {
            snackbar.showSnackbar(friendlyError(error), withDismissAction = true, duration = SnackbarDuration.Long)
            // Dismissed by the child or timed out: the error is gone from the state too.
            actions.onDismissError()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbar) },
        // The sky behind the child screens comes from AppNavigation.
        containerColor = Color.Transparent,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            StepContent(state, actions, speaker, onExit)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }

    if (showHelpPopup) HelpPopup(speaker, onDismiss = { showHelpPopup = false })
}

@Composable
private fun StepContent(state: CheckUiState, actions: CheckActions, speaker: Speaker, onExit: () -> Unit) {
    // The small owl (M4). Each step puts it in a free place: it never covers a button, the camera,
    // the number pad or a photo.
    val mood = moodFor(state)
    // All camera steps use one call site, so the camera stays open from the task pages to the answer pages.
    val capture = captureConfig(state)
    if (capture != null) {
        CaptureStep(capture, state.busy, mood, actions)
        return
    }
    when (val step = state.step) {
        CheckStep.Reading -> WaitingStep("Mình đang đọc bài của em…", mood)

        CheckStep.Grading -> {
            val error = state.error
            if (error == null) {
                WaitingStep("Mình đang chấm…", mood)
            } else {
                ErrorStep(error, mood, onRetry = actions::onRetryGrade, onCallParent = { actions.onCallParent(null) })
            }
        }

        is CheckStep.ReadFailed -> ErrorStep(
            step.error,
            mood,
            onRetry = actions::onRetryRead,
            onCallParent = { actions.onCallParent(null) },
        )

        is CheckStep.Confirm -> {
            val index = state.questions.indexOfFirst { it.id == step.questionId }
            if (index < 0) {
                WaitingStep("Em chờ mình một chút nhé…", mood)
            } else {
                val question = state.questions[index]
                ConfirmStep(
                    question = question,
                    position = index + 1,
                    total = state.questions.size,
                    // After a retake, show the new photo of this question, not the whole pages.
                    photos = state.fixPhotos[question.id]?.let(::listOf) ?: state.answerPhotos,
                    busy = state.busy,
                    mood = mood,
                    actions = actions,
                    speaker = speaker,
                )
            }
        }

        is CheckStep.Recheck -> {
            val question = state.questions.firstOrNull { it.id == step.questionId }
            if (question == null) {
                WaitingStep("Em chờ mình một chút nhé…", mood)
            } else {
                RecheckStep(
                    question = question,
                    position = step.position,
                    total = step.total,
                    photos = state.fixPhotos[question.id]?.let(::listOf) ?: state.answerPhotos,
                    busy = state.busy,
                    mood = mood,
                    actions = actions,
                    speaker = speaker,
                )
            }
        }

        CheckStep.Results -> ResultsStep(state.questions, state.busy, mood, actions)

        is CheckStep.Fix -> {
            val question = state.questions.firstOrNull { it.id == step.questionId }
            if (question == null) {
                WaitingStep("Em chờ mình một chút nhé…", mood)
            } else {
                FixStep(question, state.busy, state.pinMessage, mood, actions, speaker)
            }
        }

        is CheckStep.Summary -> SummaryStep(step.summary, mood, state.celebration, speaker, onExit)

        // Shown by CaptureStep above.
        CheckStep.CaptureTask, CheckStep.CaptureAnswer, is CheckStep.Unreadable, is CheckStep.RetakeOne -> Unit
    }
}

// ---------- Capture ----------

private data class CaptureConfig(
    val title: String,
    /** TASK and ANSWER collect pages. FIX is one new photo for [questionId]. */
    val kind: PhotoKind,
    val photos: List<File> = emptyList(),
    val unreadableAttempts: Int = 0,
    val questionId: String? = null,
    val taskText: String = "",
)

private fun captureConfig(state: CheckUiState): CaptureConfig? = when (val step = state.step) {
    CheckStep.CaptureTask -> CaptureConfig("Chụp trang đề trong sách", PhotoKind.TASK, state.taskPhotos)

    CheckStep.CaptureAnswer -> CaptureConfig("Chụp trang bài làm trong vở", PhotoKind.ANSWER, state.answerPhotos)

    // The ViewModel asks for a new answer photo. Same screen, plus the "not clear" message.
    is CheckStep.Unreadable ->
        CaptureConfig("Chụp trang bài làm trong vở", PhotoKind.ANSWER, state.answerPhotos, step.attempts)

    is CheckStep.RetakeOne -> {
        val question = state.questions.firstOrNull { it.id == step.questionId }
        CaptureConfig(
            title = "Chụp lại câu ${question?.label.orEmpty()}".trim(),
            kind = PhotoKind.FIX,
            questionId = step.questionId,
            taskText = question?.taskText.orEmpty(),
        )
    }

    else -> null
}

@Composable
private fun CaptureStep(config: CaptureConfig, busy: Boolean, mood: Mood, actions: CheckActions) {
    Row(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        PhotoCapture(
            onPhoto = { file ->
                when (config.kind) {
                    PhotoKind.TASK -> actions.onTaskPhoto(file)
                    PhotoKind.ANSWER -> actions.onAnswerPhoto(file)
                    PhotoKind.FIX -> config.questionId?.let { actions.onRetakePhoto(it, file) }
                }
            },
            enabled = !busy,
            modifier = Modifier.weight(0.64f).fillMaxHeight().clip(MaterialTheme.shapes.large),
        )
        Column(
            modifier = Modifier.weight(0.36f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // The owl sits next to the title, far from the camera and its shutter.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(config.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                CornerOwl(mood)
            }
            if (config.taskText.isNotBlank()) {
                Text(
                    config.taskText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (config.unreadableAttempts > 0) MessageCard(UNREADABLE_TEXT, MessageTone.Warning)
            if (config.kind == PhotoKind.FIX) {
                Text("Em chụp rõ câu này nhé.", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.weight(1f))
            } else {
                val photoNote = if (config.photos.isEmpty()) {
                    "Chụp từng trang. Chụp xong bấm \"Xong\"."
                } else {
                    "Đã chụp ${config.photos.size} trang"
                }
                Text(photoNote, style = MaterialTheme.typography.titleMedium)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(config.photos, key = { _, file -> file.path }) { index, file ->
                        Thumbnail(
                            file,
                            config.kind,
                            enabled = !busy,
                            onRemove = { actions.onRemovePhoto(config.kind, index) },
                        )
                    }
                }
            }
            when (config.kind) {
                PhotoKind.TASK -> if (config.photos.isEmpty()) {
                    // Some tasks are only in the notebook, so zero task pages is allowed.
                    KidButton(
                        text = "Không có đề",
                        onClick = actions::onTaskDone,
                        style = KidButtonStyle.Secondary,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    KidButton("Xong", actions::onTaskDone, Modifier.fillMaxWidth(), enabled = !busy)
                }

                PhotoKind.ANSWER -> KidButton(
                    text = "Xong",
                    onClick = actions::onAnswerDone,
                    enabled = !busy && config.photos.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                )

                PhotoKind.FIX -> Unit
            }
            if (config.kind == PhotoKind.FIX && config.questionId != null) {
                KidButton(
                    text = "Quay lại",
                    onClick = { actions.onCancelRetake(config.questionId) },
                    style = KidButtonStyle.Secondary,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (config.unreadableAttempts >= UNREADABLE_CALL_PARENT_AFTER || config.kind == PhotoKind.FIX) {
                CallParentButton(onClick = { actions.onCallParent(config.questionId) }, enabled = !busy)
            }
        }
    }
}

@Composable
private fun Thumbnail(file: File, kind: PhotoKind, enabled: Boolean, onRemove: () -> Unit) {
    // TalkBack and UI tests read this label, so it names the right kind of page.
    val label = when (kind) {
        PhotoKind.TASK -> "Ảnh trang đề"
        PhotoKind.ANSWER -> "Ảnh bài làm"
        PhotoKind.FIX -> "Ảnh chụp lại"
    }
    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.medium)) {
        PhotoImage(
            file,
            maxEdgePx = 640,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            contentDescription = label,
        )
        FilledIconButton(
            onClick = onRemove,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(56.dp),
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Bỏ ảnh này", modifier = Modifier.size(32.dp))
        }
    }
}

// ---------- Waiting and errors ----------

@Composable
private fun WaitingStep(text: String, mood: Mood) {
    CornerOwlBox(mood) {
        Column(
            modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
        ) {
            CircularProgressIndicator(Modifier.size(120.dp), strokeWidth = 10.dp)
            Text(text, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
            Text("Em chờ một chút nhé.", style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Friendly text for an error. The child never sees technical details. */
internal fun friendlyError(error: AppError): String = when (error) {
    AppError.Network -> "Mạng đang có vấn đề. Em thử lại sau một chút nhé."
    AppError.MissingConfig -> "Chưa có khóa AI, nhờ anh/chị cài đặt nhé."
    else -> "Mình gặp lỗi rồi. Em thử lại nhé."
}

@Composable
private fun ErrorStep(error: AppError, mood: Mood, onRetry: () -> Unit, onCallParent: () -> Unit) {
    CornerOwlBox(mood) {
        Column(
            modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
        ) {
            Text("🤔", fontSize = 96.sp)
            Text(
                friendlyError(error),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 800.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                KidButton("Thử lại", onRetry, Modifier.widthIn(min = 240.dp))
                KidButton("Gọi anh/chị", onCallParent, style = KidButtonStyle.Secondary)
            }
        }
    }
}

// ---------- Confirm ----------

@Composable
private fun ConfirmStep(
    question: CheckQuestion,
    position: Int,
    total: Int,
    photos: List<File>,
    busy: Boolean,
    mood: Mood,
    actions: CheckActions,
    speaker: Speaker,
) {
    val math = question.confirmedMath ?: question.math
    val mathEditable = canEditMath(question)
    var editing by remember(question.id) { mutableStateOf(false) }
    var blankValue by remember(question.id, editing) { mutableStateOf(math.blankValue()) }

    Row(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        PhotoPages(photos, mood, Modifier.weight(0.5f).fillMaxHeight())
        Column(
            modifier = Modifier.weight(0.5f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Câu $position / $total",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(question.label, style = MaterialTheme.typography.titleLarge)
            }
            if (!editing && question.taskText.isNotBlank()) {
                Text(
                    question.taskText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        if (editing) "Em sửa số em đã viết:" else "App đọc được:",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (editing) {
                        MathLine(math, question.type, blankValue = blankValue)
                        NumberPad(
                            value = blankValue,
                            onValueChange = { blankValue = it },
                            mode = padModeFor(math),
                            enabled = !busy,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                if (mathEditable) {
                                    MathLine(math, question.type)
                                } else {
                                    ReadText(question.readAnswer, question.unsure)
                                }
                            }
                            SpeakButton(spokenAnswer(question), speaker)
                        }
                    }
                }
            }
            if (editing) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    KidButton(
                        text = "Lưu",
                        onClick = { actions.onConfirmEditMath(question.id, math.withBlank(blankValue)) },
                        style = KidButtonStyle.Positive,
                        enabled = !busy && blankValue.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    )
                    KidButton(
                        text = "Hủy",
                        onClick = { editing = false },
                        style = KidButtonStyle.Outlined,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                KidButton(
                    text = "Đúng rồi",
                    onClick = { actions.onConfirmCorrect(question.id) },
                    style = KidButtonStyle.Positive,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (mathEditable) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        KidButton(
                            text = "Chưa đúng",
                            onClick = { editing = true },
                            style = KidButtonStyle.Secondary,
                            enabled = !busy,
                            icon = Icons.Filled.Edit,
                            modifier = Modifier.weight(1f),
                        )
                        RetakeButton(enabled = !busy, modifier = Modifier.weight(1f)) { actions.onRetake(question.id) }
                    }
                } else {
                    // Text answers cannot be typed by a child here. A clearer photo is the only fix.
                    KidButton(
                        text = "Chưa đúng, chụp lại",
                        onClick = { actions.onRetake(question.id) },
                        style = KidButtonStyle.Secondary,
                        enabled = !busy,
                        icon = Icons.Filled.PhotoCamera,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            CallParentButton(onClick = { actions.onCallParent(question.id) }, enabled = !busy)
        }
    }
}

// ---------- Recheck ----------

/**
 * After grading: one wrong or unsure question. It shows only what the app read, never ✅ / ❌.
 * The only fix is a new photo: the child cannot type an answer here (decided 2026-12-15).
 */
@Composable
private fun RecheckStep(
    question: CheckQuestion,
    position: Int,
    total: Int,
    photos: List<File>,
    busy: Boolean,
    mood: Mood,
    actions: CheckActions,
    speaker: Speaker,
) {
    val math = question.confirmedMath ?: question.math
    Row(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        PhotoPages(photos, mood, Modifier.weight(0.5f).fillMaxHeight())
        Column(
            modifier = Modifier.weight(0.5f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Mình xem lại vài câu nhé ($position/$total)",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(question.label, style = MaterialTheme.typography.titleLarge)
            }
            if (question.taskText.isNotBlank()) {
                Text(
                    question.taskText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        "App đọc bài em là thế này, đúng không?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (canEditMath(question)) {
                                MathLine(math, question.type)
                            } else {
                                ReadText(question.readAnswer, question.unsure)
                            }
                        }
                        SpeakButton(spokenAnswer(question), speaker)
                    }
                }
            }
            KidButton(
                text = "Đúng rồi",
                onClick = { actions.onRecheckOk(question.id) },
                style = KidButtonStyle.Positive,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            KidButton(
                text = "Đọc sai, chụp lại",
                onClick = { actions.onRetake(question.id) },
                style = KidButtonStyle.Secondary,
                enabled = !busy,
                icon = Icons.Filled.PhotoCamera,
                modifier = Modifier.fillMaxWidth(),
            )
            CallParentButton(onClick = { actions.onCallParent(question.id) }, enabled = !busy)
        }
    }
}

@Composable
private fun RetakeButton(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    KidButton(
        text = "Chụp lại",
        onClick = onClick,
        style = KidButtonStyle.Outlined,
        enabled = enabled,
        icon = Icons.Filled.PhotoCamera,
        modifier = modifier,
    )
}

/**
 * The answer pages. With more than one page, the child picks the page with chips.
 * The owl sits under the photo, next to the zoom hint. Not in the right column: there it would push
 * "Lưu" below the number pad off the screen.
 */
@Composable
private fun PhotoPages(photos: List<File>, mood: Mood, modifier: Modifier = Modifier) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val current = photos.getOrNull(page) ?: photos.firstOrNull()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (photos.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                photos.indices.forEach { index ->
                    FilterChip(
                        selected = photos[index] == current,
                        onClick = { page = index },
                        label = { Text("Trang ${index + 1}", style = MaterialTheme.typography.titleMedium) },
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        }
        if (current != null) {
            ZoomablePhoto(current, Modifier.weight(1f).fillMaxWidth())
        } else {
            Spacer(Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CornerOwl(mood)
            if (current != null) {
                Text(
                    "Dùng 2 ngón tay để phóng to.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Pinch to zoom (1× to 5×), drag to move, double tap to zoom in or back out. */
@Composable
private fun ZoomablePhoto(file: File, modifier: Modifier = Modifier) {
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    // Keep the photo inside the box: it can move at most half of the extra size from zooming.
    fun clamp(value: Offset, zoom: Float): Offset {
        val maxX = size.width * (zoom - 1f) / 2f
        val maxY = size.height * (zoom - 1f) / 2f
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }
    val transformState = rememberTransformableState { centroid, zoomChange, panChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, 5f)
        // Zoom around the point between the fingers: that point stays under the fingers.
        val fromCenter = centroid - Offset(size.width / 2f, size.height / 2f)
        val zoomed = fromCenter - (fromCenter - offset) * (newScale / scale)
        offset = clamp(zoomed + panChange, newScale)
        scale = newScale
    }
    Box(
        modifier
            .clip(MaterialTheme.shapes.large)
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(file) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            }
            .transformable(transformState),
    ) {
        PhotoImage(
            file,
            maxEdgePx = 2400,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        )
    }
}

/** The child's text, with the words Claude was not sure about marked in yellow. */
@Composable
private fun ReadText(text: String, unsure: List<String>) {
    if (text.isBlank()) {
        Text("Mình chưa thấy em viết gì.", style = MaterialTheme.typography.headlineMedium)
        return
    }
    val marked = markUnsure(text, unsure, MaterialTheme.colorScheme.secondaryContainer)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(marked, style = MaterialTheme.typography.displaySmall)
        if (marked.spanStyles.isNotEmpty()) {
            Text(
                "Chỗ tô vàng: mình chưa chắc. Em xem kỹ nhé.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun markUnsure(text: String, unsure: List<String>, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    unsure.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { word ->
        var start = text.indexOf(word)
        while (start >= 0) {
            addStyle(SpanStyle(background = color), start, start + word.length)
            start = text.indexOf(word, start + word.length)
        }
    }
}

// ---------- Math helpers ----------

private fun canEditMath(question: CheckQuestion): Boolean =
    question.type in MATH_TYPES && (question.confirmedMath ?: question.math).blank != MathBlank.NONE

private fun padModeFor(math: MathItem): NumberPadMode =
    if (math.blank == MathBlank.OP) NumberPadMode.COMPARE else NumberPadMode.DIGITS

private fun MathItem.blankValue(): String = when (blank) {
    MathBlank.LEFT -> left
    MathBlank.OP -> op
    MathBlank.RIGHT -> right
    MathBlank.RESULT -> result
    MathBlank.NONE -> ""
}

private fun MathItem.withBlank(value: String): MathItem = when (blank) {
    MathBlank.LEFT -> copy(left = value)
    MathBlank.OP -> copy(op = value)
    MathBlank.RIGHT -> copy(right = value)
    MathBlank.RESULT -> copy(result = value)
    MathBlank.NONE -> this
}

private data class MathPart(val text: String, val isBlank: Boolean)

/** "27 + 18 = 35" as parts. COMPARE has no "= result": "45 > 38". [blankValue] replaces the child's part. */
private fun mathParts(item: MathItem, type: QuestionType, blankValue: String? = null): List<MathPart> {
    fun part(field: MathBlank, text: String): MathPart {
        val isBlank = item.blank == field
        return MathPart(if (isBlank && blankValue != null) blankValue else text, isBlank)
    }
    val parts =
        mutableListOf(part(MathBlank.LEFT, item.left), part(MathBlank.OP, item.op), part(MathBlank.RIGHT, item.right))
    if (type != QuestionType.COMPARE) {
        parts += MathPart("=", isBlank = false)
        parts += part(MathBlank.RESULT, item.result)
    }
    return parts
}

private fun formatMath(item: MathItem, type: QuestionType): String =
    mathParts(item, type).joinToString(" ") { it.text.ifBlank { "?" } }

/** Words for TextToSpeech. A voice reads "lớn hơn" better than ">". */
private fun spokenMath(item: MathItem, type: QuestionType): String = mathParts(item, type).joinToString(" ") { part ->
    when (part.text.trim()) {
        "" -> "chỗ trống"
        "+" -> "cộng"
        "-", "−" -> "trừ"
        "×", "x" -> "nhân"
        ":", "÷" -> "chia"
        "=" -> "bằng"
        ">" -> "lớn hơn"
        "<" -> "bé hơn"
        else -> part.text
    }
}

private fun spokenAnswer(question: CheckQuestion): String = if (canEditMath(question)) {
    spokenMath(question.confirmedMath ?: question.math, question.type)
} else {
    question.confirmedAnswer ?: question.readAnswer
}

/** What the child wrote, as short text for the result cards and the fix screen. */
private fun answerText(question: CheckQuestion): String = if (canEditMath(question)) {
    formatMath(question.confirmedMath ?: question.math, question.type)
} else {
    question.confirmedAnswer ?: question.readAnswer
}

/** The math item in very large type. The child's part sits in a yellow box. */
@Composable
private fun MathLine(item: MathItem, type: QuestionType, modifier: Modifier = Modifier, blankValue: String? = null) {
    val parts = mathParts(item, type, blankValue)
    val length = parts.sumOf { it.text.length }
    // Long grade 4 numbers must still fit on the card.
    val fontSize = when {
        length <= 12 -> 64.sp
        length <= 18 -> 52.sp
        else -> 40.sp
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        parts.forEach { part ->
            if (part.isBlank) {
                BlankBox(part.text, fontSize)
            } else {
                Text(part.text, fontSize = fontSize, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BlankBox(text: String, fontSize: TextUnit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(3.dp, MaterialTheme.colorScheme.secondary),
    ) {
        Text(
            text.ifEmpty { "?" },
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 96.dp).padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
}

// ---------- Results ----------

@Composable
private fun ResultsStep(questions: List<CheckQuestion>, busy: Boolean, mood: Mood, actions: CheckActions) {
    val correct = questions.count { it.status == QuestionStatus.CORRECT }
    val anyIncorrect = questions.any { it.status == QuestionStatus.INCORRECT }
    Column(
        modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            CornerOwl(mood)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Kết quả", style = MaterialTheme.typography.displaySmall)
                Text("Em làm đúng $correct / ${questions.size} câu.", style = MaterialTheme.typography.titleLarge)
                if (anyIncorrect) Text("Bấm vào câu ❌ để sửa nhé.", style = MaterialTheme.typography.bodyLarge)
            }
            KidButton("Xong", actions::onFinish, Modifier.widthIn(min = 240.dp), enabled = !busy)
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 280.dp),
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(questions, key = { it.id }) { question ->
                ResultCard(question, enabled = !busy, onOpenFix = { actions.onOpenFix(question.id) })
            }
        }
    }
}

private data class StatusLook(val emoji: String, val note: String, val container: Color)

@Composable
private fun statusLook(status: QuestionStatus): StatusLook {
    val colors = MaterialTheme.colorScheme
    return when (status) {
        QuestionStatus.CORRECT -> StatusLook("✅", "Đúng rồi", colors.tertiaryContainer)
        QuestionStatus.INCORRECT -> StatusLook("❌", "Bấm để sửa", colors.secondaryContainer)
        QuestionStatus.NEEDS_HELP -> StatusLook("❓", "Anh/chị sẽ xem", colors.surfaceVariant)
        QuestionStatus.READ, QuestionStatus.CONFIRMED -> StatusLook("⏳", "Chưa chấm", colors.surfaceContainerHighest)
    }
}

@Composable
private fun ResultCard(question: CheckQuestion, enabled: Boolean, onOpenFix: () -> Unit) {
    val look = statusLook(question.status)
    val canFix = question.status == QuestionStatus.INCORRECT
    val contentColor = MaterialTheme.colorScheme.onSurface
    Card(
        onClick = onOpenFix,
        enabled = canFix && enabled,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = look.container,
            contentColor = contentColor,
            disabledContainerColor = look.container,
            disabledContentColor = contentColor,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (canFix) 4.dp else 0.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    question.label,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(look.emoji, fontSize = 48.sp)
            }
            Text(
                answerText(question),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                look.note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- Fix ----------

@Composable
private fun FixStep(
    question: CheckQuestion,
    busy: Boolean,
    pinMessage: String?,
    mood: Mood,
    actions: CheckActions,
    speaker: Speaker,
) {
    val math = question.confirmedMath ?: question.math
    val mathFix = canEditMath(question)
    val stillWrong = question.status == QuestionStatus.INCORRECT
    // A new wrong attempt clears the pad, so the child starts again.
    var answer by remember(question.id, question.wrongAttempts) { mutableStateOf("") }
    val canMoreHint = stillWrong && question.helpLevel < MAX_HINTS && question.helpLevel < question.hints.size
    val showCallParent = question.wrongAttempts >= MAX_WRONG_ATTEMPTS || (question.helpLevel >= MAX_HINTS && stillWrong)
    var askPin by remember(question.id) { mutableStateOf(false) }
    if (askPin && stillWrong) {
        ParentPinDialog(
            message = pinMessage,
            busy = busy,
            onSubmit = { pin -> actions.onReopenRead(question.id, pin) },
            onDismiss = {
                askPin = false
                actions.onDismissPinMessage()
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        // Left: the question, what was wrong, and the hints.
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // The owl sits next to the label and the task, so it adds almost no height. Not on the right:
            // the number pad and "Kiểm tra" need all of that column.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CornerOwl(mood)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(question.label, style = MaterialTheme.typography.headlineMedium)
                    if (question.taskText.isNotBlank()) {
                        Text(
                            question.taskText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text("Em đã viết: ${answerText(question)}", style = MaterialTheme.typography.titleLarge)
            when (question.status) {
                QuestionStatus.CORRECT -> MessageCard("🎉 Đúng rồi! Em giỏi quá!", MessageTone.Good)

                QuestionStatus.NEEDS_HELP -> MessageCard("Câu này anh/chị sẽ xem cùng em nhé.", MessageTone.Neutral)

                else -> {
                    if (question.wrongAttempts > 0) MessageCard("Chưa đúng. Em thử lại nhé!", MessageTone.Warning)
                    if (question.messageForKid.isNotBlank()) {
                        MessageCard(question.messageForKid, MessageTone.Neutral, speaker)
                    }
                    question.hints.take(question.helpLevel).forEachIndexed { index, hint ->
                        HintCard(index + 1, hint, speaker)
                    }
                    if (canMoreHint) {
                        KidButton(
                            text = "Gợi ý thêm",
                            onClick = { actions.onMoreHint(question.id) },
                            style = KidButtonStyle.Secondary,
                            enabled = !busy,
                            icon = Icons.Filled.Lightbulb,
                        )
                    }
                }
            }
            // The app read the notebook wrong and the child confirmed it by mistake. A parent opens the
            // check of this question again (PIN), so the child is not stuck with a wrong ❌.
            // In this column, not on the right: there the number pad needs all the height.
            if (stillWrong) {
                KidButton(
                    text = "App đọc sai bài em",
                    onClick = { askPin = true },
                    style = KidButtonStyle.Outlined,
                    enabled = !busy,
                    icon = Icons.Filled.Lock,
                )
            }
        }
        // Right: the fix input and the way back.
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (stillWrong && mathFix) {
                MathLine(math, question.type, blankValue = answer)
                NumberPad(value = answer, onValueChange = { answer = it }, mode = padModeFor(math), enabled = !busy)
                KidButton(
                    text = "Kiểm tra",
                    onClick = { actions.onMathFix(question.id, answer) },
                    enabled = !busy && answer.isNotBlank(),
                    modifier = Modifier.widthIn(min = 360.dp),
                )
            } else if (stillWrong) {
                Spacer(Modifier.weight(1f))
                Text(
                    "Em sửa bài trong vở, rồi chụp lại câu này nhé.",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                KidButton(
                    text = "Sửa trong vở rồi chụp lại",
                    onClick = { actions.onRetake(question.id) },
                    enabled = !busy,
                    icon = Icons.Filled.PhotoCamera,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                KidButton(
                    text = "Quay lại",
                    onClick = actions::onBackToResults,
                    style = KidButtonStyle.Outlined,
                    enabled = !busy,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                )
                if (showCallParent) {
                    KidButton(
                        text = "Gọi anh/chị",
                        onClick = { actions.onCallParent(question.id) },
                        style = KidButtonStyle.Secondary,
                        enabled = !busy,
                    )
                }
            }
        }
    }
}

@Composable
private fun HintCard(level: Int, hint: String, speaker: Speaker) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("💡 Gợi ý $level", style = MaterialTheme.typography.titleMedium)
                Text(hint, style = MaterialTheme.typography.bodyLarge)
            }
            SpeakButton(hint, speaker)
        }
    }
}

// ---------- Summary ----------

@Composable
private fun SummaryStep(
    summary: SessionSummary,
    mood: Mood,
    celebration: StreakCelebration?,
    speaker: Speaker,
    onExit: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        // The celebration row is taller than the owl alone, so the gaps are a bit smaller then.
        verticalArrangement = Arrangement.spacedBy(
            if (celebration != null) 24.dp else 32.dp,
            Alignment.CenterVertically,
        ),
    ) {
        SummaryOwl(mood, celebration, speaker)
        Text("Em đã kiểm tra xong bài!", style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            CountCard("Đúng ngay", summary.firstTry, MaterialTheme.colorScheme.tertiaryContainer)
            CountCard(
                "Đúng sau gợi ý",
                summary.afterHint + summary.afterGuidance,
                MaterialTheme.colorScheme.primaryContainer,
            )
            CountCard("Cần anh/chị xem", summary.needsHelp, MaterialTheme.colorScheme.secondaryContainer)
        }
        KidButton("Về màn hình chính", onExit, icon = Icons.Filled.Home)
    }
}

@Composable
private fun CountCard(label: String, count: Int, color: Color) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = color),
        modifier = Modifier.widthIn(min = 260.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp).align(Alignment.CenterHorizontally),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("$count", style = MaterialTheme.typography.displayLarge)
            Text(label, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
    }
}

// ---------- Shared parts ----------

private enum class MessageTone { Good, Warning, Neutral }

@Composable
private fun MessageCard(text: String, tone: MessageTone, speaker: Speaker? = null) {
    val colors = MaterialTheme.colorScheme
    val container = when (tone) {
        MessageTone.Good -> colors.tertiaryContainer
        MessageTone.Warning -> colors.secondaryContainer
        MessageTone.Neutral -> colors.surfaceContainerLowest
    }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (speaker != null) SpeakButton(text, speaker)
        }
    }
}

@Composable
private fun CallParentButton(onClick: () -> Unit, enabled: Boolean) {
    KidButton(text = "Gọi anh/chị", onClick = onClick, style = KidButtonStyle.Text, enabled = enabled)
}

@Composable
private fun HelpPopup(speaker: Speaker, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { KidButton("Được", onDismiss, Modifier.widthIn(min = 200.dp)) },
        icon = { Text("🙋", fontSize = 64.sp) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(HELP_POPUP_TEXT, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                SpeakButton(HELP_POPUP_TEXT, speaker)
            }
        },
        modifier = Modifier.widthIn(max = 720.dp),
    )
}

// ---------- Previews ----------

private object PreviewActions : CheckActions {
    override fun onTaskPhoto(file: File) = Unit
    override fun onAnswerPhoto(file: File) = Unit
    override fun onRemovePhoto(kind: PhotoKind, index: Int) = Unit
    override fun onTaskDone() = Unit
    override fun onAnswerDone() = Unit
    override fun onRetryRead() = Unit
    override fun onConfirmCorrect(questionId: String) = Unit
    override fun onConfirmEditMath(questionId: String, math: MathItem) = Unit
    override fun onRetake(questionId: String) = Unit
    override fun onRetakePhoto(questionId: String, file: File) = Unit
    override fun onCancelRetake(questionId: String) = Unit
    override fun onCallParent(questionId: String?) = Unit
    override fun onDismissError() = Unit
    override fun onRetryGrade() = Unit
    override fun onOpenFix(questionId: String) = Unit
    override fun onMoreHint(questionId: String) = Unit
    override fun onMathFix(questionId: String, answer: String) = Unit

    override fun onReopenRead(questionId: String, pin: String) = Unit

    override fun onRecheckOk(questionId: String) = Unit

    override fun onDismissPinMessage() = Unit
    override fun onBackToResults() = Unit
    override fun onFinish() = Unit
}

private val NO_MATH = MathItem("", "", "", "", MathBlank.NONE)

private fun sampleQuestion(
    id: String,
    label: String,
    type: QuestionType,
    taskText: String,
    readAnswer: String,
    math: MathItem = NO_MATH,
    status: QuestionStatus = QuestionStatus.READ,
    helpLevel: Int = 0,
    hints: List<String> = emptyList(),
    messageForKid: String = "",
    wrongAttempts: Int = 0,
) = CheckQuestion(
    id = id,
    sessionId = "s1",
    index = id.toInt() - 1,
    label = label,
    type = type,
    taskText = taskText,
    passageText = "",
    readAnswer = readAnswer,
    math = math,
    unsure = if (type == QuestionType.READING) listOf("rùa") else emptyList(),
    confirmedAnswer = null,
    confirmedMath = null,
    readFixedByKid = false,
    status = status,
    outcome = null,
    helpLevel = helpLevel,
    hints = hints,
    messageForKid = messageForKid,
    wrongAttempts = wrongAttempts,
)

private val SAMPLE_QUESTIONS = listOf(
    sampleQuestion(
        "1", "Bài 1a", QuestionType.ARITHMETIC, "Tính: 27 + 18", "27 + 18 = 35",
        MathItem("27", "+", "18", "35", MathBlank.RESULT),
        status = QuestionStatus.INCORRECT,
        helpLevel = 1,
        hints = listOf("Em kiểm tra phần nhớ nhé.", "7 + 8 = 15, viết 5 nhớ 1.", "2 + 1 + 1 = 4. Vậy 27 + 18 = 4?"),
        messageForKid = "Gần đúng rồi! Em xem lại hàng chục nhé.",
    ),
    sampleQuestion(
        "2",
        "Bài 1b",
        QuestionType.COMPARE,
        "Điền dấu > < =: 45 … 38",
        "45 > 38",
        MathItem("45", ">", "38", "", MathBlank.OP),
        status = QuestionStatus.CORRECT,
    ),
    sampleQuestion(
        "3", "Bài 2", QuestionType.READING, "Vì sao rùa thắng thỏ?", "Vì rùa chăm chỉ và không bỏ cuộc.",
        status = QuestionStatus.INCORRECT,
        helpLevel = 3,
        hints = listOf("Em đọc lại đoạn 2 nhé.", "Thỏ đã làm gì giữa đường?", "Thỏ ngủ quên, còn rùa đi tiếp."),
        messageForKid = "Em trả lời đúng một ý rồi. Còn thỏ thì sao?",
    ),
    sampleQuestion(
        "4",
        "Bài 3",
        QuestionType.WORD_PROBLEM,
        "Lan có 12 quả táo...",
        "Đáp số: 7 quả táo",
        status = QuestionStatus.NEEDS_HELP,
    ),
)

private val SAMPLE_STATE = CheckUiState(
    profile = KidProfile("p1", "Bé lớp 2", 2),
    sessionId = "s1",
    questions = SAMPLE_QUESTIONS,
    answerPhotos = listOf(File("/preview/a1.jpg"), File("/preview/a2.jpg")),
)

@Composable
private fun PreviewFlow(state: CheckUiState) {
    HomeworkBuddyTheme {
        CheckFlowScreen(state = state, actions = PreviewActions, events = emptyFlow(), onExit = {})
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun CaptureTaskPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.CaptureTask))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun UnreadablePreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Unreadable(attempts = 2)))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ReadingPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Reading))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ReadFailedPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.ReadFailed(AppError.Network)))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ConfirmMathPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Confirm("1")))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ConfirmTextPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Confirm("3")))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun RecheckMathPreview() =
    PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Recheck("1", position = 1, total = 2)))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun RecheckTextPreview() =
    PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Recheck("3", position = 2, total = 2)))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ResultsPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Results))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FixMathPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Fix("1")))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FixTextPreview() = PreviewFlow(SAMPLE_STATE.copy(step = CheckStep.Fix("3")))

private val SAMPLE_SUMMARY = CheckStep.Summary(
    SessionSummary(total = 6, firstTry = 3, afterHint = 1, afterGuidance = 1, needsHelp = 1),
)

/** Not the first finished session today: a HAPPY owl, no streak card. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SummaryPreview() = PreviewFlow(SAMPLE_STATE.copy(step = SAMPLE_SUMMARY))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SummaryCelebrationPreview() = PreviewFlow(
    SAMPLE_STATE.copy(step = SAMPLE_SUMMARY, celebration = StreakCelebration(days = 3, milestone = false)),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SummaryMilestonePreview() = PreviewFlow(
    SAMPLE_STATE.copy(step = SAMPLE_SUMMARY, celebration = StreakCelebration(days = 100, milestone = true)),
)
