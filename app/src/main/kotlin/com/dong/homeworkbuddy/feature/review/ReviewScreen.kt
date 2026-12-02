package com.dong.homeworkbuddy.feature.review

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.StreakCelebration
import com.dong.homeworkbuddy.feature.character.moodFor
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.friendlyError
import com.dong.homeworkbuddy.ui.CornerOwl
import com.dong.homeworkbuddy.ui.CornerOwlBox
import com.dong.homeworkbuddy.ui.KidCountCard
import com.dong.homeworkbuddy.ui.KidMessageCard
import com.dong.homeworkbuddy.ui.KidTone
import com.dong.homeworkbuddy.ui.KidWaiting
import com.dong.homeworkbuddy.ui.PreviewVoiceInput
import com.dong.homeworkbuddy.ui.SilentSpeaker
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.SummaryOwl
import com.dong.homeworkbuddy.ui.VoiceInput
import com.dong.homeworkbuddy.ui.VoiceUi
import com.dong.homeworkbuddy.ui.keyboardOpen
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.rememberVoiceInput
import com.dong.homeworkbuddy.ui.subjectLabel
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW

private const val NOTHING_DUE_TEXT = "Lượt này chưa có câu cần ôn."
private const val NOT_GRADED_TEXT = "Câu này mình chưa chấm được. Em xem đáp án nhé."

/** Above the question of a SIMILAR card or a variant: the child answers without the book (§16.1, §18). */
private const val CLOSED_BOOK_TEXT = "📕 Em gấp sách lại rồi làm nhé!"

/** Above the question of a bonus card (server/CONTRACT.md §18.1): an old item that comes back once more. */
private const val BONUS_TEXT = "⭐ Câu ôn thêm"
private const val ASK_EXPLAIN_TEXT = "🙋 Nhờ anh/chị giải thích"
private const val EXPLAIN_SENT_TEXT = "✅ Mình đã nhắn anh/chị rồi. Anh/chị sẽ giải thích cho em sau nhé."

/** A typed answer is short. This only stops a stuck key from filling the screen. */
private const val MAX_TYPED_LENGTH = 300

/**
 * A review session: up to 5 questions from approved lessons. The child answers by voice or by typing.
 * It only reads [state] and calls [actions]. ReviewViewModel has the logic.
 * - Voice input (listening, live text) is screen state: the ViewModel only gets the final text
 *   with [ReviewActions.onHeard].
 * - System Back is handled by the caller (it asks "Dừng ôn bài?").
 * @param onExit "Xong" on the summary, or "Về trang chính" when nothing is due.
 */
@Composable
fun ReviewScreen(state: ReviewUiState, actions: ReviewActions, onExit: () -> Unit, modifier: Modifier = Modifier) {
    val speaker = rememberSpeaker()
    val voice = rememberVoiceInput(onFinal = actions::onHeard)
    // Only the Ask step listens. Any other step closes the microphone.
    val asking = state.step is ReviewStep.Ask
    LaunchedEffect(asking) {
        if (!asking) voice.cancel()
    }
    // An old voice message does not belong to the next question.
    val itemId = state.step.itemId()
    LaunchedEffect(itemId) { voice.dismissMessage() }
    ReviewContent(state, actions, onExit, speaker, voice, modifier)
}

private fun ReviewStep.itemId(): String? = when (this) {
    is ReviewStep.Ask -> itemId
    is ReviewStep.Heard -> itemId
    is ReviewStep.Grading -> itemId
    is ReviewStep.GradeFailed -> itemId
    is ReviewStep.Feedback -> itemId
    ReviewStep.Loading, ReviewStep.NothingDue, is ReviewStep.Summary -> null
}

