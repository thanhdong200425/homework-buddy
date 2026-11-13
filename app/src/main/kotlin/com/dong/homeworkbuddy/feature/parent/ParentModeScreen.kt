package com.dong.homeworkbuddy.feature.parent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.core.ai.AiCallKind
import com.dong.homeworkbuddy.core.ai.AiCallRecord
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.core.sync.SyncNotice
import com.dong.homeworkbuddy.feature.check.AttemptSource
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.PhotoImage
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.help.AttemptRecord
import com.dong.homeworkbuddy.feature.help.HelpRequest
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.feature.help.ParentStats
import com.dong.homeworkbuddy.feature.review.Lesson
import com.dong.homeworkbuddy.feature.review.LessonStatus
import com.dong.homeworkbuddy.feature.review.LessonSummary
import com.dong.homeworkbuddy.feature.review.ReviewItemDraft
import com.dong.homeworkbuddy.ui.NumberPad
import com.dong.homeworkbuddy.ui.NumberPadMode
import com.dong.homeworkbuddy.ui.SpeechStatusCard
import com.dong.homeworkbuddy.ui.subjectLabel
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant

/** The PIN is 4–6 digits (PinHasher checks the same rule). */
private const val PIN_MIN = 4
private const val PIN_MAX = 6

/** A short nickname fits on the profile card and in the Telegram message. */
private const val NICKNAME_MAX = 20

/** The server takes notes and regrade answers of at most 500 characters (server/src/shared/api.ts). */
private const val TEXT_MAX = 500

private val MATH_TYPES = setOf(QuestionType.ARITHMETIC, QuestionType.FILL_BLANK, QuestionType.COMPARE)

// The adult uses normal Material 3 text sizes. The kid sizes (24–30 sp) are too big for the AI log table.
private val AdultTypography = Typography()

/**
 * Parent mode (M2.3): PIN, open help requests, stats, profiles and the AI log.
 * It only reads [state] and calls [actions]. ParentViewModel has the logic.
 * - System Back: detail, lesson, profiles and log → [ParentActions.onBack]. Home and the PIN steps → [onClose].
 */
@Composable
fun ParentModeScreen(
    state: ParentUiState,
    actions: ParentActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!LocalInspectionMode.current) {
        BackHandler {
            when (state.step) {
                is ParentStep.HelpDetail, is ParentStep.LessonDetail, ParentStep.Profiles, ParentStep.AiLog ->
                    actions.onBack()

                else -> onClose()
            }
        }
    }
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme,
        shapes = MaterialTheme.shapes,
        typography = AdultTypography,
    ) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                if (state.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    // Keeps the same height, so the screen does not jump when busy changes.
                    Spacer(Modifier.height(4.dp))
                }
                state.message?.let { MessageBanner(it, onDismiss = actions::onDismissMessage) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    StepContent(state, actions, onClose)
                }
            }
        }
        state.wrongMathWarning?.let { warning -> WrongMathDialog(warning, actions) }
    }
}

/** Asks before a wrong calculation is marked right, so the child never sees ✅ for a wrong answer by mistake. */
@Composable
private fun WrongMathDialog(warning: WrongMathWarning, actions: ParentActions) {
    AlertDialog(
        onDismissRequest = actions::onCancelMarkCorrect,
        title = { Text("Phép tính này sai") },
        text = {
            Text(
                "Em viết: ${warning.shownAnswer}\nĐáp số đúng là ${warning.expected}.\n\n" +
                    "Anh/chị vẫn chấm Đúng? Em sẽ thấy ✅ cho câu này.",
            )
        },
        confirmButton = {
            TextButton(onClick = { actions.onConfirmMarkCorrect(warning.requestId) }) { Text("Vẫn chấm Đúng") }
        },
        dismissButton = { TextButton(onClick = actions::onCancelMarkCorrect) { Text("Hủy") } },
    )
}

