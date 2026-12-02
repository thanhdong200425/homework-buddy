package com.dong.homeworkbuddy.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.core.common.AppError
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.moodFor
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.PhotoCapture
import com.dong.homeworkbuddy.feature.check.PhotoImage
import com.dong.homeworkbuddy.feature.check.friendlyError
import com.dong.homeworkbuddy.ui.CornerOwl
import com.dong.homeworkbuddy.ui.CornerOwlBox
import com.dong.homeworkbuddy.ui.KidMessageCard
import com.dong.homeworkbuddy.ui.KidTone
import com.dong.homeworkbuddy.ui.KidWaiting
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import java.io.File

private const val UNREADABLE_TEXT = "Ảnh chưa rõ, em chụp lại các trang nhé."
private const val SENT_TEXT = "Đã gửi cho anh/chị duyệt!"
private const val NOT_READ_TEXT = "Mình chưa đọc được, mình đã gửi ảnh cho anh/chị xem."

/**
 * "Thêm bài mới": the child takes photos of 1–4 book pages, Claude reads them, and the lesson goes to
 * the older sibling for approval. It only reads [state] and calls [actions]. AddLessonViewModel has the logic.
 * - System Back is handled by the caller (it asks "Dừng thêm bài?" and calls [AddLessonActions.onCancel]).
 * @param onExit "Về trang chính" after the lesson was sent.
 */