/** The screen without the real microphone, so previews can show every voice state. */
@Composable
private fun ReviewContent(
    state: ReviewUiState,
    actions: ReviewActions,
    onExit: () -> Unit,
    speaker: Speaker,
    voice: VoiceInput,
    modifier: Modifier = Modifier,
) {
    // The small owl (M4). Centered steps have it in the top-start corner, card steps under the question.
    val mood = moodFor(state)
    Box(modifier.fillMaxSize()) {
        when (val step = state.step) {
            ReviewStep.Loading -> CornerOwlBox(mood) { KidWaiting("Em chờ mình một chút nhé…") }

            ReviewStep.NothingDue -> CornerOwlBox(mood) { NothingDueStep(speaker, onExit) }

            is ReviewStep.Summary -> SummaryStep(step.summary, mood, state.celebration, speaker, onExit)

            else -> {
                val entry = state.entries.firstOrNull { it.item.id == step.itemId() }
                if (entry == null) {
                    CornerOwlBox(mood) { KidWaiting("Em chờ mình một chút nhé…") }
                } else {
                    CardStep(state, step, entry, mood, actions, speaker, voice)
                }
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
    }
}

/** The steps of one card: the question on the left, the answer part on the right. */
@Composable
private fun CardStep(
    state: ReviewUiState,
    step: ReviewStep,
    entry: ReviewEntry,
    mood: Mood,
    actions: ReviewActions,
    speaker: Speaker,
    voice: VoiceInput,
) {
    val itemId = entry.item.id
    // Typing stays open (with its text) while the child goes from Heard back to Ask for this card.
    var typing by rememberSaveable(itemId) { mutableStateOf(false) }
    var typed by rememberSaveable(itemId) { mutableStateOf("") }
    // The hint stays on screen after Ask (while the answer is checked), until the feedback.
    var lastAsk by remember(itemId) { mutableStateOf<ReviewStep.Ask?>(null) }
    LaunchedEffect(step) {
        if (step is ReviewStep.Ask) lastAsk = step
    }
    val ask = when (step) {
        is ReviewStep.Ask -> step
        is ReviewStep.Feedback -> null
        else -> lastAsk
    }
    val isLast = state.index >= state.entries.lastIndex

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ProgressHeader(position = state.index + 1, total = state.entries.size, entry = entry)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(0.55f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // On every step of the card: it says what kind of card this is.
                    if (entry.bonus) NoteCard(BONUS_TEXT, speaker)
                    val closedBook = entry.item.origin == ReviewOrigin.SIMILAR || entry.variant != null
                    if (step is ReviewStep.Ask && closedBook) NoteCard(CLOSED_BOOK_TEXT, speaker)
                    QuestionCard(entry.shown.question, speaker)
                    if (ask != null && (ask.hint != null || ask.message != null)) {
                        HintCard(hint = ask.hint, message = ask.message, speaker = speaker)
                    }
                    // Under the question, not in the right column: there the feedback, the answer and
                    // "Câu tiếp theo" already fill the height, and a new card pushed the button off the screen.
                    if (step is ReviewStep.Feedback) {
                        ExplainArea(step.explainRequested, state.busy, speaker, actions::onAskExplain)
                    }
                }
                // The owl stays in the bottom-start corner, under the question. It hides while the keyboard
                // is open: then the question and the hint need all the height that is left.
                if (!keyboardOpen()) CornerOwl(mood)
            }
            Column(
                modifier = Modifier.weight(0.45f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (step) {
                    is ReviewStep.Ask -> if (voice.ui.listening) {
                        ListeningPanel(voice.ui.partial, onStop = voice::stop)
                    } else {
                        AskPanel(
                            voice = voice,
                            typing = typing || (!voice.ui.available && !voice.ui.checking),
                            typed = typed,
                            busy = state.busy,
                            speaker = speaker,
                            onTypedChange = { typed = it.take(MAX_TYPED_LENGTH) },
                            onOpenTyping = { typing = true },
                            onCloseTyping = { typing = false },
                            onSend = {
                                val text = typed.trim()
                                if (text.isNotEmpty()) {
                                    typed = ""
                                    actions.onTyped(text)
                                }
                            },
                            onDontKnow = actions::onDontKnow,
                        )
                    }

                    is ReviewStep.Heard -> HeardPanel(
                        text = step.text,
                        busy = state.busy,
                        speaker = speaker,
                        onConfirm = actions::onConfirmHeard,
                        onSpeakAgain = {
                            actions.onSpeakAgain()
                            // "Nói lại" means "say it again": open the microphone at once.
                            voice.start()
                        },
                        onType = {
                            typed = step.text.take(MAX_TYPED_LENGTH)
                            typing = true
                            actions.onSpeakAgain()
                        },
                    )

                    is ReviewStep.Grading -> GradingPanel()

                    is ReviewStep.GradeFailed -> GradeFailedPanel(step.error, state.busy, actions)

                    is ReviewStep.Feedback -> FeedbackPanel(
                        step = step,
                        entry = entry,
                        isLast = isLast,
                        speaker = speaker,
                        onNext = actions::onNext,
                    )

                    // Not card steps: ReviewContent shows them.
                    ReviewStep.Loading, ReviewStep.NothingDue, is ReviewStep.Summary -> Unit
                }
            }
        }
    }
}