@Composable
private fun StepContent(state: ParentUiState, actions: ParentActions, onClose: () -> Unit) {
    when (val step = state.step) {
        ParentStep.Loading -> Loading()

        ParentStep.SetPin -> SetPinStep(state.pinMessage, state.busy, actions, onClose)

        ParentStep.EnterPin -> EnterPinStep(state.pinMessage, state.busy, locked = null, actions, onClose)

        is ParentStep.Locked -> EnterPinStep(state.pinMessage, state.busy, locked = step.until, actions, onClose)

        ParentStep.Home -> HomeStep(state, actions, onClose)

        is ParentStep.HelpDetail -> {
            // The detail of the previous request can still be in the state for a moment.
            val detail = state.detail?.takeIf { it.request.id == step.requestId }
            if (detail == null) {
                Column(Modifier.fillMaxSize().padding(24.dp)) {
                    SubScreenHeader("Yêu cầu", onBack = actions::onBack)
                    Loading()
                }
            } else {
                HelpDetailStep(detail, state.busy, actions)
            }
        }

        ParentStep.Profiles -> ProfilesStep(state.profiles, state.busy, actions)

        ParentStep.AiLog -> AiLogStep(state.aiLog, actions)

        is ParentStep.LessonDetail -> {
            // Like HelpDetail: the editor of the previous lesson can still be in the state for a moment.
            val editor = state.lessonEditor?.takeIf { it.lesson.id == step.lessonId }
            if (editor == null) {
                Column(Modifier.fillMaxSize().padding(24.dp)) {
                    SubScreenHeader("Bài cần duyệt", onBack = actions::onBack)
                    Loading()
                }
            } else {
                LessonReviewScreen(editor, state.busy, actions)
            }
        }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun MessageBanner(text: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.Info, contentDescription = null)
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Đóng thông báo")
            }
        }
    }
}

@Composable
private fun SubScreenHeader(title: String, onBack: () -> Unit, extra: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        OutlinedButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Quay lại")
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        extra()
    }
}

// ---------- PIN ----------

@Composable
private fun SetPinStep(pinMessage: String?, busy: Boolean, actions: ParentActions, onClose: () -> Unit) {
    // Plain remember, not rememberSaveable: the PIN must not go into the saved state bundle.
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var onConfirm by remember { mutableStateOf(false) }
    val canSave = pin.length >= PIN_MIN && confirm.length >= PIN_MIN && !busy
    PinLayout(
        title = "Tạo mã PIN cho chế độ anh/chị",
        subtitle = "Mã có 4–6 số. Các em không được biết mã này.",
        fields = {
            PinField("Mã PIN", pin, active = !onConfirm, onSelect = { onConfirm = false })
            PinField("Nhập lại mã PIN", confirm, active = onConfirm, onSelect = { onConfirm = true })
        },
        pinMessage = pinMessage,
        padValue = if (onConfirm) confirm else pin,
        onPadChange = { value -> if (onConfirm) confirm = value else pin = value },
        padEnabled = !busy,
        buttons = {
            if (!onConfirm) {
                Button(onClick = { onConfirm = true }, enabled = pin.length >= PIN_MIN && !busy) { Text("Tiếp") }
            } else {
                Button(
                    onClick = {
                        actions.onSetPin(pin, confirm)
                        // When the two PINs differ, the parent starts again from the first field.
                        pin = ""
                        confirm = ""
                        onConfirm = false
                    },
                    enabled = canSave,
                ) { Text("Lưu mã PIN") }
            }
            TextButton(onClick = onClose) { Text("Đóng") }
        },
    )
}

/** EnterPin, and Locked when [locked] is not null. */
@Composable
private fun EnterPinStep(
    pinMessage: String?,
    busy: Boolean,
    locked: Instant?,
    actions: ParentActions,
    onClose: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    // While locked, the pad is off. It turns on by itself when the lock time is over.
    // Instant.now() is an absolute time, so the device zone does not matter here.
    val lockOver by produceState(initialValue = locked == null || !Instant.now().isBefore(locked), locked) {
        if (locked == null) {
            value = true
            return@produceState
        }
        value = !Instant.now().isBefore(locked)
        while (!value) {
            delay(1_000)
            value = !Instant.now().isBefore(locked)
        }
    }
    val enabled = !busy && lockOver
    PinLayout(
        title = "Nhập mã PIN",
        subtitle = if (locked != null && !lockOver) {
            "Sai quá nhiều lần. Thử lại sau ${formatTime(locked)}"
        } else {
            "Chế độ anh/chị chỉ dành cho người lớn."
        },
        subtitleIsWarning = locked != null && !lockOver,
        fields = { PinField("Mã PIN", pin, active = enabled, onSelect = {}) },
        pinMessage = pinMessage,
        padValue = pin,
        onPadChange = { pin = it },
        padEnabled = enabled,
        buttons = {
            Button(
                onClick = {
                    actions.onEnterPin(pin)
                    pin = ""
                },
                enabled = enabled && pin.length >= PIN_MIN,
            ) { Text("Mở") }
            TextButton(onClick = onClose) { Text("Đóng") }
        },
    )
}