@Composable
fun AddLessonScreen(
    state: AddLessonUiState,
    actions: AddLessonActions,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speaker = rememberSpeaker()
    // Short errors (for example a photo that could not be saved) show in a snackbar.
    val snackbar = remember { SnackbarHostState() }
    val error = state.error
    LaunchedEffect(error) {
        if (error != null) {
            snackbar.showSnackbar(friendlyError(error), withDismissAction = true, duration = SnackbarDuration.Long)
            actions.onDismissError()
        }
    }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbar) },
        // The sky behind the child screens comes from AppNavigation.
        containerColor = Color.Transparent,
    ) { padding ->
        // The small owl (M4): next to the title on the camera step, in the top-start corner on the others.
        val mood = moodFor(state)
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (val step = state.step) {
                // One call site for both steps, so the camera stays open when a retake is needed.
                AddLessonStep.Capture, is AddLessonStep.Unreadable -> CaptureStep(
                    pages = state.pages,
                    unreadable = step is AddLessonStep.Unreadable,
                    busy = state.busy,
                    mood = mood,
                    actions = actions,
                    speaker = speaker,
                )

                AddLessonStep.Reading -> CornerOwlBox(mood) { KidWaiting("Mình đang đọc bài…") }

                is AddLessonStep.ReadFailed -> CornerOwlBox(mood) { ReadFailedStep(step.error, state.busy, actions) }

                is AddLessonStep.Sent -> CornerOwlBox(mood) { SentStep(step, speaker, onExit) }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun CaptureStep(
    pages: List<File>,
    unreadable: Boolean,
    busy: Boolean,
    mood: Mood,
    actions: AddLessonActions,
    speaker: Speaker,
) {
    val full = pages.size >= AddLessonLimits.MAX_PAGES
    Row(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        PhotoCapture(
            onPhoto = actions::onPage,
            enabled = !busy && !full,
            modifier = Modifier.weight(0.64f).fillMaxHeight().clip(MaterialTheme.shapes.large),
        )
        Column(
            modifier = Modifier.weight(0.36f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // The owl sits next to the title, far from the camera and its shutter.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    "Chụp các trang bài học trong sách",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                CornerOwl(mood)
            }
            if (unreadable) KidMessageCard(UNREADABLE_TEXT, KidTone.Warning, speaker)
            Text(
                "Trang ${pages.size}/${AddLessonLimits.MAX_PAGES}",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            val note = when {
                pages.isEmpty() -> "Chụp từng trang. Chụp xong bấm \"Xong\"."
                full -> "Đủ ${AddLessonLimits.MAX_PAGES} trang rồi. Em bấm \"Xong\" nhé."
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium)
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(pages, key = { _, file -> file.path }) { index, file ->
                    PageThumbnail(file, index, enabled = !busy, onRemove = { actions.onRemovePage(index) })
                }
            }
            KidButton(
                text = "Xong",
                onClick = actions::onPagesDone,
                enabled = !busy && pages.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PageThumbnail(file: File, index: Int, enabled: Boolean, onRemove: () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.medium)) {
        PhotoImage(
            file,
            maxEdgePx = 640,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            contentDescription = "Trang bài học ${index + 1}",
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
            Icon(Icons.Filled.Close, contentDescription = "Bỏ trang ${index + 1}", modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun ReadFailedStep(error: AppError, busy: Boolean, actions: AddLessonActions) {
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
            KidButton("Thử lại", actions::onRetry, Modifier.widthIn(min = 240.dp), enabled = !busy)
            KidButton(
                text = "Gửi cho anh/chị",
                onClick = actions::onSendWithoutReading,
                style = KidButtonStyle.Secondary,
                enabled = !busy,
                icon = Icons.AutoMirrored.Filled.Send,
            )
        }
    }
}

@Composable
private fun SentStep(step: AddLessonStep.Sent, speaker: Speaker, onExit: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
    ) {
        Text("📨", fontSize = 120.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(SENT_TEXT, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
            SpeakButton(SENT_TEXT, speaker)
        }
        if (step.extracted) {
            if (step.title.isNotBlank()) {
                Text(step.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            }
            if (step.itemCount > 0) {
                Text(
                    "Mình đã soạn ${step.itemCount} câu hỏi để em ôn.",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            KidMessageCard(NOT_READ_TEXT, KidTone.Neutral, speaker, Modifier.widthIn(max = 760.dp))
        }
        KidButton("Về trang chính", onExit, icon = Icons.Filled.Home)
    }
}

// ---------- Previews ----------

private object PreviewAddLessonActions : AddLessonActions {
    override fun onPage(file: File) = Unit
    override fun onRemovePage(index: Int) = Unit
    override fun onPagesDone() = Unit
    override fun onRetry() = Unit
    override fun onSendWithoutReading() = Unit
    override fun onCancel() = Unit
    override fun onDismissError() = Unit
}

private val PREVIEW_STATE = AddLessonUiState(
    profile = KidProfile("p1", "Bé lớp 2", 2),
    lessonId = "l1",
    pages = listOf(File("/preview/p1.jpg"), File("/preview/p2.jpg")),
)

@Composable
private fun PreviewAddLesson(state: AddLessonUiState) {
    HomeworkBuddyTheme { AddLessonScreen(state = state, actions = PreviewAddLessonActions, onExit = {}) }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun CaptureEmptyPreview() = PreviewAddLesson(PREVIEW_STATE.copy(pages = emptyList()))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun CapturePagesPreview() = PreviewAddLesson(PREVIEW_STATE)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun CaptureFullPreview() = PreviewAddLesson(
    PREVIEW_STATE.copy(pages = (1..4).map { File("/preview/p$it.jpg") }),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun UnreadablePreview() = PreviewAddLesson(
    PREVIEW_STATE.copy(step = AddLessonStep.Unreadable(attempts = 1), pages = emptyList()),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ReadingPreview() = PreviewAddLesson(PREVIEW_STATE.copy(step = AddLessonStep.Reading))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun ReadFailedPreview() =
    PreviewAddLesson(PREVIEW_STATE.copy(step = AddLessonStep.ReadFailed(AppError.Network)))

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SentPreview() = PreviewAddLesson(
    PREVIEW_STATE.copy(step = AddLessonStep.Sent("Bài 5: Em có xinh tươi không?", itemCount = 6, extracted = true)),
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun SentUnreadPreview() = PreviewAddLesson(
    PREVIEW_STATE.copy(step = AddLessonStep.Sent(title = "", itemCount = 0, extracted = false)),
)