@Composable
private fun ProgressHeader(position: Int, total: Int, entry: ReviewEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Text(
                "Câu $position / $total",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            val lesson = listOf(entry.lessonTitle, subjectLabel(entry.subject)).filter { it.isNotBlank() }
            Text(
                lesson.joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        LinearProgressIndicator(
            progress = { if (total > 0) position.toFloat() / total else 0f },
            modifier = Modifier.fillMaxWidth().height(10.dp),
        )
    }
}

@Composable
private fun QuestionCard(question: String, speaker: Speaker) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                question,
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            SpeakButton(question, speaker)
        }
    }
}

/**
 * A short line above the question: "📕 Em gấp sách lại rồi làm nhé!" (a similar question or a variant is
 * answered without the book) or "⭐ Câu ôn thêm" (a bonus card).
 */
@Composable
private fun NoteCard(text: String, speaker: Speaker) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            SpeakButton(text, speaker)
        }
    }
}

/** Second try: the grader's message (if any) and the hint from the lesson. */
@Composable
private fun HintCard(hint: String?, message: String?, speaker: Speaker) {
    val lines = listOfNotNull(message?.takeIf { it.isNotBlank() }, hint?.takeIf { it.isNotBlank() })
    if (lines.isEmpty()) return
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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("💡 Gợi ý", style = MaterialTheme.typography.titleMedium)
                lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }
            SpeakButton(lines.joinToString(". "), speaker)
        }
    }
}

// ---------- Answer panels ----------