@Composable
private fun PinLayout(
    title: String,
    subtitle: String,
    fields: @Composable () -> Unit,
    pinMessage: String?,
    padValue: String,
    onPadChange: (String) -> Unit,
    padEnabled: Boolean,
    buttons: @Composable () -> Unit,
    subtitleIsWarning: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalArrangement = Arrangement.spacedBy(64.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(
                subtitle,
                style = MaterialTheme.typography.titleMedium,
                color = if (subtitleIsWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            fields()
            if (pinMessage != null) {
                Text(pinMessage, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
        }
        NumberPad(value = padValue, onValueChange = onPadChange, enabled = padEnabled, maxLength = PIN_MAX)
    }
}

/** Shows dots, never the digits. Tap it to type into this field. */
@Composable
private fun PinField(label: String, value: String, active: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onSelect,
        shape = MaterialTheme.shapes.small,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(if (active) 3.dp else 1.dp, if (active) colors.primary else colors.outline),
        modifier = Modifier.width(360.dp),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .clearAndSetSemantics { contentDescription = "$label, đã nhập ${value.length} số" },
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Text(
                if (value.isEmpty()) "–" else List(value.length) { "●" }.joinToString(" "),
                fontSize = 32.sp,
                letterSpacing = 4.sp,
            )
        }
    }
}

// ---------- Home ----------

@Composable
private fun HomeStep(state: ParentUiState, actions: ParentActions, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Chế độ anh/chị",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            OutlinedButton(onClick = actions::onOpenProfiles) {
                Icon(Icons.Filled.Group, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Hồ sơ các em")
            }
            OutlinedButton(onClick = actions::onOpenAiLog) {
                Icon(Icons.Filled.History, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Nhật ký AI")
            }
            Button(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Đóng")
            }
        }
        state.notices.forEach { notice ->
            NoticeBanner(notice, enabled = !state.busy, onDismiss = { actions.onDismissNotice(notice.id) })
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // One list for both sections, so they scroll together.
            LazyColumn(Modifier.weight(1.6f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "requests-title") {
                    Text("Cần xem (${state.openRequests.size})", style = MaterialTheme.typography.titleLarge)
                }
                if (state.openRequests.isEmpty()) {
                    item(key = "requests-empty") { EmptyLine("Không có câu nào cần xem.") }
                } else {
                    items(state.openRequests, key = { "request-${it.id}" }) { request ->
                        RequestRow(request, enabled = !state.busy, onOpen = { actions.onOpenHelp(request.id) })
                    }
                }
                item(key = "lessons-title") {
                    Text(
                        "Bài cần duyệt (${state.pendingLessons.size})",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                if (state.pendingLessons.isEmpty()) {
                    item(key = "lessons-empty") { EmptyLine("Không có bài nào cần duyệt.") }
                } else {
                    items(state.pendingLessons, key = { "lesson-${it.id}" }) { lesson ->
                        LessonRow(lesson, enabled = !state.busy, onOpen = { actions.onOpenLesson(lesson.id) })
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                StatsCard(state.stats, Modifier.fillMaxWidth())
                SpeechStatusCard(Modifier.fillMaxWidth())
            }
        }
    }
}

/** v2: a note about sync, for example "Bài này đã được xử lý trên web". It stays until "Đã xem". */
@Composable
private fun NoticeBanner(notice: SyncNotice, enabled: Boolean, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.Info, contentDescription = null)
            Text(notice.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(formatTimeDate(notice.at), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss, enabled = enabled) { Text("Đã xem") }
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** One lesson that waits for approval. */
@Composable
private fun LessonRow(lesson: LessonSummary, enabled: Boolean, onOpen: () -> Unit) {
    val title = when {
        !lesson.extracted -> "(chưa đọc được)"
        lesson.title.isBlank() -> "(chưa có tên bài)"
        else -> lesson.title
    }
    val detail = if (lesson.extracted) {
        "${subjectLabel(lesson.subject)} · ${lesson.itemCount} câu hỏi"
    } else {
        "AI chưa đọc được ảnh"
    }
    Card(
        onClick = onOpen,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${lesson.nickname} · $title",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(formatTimeDate(lesson.submittedAt), style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
private fun RequestRow(request: HelpRequestSummary, enabled: Boolean, onOpen: () -> Unit) {
    val what = when {
        request.label == null -> "Cả trang bài"
        request.subject == null -> request.label
        else -> "${request.label} · ${request.subject}"
    }
    Card(
        onClick = onOpen,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${request.nickname} · $what", style = MaterialTheme.typography.titleMedium)
                Text(
                    reasonText(request.reason),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(formatTimeDate(request.createdAt), style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
private fun StatsCard(stats: ParentStats?, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Thống kê", style = MaterialTheme.typography.titleLarge)
            if (stats == null) {
                Text("Đang tải…", style = MaterialTheme.typography.bodyLarge)
                return@Column
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Chi phí AI tháng này (ước tính)", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(formatUsd(stats.costThisMonthMicroUsd), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        formatVnd(stats.costThisMonthMicroUsd),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                Text(
                    "Tính theo giá trong app, ${groupThousands(VND_PER_USD)}đ = 1 USD. " +
                        "Số chính xác ở Usage trên Claude Console.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
            StatLine("Số lần gọi AI tháng này", stats.aiCallsThisMonth.toString())
            StatLine(
                "App đọc sai",
                "${stats.readFixedByKid30d} / ${stats.confirmedQuestions30d} câu (30 ngày)",
            )
            Text(
                "Số câu em phải sửa chữ app đọc, trên số câu em đã xác nhận.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

// ---------- Help detail ----------

private data class DetailPhoto(val label: String, val file: File)

@Composable
private fun HelpDetailStep(detail: HelpRequestDetail, busy: Boolean, actions: ParentActions) {
    val question = detail.question
    val title = buildString {
        append(detail.profile.nickname)
        append(" · ")
        append(question?.label ?: "Cả trang bài")
    }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        SubScreenHeader(title, onBack = actions::onBack)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            DetailPhotos(detail, Modifier.weight(1.15f).fillMaxHeight())
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                DetailInfo(detail)
                if (question != null) {
                    QuestionDecision(detail.request.id, question, busy, actions)
                } else {
                    PageDecision(detail.request, busy, actions)
                }
            }
        }
    }
}

/** Answer pages and the newest retake photo. Pinch or double tap to zoom. */
@Composable
private fun DetailPhotos(detail: HelpRequestDetail, modifier: Modifier = Modifier) {
    val photos = remember(detail.answerPhotos, detail.fixPhoto) {
        detail.answerPhotos.mapIndexed { index, file -> DetailPhoto("Trang ${index + 1}", file) } +
            listOfNotNull(detail.fixPhoto?.let { DetailPhoto("Ảnh em chụp lại", it) })
    }
    // The retake photo shows only this question, so it is the best first view.
    var selected by rememberSaveable(detail.request.id) {
        mutableIntStateOf(if (detail.fixPhoto != null) photos.lastIndex else 0)
    }
    val current = photos.getOrNull(selected) ?: photos.firstOrNull()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (photos.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Không có ảnh.", style = MaterialTheme.typography.bodyLarge)
            }
            return@Column
        }
        if (photos.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                photos.forEachIndexed { index, photo ->
                    FilterChip(
                        selected = photo == current,
                        onClick = { selected = index },
                        label = { Text(photo.label) },
                    )
                }
            }
        }
        if (current != null) {
            ZoomablePhoto(current.file, Modifier.weight(1f).fillMaxWidth())
            Text(
                "Dùng 2 ngón tay hoặc chạm 2 lần để phóng to.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// The same zoom as the check flow (CheckFlowScreen.ZoomablePhoto is private there).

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
        val fromCenter = centroid - Offset(size.width / 2f, size.height / 2f)
        val zoomed = fromCenter - (fromCenter - offset) * (newScale / scale)
        offset = clamp(zoomed + panChange, newScale)
        scale = newScale
    }
    Box(
        modifier
            .clip(MaterialTheme.shapes.medium)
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

@Composable
private fun DetailInfo(detail: HelpRequestDetail) {
    val question = detail.question
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            InfoLine("Em", "${detail.profile.nickname} · Lớp ${detail.profile.grade}")
            InfoLine("Lý do", reasonText(detail.request.reason))
            InfoLine("Gửi lúc", formatTimeDate(detail.request.createdAt))
            if (question != null) {
                InfoLine("Câu", "${question.label} (${typeText(question.type)})")
                if (question.taskText.isNotBlank()) InfoLine("Đề bài", question.taskText)
                InfoLine("App đọc được", question.readAnswer.ifBlank { "(không có chữ)" })
                InfoLine("Em xác nhận", question.confirmedAnswer ?: "(em chưa xác nhận)")
                if (question.readFixedByKid) {
                    Text(
                        "Em đã sửa chữ app đọc trước khi xác nhận.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (question.helpLevel > 0) InfoLine("Gợi ý em đã xem", "${question.helpLevel} / 3")
            }
            HorizontalDivider()
            Text("Các lần thử", style = MaterialTheme.typography.titleMedium)
            if (detail.attempts.isEmpty()) {
                Text(
                    "Chưa có lần thử nào.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                detail.attempts.forEach { AttemptLine(it) }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun AttemptLine(attempt: AttemptRecord) {
    val mark = when (attempt.correct) {
        true -> "✅"
        false -> "❌"
        null -> "–"
    }
    val source = when (attempt.source) {
        AttemptSource.PHOTO -> "Ảnh"
        AttemptSource.KEYPAD -> "Bàn phím số"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(mark, fontSize = 18.sp)
        Text(
            attempt.answer.ifBlank {
                "(trống)"
            },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$source · ${formatTimeDate(attempt.at)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun QuestionDecision(requestId: String, question: CheckQuestion, busy: Boolean, actions: ParentActions) {
    var note by rememberSaveable(requestId) { mutableStateOf("") }
    var editing by rememberSaveable(requestId) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Anh/chị chấm", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(
                    onClick = { actions.onMarkCorrect(requestId) },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.tertiary,
                        contentColor = colors.onTertiary,
                    ),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Đúng")
                }
                Text("Câu trả lời của em đúng.", style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(TEXT_MAX) },
                label = { Text("Ghi chú cho em (khi bấm Sai)") },
                supportingText = { Text("Em sẽ đọc ghi chú này. Không bắt buộc.") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { actions.onMarkWrong(requestId, note.trim()) },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                ),
            ) {
                Icon(Icons.Filled.Close, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Sai")
            }
            HorizontalDivider()
            if (!editing) {
                OutlinedButton(onClick = { editing = true }, enabled = !busy) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Sửa chữ rồi chấm lại")
                }
                Text(
                    "Khi app đọc sai chữ của em: anh/chị gõ lại đúng chữ em viết, app chấm lại.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            } else {
                RegradeEditor(requestId, question, busy, actions, onCancel = { editing = false })
            }
        }
    }
}

@Composable
private fun RegradeEditor(
    requestId: String,
    question: CheckQuestion,
    busy: Boolean,
    actions: ParentActions,
    onCancel: () -> Unit,
) {
    val math = question.confirmedMath ?: question.math
    val isMath = question.type in MATH_TYPES && math.blank != MathBlank.NONE
    var answer by rememberSaveable(requestId) {
        mutableStateOf(if (isMath) math.blankValue() else question.confirmedAnswer ?: question.readAnswer)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sửa chữ rồi chấm lại", style = MaterialTheme.typography.titleMedium)
        if (isMath) {
            Text("Bấm số em viết vào chỗ trống:", style = MaterialTheme.typography.bodyMedium)
            MathPreview(math, question.type, answer)
            NumberPad(
                value = answer,
                onValueChange = { answer = it },
                mode = if (math.blank == MathBlank.OP) NumberPadMode.COMPARE else NumberPadMode.DIGITS,
                enabled = !busy,
            )
        } else {
            OutlinedTextField(
                value = answer,
                onValueChange = { answer = it.take(TEXT_MAX) },
                label = { Text("Chữ em viết thật") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { actions.onRegrade(requestId, answer.trim()) }, enabled = !busy && answer.isNotBlank()) {
                Text("Chấm lại")
            }
            TextButton(onClick = onCancel) { Text("Hủy") }
        }
    }
}

/** "27 + 18 = [45]": the math item with [blankValue] in a box. */
@Composable
private fun MathPreview(item: MathItem, type: QuestionType, blankValue: String) {
    val parts = buildList {
        add(item.left to (item.blank == MathBlank.LEFT))
        add(item.op to (item.blank == MathBlank.OP))
        add(item.right to (item.blank == MathBlank.RIGHT))
        if (type != QuestionType.COMPARE) {
            add("=" to false)
            add(item.result to (item.blank == MathBlank.RESULT))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { (text, isBlank) ->
            if (isBlank) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.secondary),
                ) {
                    Text(
                        blankValue.ifEmpty { "?" },
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 64.dp).padding(horizontal = 12.dp),
                    )
                }
            } else {
                Text(text.ifBlank { "?" }, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun MathItem.blankValue(): String = when (blank) {
    MathBlank.LEFT -> left
    MathBlank.OP -> op
    MathBlank.RIGHT -> right
    MathBlank.RESULT -> result
    MathBlank.NONE -> ""
}

/** A request without a question: the photo could not be read, or the question was deleted. */
@Composable
private fun PageDecision(request: HelpRequest, busy: Boolean, actions: ParentActions) {
    var note by rememberSaveable(request.id) { mutableStateOf("") }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (request.questionId == null) {
                    "Yêu cầu cho cả trang, không có câu cụ thể."
                } else {
                    "Câu này không còn trong máy. Anh/chị xem ảnh rồi bấm Đã xem."
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(TEXT_MAX) },
                label = { Text("Ghi chú cho em (không bắt buộc)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { actions.onResolvePage(request.id, note.trim()) }, enabled = !busy) {
                Icon(Icons.Filled.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Đã xem")
            }
        }
    }
}

// ---------- Profiles ----------

@Composable
private fun ProfilesStep(profiles: List<KidProfile>, busy: Boolean, actions: ParentActions) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        SubScreenHeader("Hồ sơ các em", onBack = actions::onBack)
        Text(
            "Dùng biệt danh, không dùng tên thật: tin nhắn Telegram có biệt danh này.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        if (profiles.isEmpty()) {
            Text("Chưa có hồ sơ nào.", style = MaterialTheme.typography.bodyLarge)
        } else {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                profiles.forEach { profile -> ProfileRow(profile, busy, onSave = actions::onSaveProfile) }
            }
        }
    }
}

@Composable
private fun ProfileRow(profile: KidProfile, busy: Boolean, onSave: (KidProfile) -> Unit) {
    // Keyed on the saved profile: after "Lưu" the new values come back from the ViewModel.
    var nickname by rememberSaveable(profile) { mutableStateOf(profile.nickname) }
    var grade by rememberSaveable(profile) { mutableIntStateOf(profile.grade) }
    val clean = nickname.trim()
    val changed = clean != profile.nickname || grade != profile.grade
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.take(NICKNAME_MAX) },
                label = { Text("Biệt danh") },
                singleLine = true,
                isError = clean.isEmpty(),
                supportingText = { Text("${nickname.length} / $NICKNAME_MAX") },
                modifier = Modifier.weight(1f),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Lớp", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow {
                    (1..5).forEach { value ->
                        SegmentedButton(
                            selected = grade == value,
                            onClick = { grade = value },
                            shape = SegmentedButtonDefaults.itemShape(index = value - 1, count = 5),
                        ) { Text("$value") }
                    }
                }
            }
            Button(
                onClick = { onSave(profile.copy(nickname = clean, grade = grade)) },
                enabled = !busy && changed && clean.isNotEmpty(),
            ) { Text("Lưu") }
        }
    }
}

// ---------- AI log ----------

private data class LogColumn(val title: String, val weight: Float, val alignEnd: Boolean = false)

private val LOG_COLUMNS = listOf(
    LogColumn("Thời gian", 1.3f),
    LogColumn("Loại", 1.2f),
    LogColumn("Kết quả", 1.8f),
    LogColumn("Token vào", 0.9f, alignEnd = true),
    LogColumn("Token ra", 0.9f, alignEnd = true),
    LogColumn("Chi phí", 0.9f, alignEnd = true),
)

@Composable
private fun AiLogStep(records: List<AiCallRecord>, actions: ParentActions) {
    val newestFirst = remember(records) { records.sortedByDescending { it.at } }
    val total = remember(records) { records.sumOf { it.costMicroUsd } }
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        SubScreenHeader("Nhật ký AI", onBack = actions::onBack)
        if (newestFirst.isEmpty()) {
            Text("Chưa có lần gọi AI nào.", style = MaterialTheme.typography.bodyLarge)
            return@Column
        }
        Text(
            "${newestFirst.size} lần gọi gần nhất, mới nhất ở trên. Tổng chi phí các lần này: " +
                "${formatUsdPrecise(total)} (ước tính).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            LOG_COLUMNS.forEach { column ->
                Text(
                    column.title,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = if (column.alignEnd) TextAlign.End else TextAlign.Start,
                    modifier = Modifier.weight(column.weight),
                )
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(newestFirst.size) { index ->
                AiLogRow(newestFirst[index])
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun AiLogRow(record: AiCallRecord) {
    val body = MaterialTheme.typography.bodyMedium
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(formatLogTime(record.at), style = body, modifier = Modifier.weight(LOG_COLUMNS[0].weight))
        Text(kindText(record.kind), style = body, modifier = Modifier.weight(LOG_COLUMNS[1].weight))
        Column(Modifier.weight(LOG_COLUMNS[2].weight)) {
            if (record.ok) {
                Text("OK", style = body, color = MaterialTheme.colorScheme.tertiary)
            } else {
                Text(record.errorKind ?: "Lỗi", style = body, color = MaterialTheme.colorScheme.error)
                record.errorDetail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        LogNumber(groupThousands(record.inputTokens), LOG_COLUMNS[3].weight)
        LogNumber(groupThousands(record.outputTokens), LOG_COLUMNS[4].weight)
        LogNumber(formatUsdPrecise(record.costMicroUsd), LOG_COLUMNS[5].weight)
    }
}

@Composable
private fun RowScope.LogNumber(text: String, weight: Float) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.End,
        modifier = Modifier.weight(weight),
    )
}

// ---------- Previews ----------

private object PreviewParentActions : ParentActions {
    override fun onSetPin(pin: String, confirm: String) = Unit
    override fun onEnterPin(pin: String) = Unit
    override fun onOpenHelp(requestId: String) = Unit
    override fun onMarkCorrect(requestId: String) = Unit
    override fun onConfirmMarkCorrect(requestId: String) = Unit
    override fun onCancelMarkCorrect() = Unit
    override fun onMarkWrong(requestId: String, note: String) = Unit
    override fun onRegrade(requestId: String, answer: String) = Unit
    override fun onResolvePage(requestId: String, note: String) = Unit
    override fun onOpenProfiles() = Unit
    override fun onSaveProfile(profile: KidProfile) = Unit
    override fun onOpenAiLog() = Unit
    override fun onBack() = Unit
    override fun onDismissMessage() = Unit
    override fun onDismissNotice(noticeId: String) = Unit
    override fun onOpenLesson(lessonId: String) = Unit
    override fun onApproveLesson(lessonId: String, title: String, subject: Subject, items: List<ReviewItemDraft>) = Unit
    override fun onRejectLesson(lessonId: String) = Unit
    override fun onRereadLesson(lessonId: String) = Unit
}

private val PREVIEW_AT: Instant = Instant.parse("2026-11-11T09:20:00Z")
private val PREVIEW_KID = KidProfile("p1", "Bé lớp 2", 2)

private val PREVIEW_QUESTION = CheckQuestion(
    id = "q1",
    sessionId = "s1",
    index = 0,
    label = "Bài 1a",
    type = QuestionType.ARITHMETIC,
    taskText = "Tính: 27 + 18",
    passageText = "",
    readAnswer = "27 + 18 = 35",
    math = MathItem("27", "+", "18", "35", MathBlank.RESULT),
    unsure = emptyList(),
    confirmedAnswer = "27 + 18 = 35",
    confirmedMath = MathItem("27", "+", "18", "35", MathBlank.RESULT),
    readFixedByKid = false,
    status = QuestionStatus.NEEDS_HELP,
    outcome = null,
    helpLevel = 3,
    hints = emptyList(),
    messageForKid = "",
    wrongAttempts = 3,
)

private fun previewRequest(id: String, questionId: String?, reason: HelpReason) = HelpRequest(
    id = id,
    profileId = PREVIEW_KID.id,
    sessionId = "s1",
    questionId = questionId,
    reason = reason,
    status = HelpStatus.OPEN,
    createdAt = PREVIEW_AT,
    notifyResult = null,
    notifiedAt = null,
    resolvedAt = null,
    parentNote = "",
    seenByKid = false,
    reviewItemId = null,
    reviewSessionId = null,
)

private val PREVIEW_DETAIL = HelpRequestDetail(
    request = previewRequest("h1", "q1", HelpReason.TOO_MANY_TRIES),
    profile = PREVIEW_KID,
    question = PREVIEW_QUESTION,
    answerPhotos = listOf(File("/preview/a1.jpg"), File("/preview/a2.jpg")),
    fixPhoto = File("/preview/fix.jpg"),
    attempts = listOf(
        AttemptRecord("27 + 18 = 35", AttemptSource.PHOTO, correct = false, at = PREVIEW_AT),
        AttemptRecord("44", AttemptSource.KEYPAD, correct = false, at = PREVIEW_AT.plusSeconds(60)),
        AttemptRecord("46", AttemptSource.KEYPAD, correct = false, at = PREVIEW_AT.plusSeconds(120)),
    ),
    review = null,
)

private val PREVIEW_STATE = ParentUiState(
    step = ParentStep.Home,
    openRequests = listOf(
        HelpRequestSummary("h1", "Bé lớp 2", HelpReason.TOO_MANY_TRIES, "Bài 1a", "Toán", PREVIEW_AT),
        HelpRequestSummary("h2", "Bé lớp 4", HelpReason.CANNOT_GRADE, "Câu 3", "Tiếng Việt", PREVIEW_AT),
        HelpRequestSummary("h3", "Bé lớp 4", HelpReason.UNREADABLE, null, null, PREVIEW_AT),
    ),
    stats = ParentStats(
        costThisMonthMicroUsd = 120_000,
        aiCallsThisMonth = 42,
        confirmedQuestions30d = 57,
        readFixedByKid30d = 4,
    ),
    profiles = listOf(PREVIEW_KID, KidProfile("p2", "Bé lớp 4", 4)),
    pendingLessons = listOf(
        LessonSummary(
            id = "l1",
            profileId = "p1",
            nickname = "Bé lớp 2",
            title = "Bài 5: Em có xinh tươi không?",
            subject = Subject.TIENG_VIET,
            itemCount = 6,
            extracted = true,
            submittedAt = PREVIEW_AT,
        ),
        LessonSummary("l2", "p2", "Bé lớp 4", "", Subject.KHAC, 0, extracted = false, submittedAt = PREVIEW_AT),
    ),
    aiLog = listOf(
        AiCallRecord(AiCallKind.READ, "claude-haiku-5-5", 3_812, 905, 834, true, null, null, PREVIEW_AT, 6_200, null),
        AiCallRecord(
            AiCallKind.GRADE, "claude-haiku-5-5", 1_204, 0, 0, false, "RateLimited", "HTTP 429",
            PREVIEW_AT.plusSeconds(30), 900, null,
        ),
        AiCallRecord(
            AiCallKind.READ_SINGLE, "claude-haiku-5-5", 2_011, 310, 356, true, null, null,
            PREVIEW_AT.plusSeconds(90), 3_100, null,
        ),
    ),
)

@Composable
private fun PreviewParent(state: ParentUiState) {
    HomeworkBuddyTheme { ParentModeScreen(state = state, actions = PreviewParentActions, onClose = {}) }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SetPinPreview() = PreviewParent(ParentUiState(step = ParentStep.SetPin))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun EnterPinPreview() =
    PreviewParent(ParentUiState(step = ParentStep.EnterPin, pinMessage = "Sai mã PIN, còn 3 lần thử."))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun LockedPreview() =
    PreviewParent(ParentUiState(step = ParentStep.Locked(until = Instant.parse("2099-01-01T03:15:00Z"))))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun HomePreview() = PreviewParent(PREVIEW_STATE)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun HomeEmptyPreview() =
    PreviewParent(PREVIEW_STATE.copy(openRequests = emptyList(), pendingLessons = emptyList(), stats = null))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun HelpDetailPreview() = PreviewParent(
    PREVIEW_STATE.copy(
        step = ParentStep.HelpDetail("h1"),
        detail = PREVIEW_DETAIL,
        message = "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé.",
    ),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun HelpDetailPagePreview() = PreviewParent(
    PREVIEW_STATE.copy(
        step = ParentStep.HelpDetail("h3"),
        detail = PREVIEW_DETAIL.copy(
            request = previewRequest("h3", null, HelpReason.UNREADABLE),
            question = null,
            fixPhoto = null,
            attempts = emptyList(),
        ),
    ),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ProfilesPreview() = PreviewParent(PREVIEW_STATE.copy(step = ParentStep.Profiles))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun AiLogPreview() = PreviewParent(PREVIEW_STATE.copy(step = ParentStep.AiLog))

private val PREVIEW_LESSON = Lesson(
    id = "l1",
    profileId = "p1",
    subject = Subject.TIENG_VIET,
    title = "Bài 5: Em có xinh tươi không?",
    sourceText = "Voi con thấy hươu có đôi sừng rất đẹp. Voi con muốn mình cũng có sừng như hươu…",
    status = LessonStatus.PENDING_REVIEW,
    extracted = true,
    createdAt = PREVIEW_AT,
    submittedAt = PREVIEW_AT,
    reviewedAt = null,
    notifyResult = null,
    notifiedAt = null,
    pages = listOf(File("/preview/l1.jpg"), File("/preview/l2.jpg")),
)

private val PREVIEW_EDITOR = LessonEditor(
    lesson = PREVIEW_LESSON,
    profile = PREVIEW_KID,
    items = listOf(
        ReviewItemDraft(
            question = "Vì sao voi con muốn mình giống bạn hươu?",
            answer = "Vì voi con thấy hươu có đôi sừng đẹp.",
            hint = "Em đọc lại câu đầu của bài.",
            criteria = "Nói được ý: hươu có sừng đẹp.",
            sourceQuote = "Voi con thấy hươu có đôi sừng rất đẹp.",
            origin = ReviewOrigin.GENERATED,
        ),
        ReviewItemDraft(
            question = "Cuối bài, voi con hiểu ra điều gì?",
            answer = "Voi con đẹp nhất khi là chính mình.",
            hint = "",
            criteria = "",
            sourceQuote = "",
            origin = ReviewOrigin.BOOK,
        ),
    ),
    version = 1,
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun LessonDetailPreview() = PreviewParent(
    PREVIEW_STATE.copy(step = ParentStep.LessonDetail("l1"), lessonEditor = PREVIEW_EDITOR),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun LessonDetailUnreadPreview() = PreviewParent(
    PREVIEW_STATE.copy(
        step = ParentStep.LessonDetail("l1"),
        lessonEditor = PREVIEW_EDITOR.copy(
            lesson = PREVIEW_LESSON.copy(title = "", sourceText = "", subject = Subject.KHAC, extracted = false),
            items = emptyList(),
        ),
        message = "Bài cần ít nhất 1 câu hỏi có đáp án.",
    ),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun LessonDetailBusyPreview() = PreviewParent(
    PREVIEW_STATE.copy(step = ParentStep.LessonDetail("l1"), lessonEditor = PREVIEW_EDITOR, busy = true),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun LessonDetailLoadingPreview() = PreviewParent(PREVIEW_STATE.copy(step = ParentStep.LessonDetail("l1")))