@Composable
private fun AskPanel(
    voice: VoiceInput,
    typing: Boolean,
    typed: String,
    busy: Boolean,
    speaker: Speaker,
    onTypedChange: (String) -> Unit,
    onOpenTyping: () -> Unit,
    onCloseTyping: () -> Unit,
    onSend: () -> Unit,
    onDontKnow: () -> Unit,
) {
    voice.ui.message?.let { KidMessageCard(it, KidTone.Warning, speaker) }
    if (typing) {
        TypingField(
            value = typed,
            onValueChange = onTypedChange,
            onSend = onSend,
            enabled = !busy,
            // Open the keyboard only when the child asked for it, not on every question.
            autoFocus = voice.ui.available,
        )
        KidButton(
            text = "Gửi",
            onClick = onSend,
            style = KidButtonStyle.Positive,
            enabled = !busy && typed.isNotBlank(),
            icon = Icons.AutoMirrored.Filled.Send,
            modifier = Modifier.fillMaxWidth(),
        )
        if (voice.ui.available) {
            KidButton(
                text = "Nói thay vì gõ",
                onClick = onCloseTyping,
                style = KidButtonStyle.Text,
                enabled = !busy,
                icon = Icons.Filled.Mic,
            )
        }
    } else {
        MicButton(onClick = voice::start, enabled = !busy && voice.ui.available)
        KidButton(
            text = "Gõ câu trả lời",
            onClick = onOpenTyping,
            style = KidButtonStyle.Outlined,
            enabled = !busy,
            icon = Icons.Filled.Keyboard,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    KidButton(
        text = "Mình chưa nhớ",
        onClick = onDontKnow,
        style = KidButtonStyle.Secondary,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The big "Bấm để nói" button. */
@Composable
private fun MicButton(onClick: () -> Unit, enabled: Boolean) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp).semantics {
            contentDescription = "Bấm để nói"
            role = Role.Button
        },
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(80.dp))
            Text("Bấm để nói", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun TypingField(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean,
    autoFocus: Boolean,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) focus.requestFocus()
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        textStyle = MaterialTheme.typography.headlineSmall,
        placeholder = { Text("Em gõ câu trả lời ở đây", style = MaterialTheme.typography.titleMedium) },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Send,
        ),
        keyboardActions = KeyboardActions(onSend = { onSend() }),
        minLines = 2,
        maxLines = 4,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

@Composable
private fun ListeningPanel(partial: String, onStop: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "mic")
    val scale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 700), RepeatMode.Reverse),
        label = "mic-scale",
    )
    Spacer(Modifier.height(8.dp))
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(200.dp)) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(200.dp).graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        ) {}
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(140.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Filled.Mic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(80.dp),
                )
            }
        }
    }
    Text("Mình đang nghe…", style = MaterialTheme.typography.headlineMedium)
    Text(
        partial.ifBlank { "Em nói câu trả lời nhé." },
        style = MaterialTheme.typography.headlineSmall,
        color = if (partial.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    KidButton(text = "Dừng", onClick = onStop, icon = Icons.Filled.Stop, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun HeardPanel(
    text: String,
    busy: Boolean,
    speaker: Speaker,
    onConfirm: () -> Unit,
    onSpeakAgain: () -> Unit,
    onType: () -> Unit,
) {
    Text(
        "Mình nghe được:",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    )
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            SpeakButton(text, speaker)
        }
    }
    KidButton(
        text = "Đúng rồi",
        onClick = onConfirm,
        style = KidButtonStyle.Positive,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        KidButton(
            text = "Nói lại",
            onClick = onSpeakAgain,
            style = KidButtonStyle.Secondary,
            enabled = !busy,
            icon = Icons.Filled.Mic,
            modifier = Modifier.weight(1f),
        )
        KidButton(
            text = "Gõ",
            onClick = onType,
            style = KidButtonStyle.Outlined,
            enabled = !busy,
            icon = Icons.Filled.Keyboard,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun GradingPanel() {
    Spacer(Modifier.height(48.dp))
    CircularProgressIndicator(Modifier.size(96.dp), strokeWidth = 8.dp)
    Text("Mình đang chấm…", style = MaterialTheme.typography.headlineMedium)
    Text("Em chờ một chút nhé.", style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun GradeFailedPanel(error: AppError, busy: Boolean, actions: ReviewActions) {
    Text("🤔", fontSize = 80.sp)
    Text(friendlyError(error), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    KidButton(
        text = "Thử lại",
        onClick = actions::onRetryGrade,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
    KidButton(
        text = "Bỏ qua câu này",
        onClick = actions::onSkip,
        style = KidButtonStyle.Secondary,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * How the feedback card looks for each outcome. The text is [ReviewStep.Feedback.message]: the ViewModel
 * puts the grader's message or its own fixed text there. [fallback] shows only when that message is blank.
 */
private data class FeedbackLook(val emoji: String, val fallback: String, val container: Color, val showAnswer: Boolean)

@Composable
private fun feedbackLook(outcome: CardOutcome): FeedbackLook {
    val colors = MaterialTheme.colorScheme
    return when (outcome) {
        CardOutcome.FIRST_TRY -> FeedbackLook("🎉", "Đúng rồi! Em giỏi quá!", colors.tertiaryContainer, false)

        CardOutcome.AFTER_HINT -> FeedbackLook("👏", "Đúng rồi! Em cố gắng lắm!", colors.tertiaryContainer, false)

        // Gentle: the child did not know it, and that is fine. Amber, never red.
        CardOutcome.SHOWN_ANSWER ->
            FeedbackLook("🤗", "Không sao đâu, mình cùng xem đáp án nhé.", colors.secondaryContainer, true)

        CardOutcome.NOT_GRADED -> FeedbackLook("🙂", NOT_GRADED_TEXT, colors.surfaceContainerLowest, true)

        // The ViewModel skips this step after "Bỏ qua câu này". Kept so the screen never breaks.
        CardOutcome.SKIPPED -> FeedbackLook("🙂", "Mình bỏ qua câu này nhé.", colors.surfaceContainerLowest, false)
    }
}

@Composable
private fun FeedbackPanel(
    step: ReviewStep.Feedback,
    entry: ReviewEntry,
    isLast: Boolean,
    speaker: Speaker,
    onNext: () -> Unit,
) {
    val look = feedbackLook(step.outcome)
    val text = step.message.trim().ifEmpty { look.fallback }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = look.container),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(look.emoji, fontSize = 72.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                SpeakButton(text, speaker)
            }
        }
    }
    if (look.showAnswer) AnswerCard(entry.shown.answer, entry.shown.sourceQuote, speaker)
    KidButton(
        text = if (isLast) "Xem kết quả" else "Câu tiếp theo",
        onClick = onNext,
        icon = Icons.AutoMirrored.Filled.ArrowForward,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * "Nhờ anh/chị giải thích" on the Feedback step (every outcome), or the "sent" card after the tap.
 * Only the step flag changes, never the schedule.
 */
@Composable
private fun ExplainArea(requested: Boolean, busy: Boolean, speaker: Speaker, onAskExplain: () -> Unit) {
    if (requested) {
        KidMessageCard(EXPLAIN_SENT_TEXT, KidTone.Good, speaker)
    } else {
        KidButton(
            text = ASK_EXPLAIN_TEXT,
            onClick = onAskExplain,
            style = KidButtonStyle.Outlined,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The right answer and the sentence from the lesson that supports it. */
@Composable
private fun AnswerCard(answer: String, quote: String, speaker: Speaker) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    "Đáp án: $answer",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                SpeakButton(answer, speaker)
            }
            if (quote.isNotBlank()) {
                Text(
                    "Trong bài có câu: «$quote»",
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------- End of the session ----------

@Composable
private fun NothingDueStep(speaker: Speaker, onExit: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
    ) {
        Text("🌟", fontSize = 120.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(NOTHING_DUE_TEXT, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            SpeakButton(NOTHING_DUE_TEXT, speaker)
        }
        KidButton("Về trang chính", onExit, icon = Icons.Filled.Home)
    }
}

@Composable
private fun SummaryStep(
    summary: ReviewSummary,
    mood: Mood,
    celebration: StreakCelebration?,
    speaker: Speaker,
    onExit: () -> Unit,
) {
    val title = "Em đã ôn xong ${summary.total} câu!"
    Column(
        modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        // The celebration row is taller than the owl alone, so the gaps are a bit smaller then.
        verticalArrangement = Arrangement.spacedBy(
            if (celebration != null) 24.dp else 32.dp,
            Alignment.CenterVertically,
        ),
    ) {
        // The owl (HAPPY, or CHEER with the streak card) instead of the 🎉 emoji.
        SummaryOwl(mood, celebration, speaker)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            SpeakButton(title, speaker)
        }
        val colors = MaterialTheme.colorScheme
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            KidCountCard("Đúng ngay", summary.firstTry, colors.tertiaryContainer)
            KidCountCard("Đúng sau gợi ý", summary.afterHint, colors.primaryContainer)
            KidCountCard("Đã xem đáp án", summary.shownAnswer, colors.secondaryContainer)
            if (summary.notGraded > 0) KidCountCard("Chưa chấm", summary.notGraded, colors.surfaceVariant)
        }
        KidButton("Xong", onExit, icon = Icons.Filled.Home)
    }
}

// ---------- Previews ----------

private object PreviewReviewActions : ReviewActions {
    override fun onHeard(text: String) = Unit
    override fun onConfirmHeard() = Unit
    override fun onSpeakAgain() = Unit
    override fun onTyped(text: String) = Unit
    override fun onDontKnow() = Unit
    override fun onRetryGrade() = Unit
    override fun onSkip() = Unit
    override fun onNext() = Unit
    override fun onAskExplain() = Unit
}

private fun previewEntry(
    id: String,
    question: String,
    answer: String,
    quote: String,
    origin: ReviewOrigin = ReviewOrigin.GENERATED,
    similarOf: String? = null,
) = ReviewEntry(
    item = ReviewItem(
        id = id,
        lessonId = "l1",
        profileId = "p1",
        question = question,
        answer = answer,
        hint = "Em đọc lại đoạn đầu của bài nhé.",
        criteria = "",
        sourceQuote = quote,
        origin = origin,
        box = 1,
        dueDate = null,
        lastResultCorrect = null,
        createdOrder = 1,
        similarOf = similarOf,
    ),
    lessonTitle = "Bài 5: Em có xinh tươi không?",
    subject = Subject.TIENG_VIET,
    lessonText = "",
)

private val PREVIEW_ENTRIES = listOf(
    previewEntry(
        "i1",
        "Vì sao voi con muốn mình giống bạn hươu?",
        "Vì voi con thấy hươu có đôi sừng đẹp.",
        "Voi con thấy hươu có đôi sừng rất đẹp.",
    ),
    previewEntry("i2", "Cuối bài, voi con hiểu ra điều gì?", "Voi con hiểu mình đẹp nhất khi là chính mình.", ""),
)

private val PREVIEW_STATE = ReviewUiState(
    profile = KidProfile("p1", "Bé lớp 2", 2),
    sessionId = "s1",
    step = ReviewStep.Ask("i1", hint = null, message = null),
    entries = PREVIEW_ENTRIES,
    index = 0,
)

@Composable
private fun PreviewReview(state: ReviewUiState, voice: VoiceUi = VoiceUi(available = true)) {
    HomeworkBuddyTheme {
        ReviewContent(
            state = state,
            actions = PreviewReviewActions,
            onExit = {},
            speaker = SilentSpeaker,
            voice = PreviewVoiceInput(voice),
        )
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun LoadingPreview() = PreviewReview(ReviewUiState())

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun NothingDuePreview() = PreviewReview(ReviewUiState(step = ReviewStep.NothingDue))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AskPreview() = PreviewReview(PREVIEW_STATE)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AskSecondTryPreview() = PreviewReview(
    PREVIEW_STATE.copy(
        step = ReviewStep.Ask(
            "i1",
            hint = "Em đọc lại đoạn đầu của bài nhé.",
            message = "Gần đúng rồi! Em nghĩ thêm nhé.",
        ),
    ),
    voice = VoiceUi(available = true, message = "Mình chưa nghe thấy em nói. Em bấm micro rồi nói lại nhé."),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AskTypingOnlyPreview() = PreviewReview(PREVIEW_STATE, voice = VoiceUi(available = false))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ListeningPreview() = PreviewReview(
    PREVIEW_STATE,
    voice = VoiceUi(available = true, listening = true, partial = "vì voi con thấy hươu"),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun HeardPreview() = PreviewReview(
    PREVIEW_STATE.copy(step = ReviewStep.Heard("i1", "vì voi con thấy hươu có sừng đẹp")),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun GradingPreview() = PreviewReview(PREVIEW_STATE.copy(step = ReviewStep.Grading("i1")))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun GradeFailedPreview() =
    PreviewReview(PREVIEW_STATE.copy(step = ReviewStep.GradeFailed("i1", AppError.Network)))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FeedbackFirstTryPreview() = PreviewReview(
    PREVIEW_STATE.copy(step = ReviewStep.Feedback("i1", CardOutcome.FIRST_TRY, "Em nhớ bài rất tốt!")),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FeedbackAfterHintPreview() = PreviewReview(
    PREVIEW_STATE.copy(step = ReviewStep.Feedback("i1", CardOutcome.AFTER_HINT, "Gợi ý đã giúp em rồi đó.")),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FeedbackShownAnswerPreview() = PreviewReview(
    PREVIEW_STATE.copy(step = ReviewStep.Feedback("i1", CardOutcome.SHOWN_ANSWER, "")),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FeedbackNotGradedPreview() = PreviewReview(
    PREVIEW_STATE.copy(
        step = ReviewStep.Feedback("i2", CardOutcome.NOT_GRADED, NOT_GRADED_TEXT),
        index = 1,
    ),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun FeedbackExplainSentPreview() = PreviewReview(
    PREVIEW_STATE.copy(
        step = ReviewStep.Feedback("i1", CardOutcome.SHOWN_ANSWER, "", explainRequested = true),
    ),
)

/** A SIMILAR card: "📕 Em gấp sách lại rồi làm nhé!" above the question. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AskSimilarPreview() = PreviewReview(
    PREVIEW_STATE.copy(
        entries = listOf(
            previewEntry(
                "s1",
                "Lan có 24 cái kẹo, Lan cho bạn 9 cái. Lan còn lại mấy cái kẹo?",
                "15 cái kẹo.",
                "",
                origin = ReviewOrigin.SIMILAR,
                similarOf = "i1",
            ),
        ),
        step = ReviewStep.Ask("s1", hint = null, message = null),
    ),
)

/** A bonus card that shows a variant: "⭐ Câu ôn thêm", then "📕 …", then the variant's question. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AskBonusVariantPreview() = PreviewReview(
    PREVIEW_STATE.copy(
        entries = listOf(
            previewEntry("b1", "Có 35 quả cam, bán đi 18 quả. Còn lại mấy quả cam?", "17 quả cam.", "").copy(
                variant = ReviewVariant(
                    id = "v1",
                    itemId = "b1",
                    position = 1,
                    question = "Có 42 quả táo, bán đi 17 quả. Còn lại mấy quả táo?",
                    answer = "25 quả táo.",
                    hint = "Em lấy 42 trừ 17 nhé.",
                    criteria = "",
                ),
                bonus = true,
            ),
        ),
        step = ReviewStep.Ask("b1", hint = null, message = null),
    ),
)

private val PREVIEW_SUMMARY = ReviewStep.Summary(
    ReviewSummary(total = 5, firstTry = 2, afterHint = 1, shownAnswer = 1, notGraded = 1),
)

/** Not the first finished session today: a HAPPY owl, no streak card. */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SummaryPreview() = PreviewReview(ReviewUiState(step = PREVIEW_SUMMARY))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SummaryCelebrationPreview() = PreviewReview(
    ReviewUiState(step = PREVIEW_SUMMARY, celebration = StreakCelebration(days = 1, milestone = false)),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SummaryMilestonePreview() = PreviewReview(
    ReviewUiState(step = PREVIEW_SUMMARY, celebration = StreakCelebration(days = 5, milestone = true)),
)
