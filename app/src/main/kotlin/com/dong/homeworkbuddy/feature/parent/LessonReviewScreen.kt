package com.dong.homeworkbuddy.feature.parent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.core.ai.ReviewOrigin
import com.dong.homeworkbuddy.core.ai.Subject
import com.dong.homeworkbuddy.feature.review.Lesson
import com.dong.homeworkbuddy.feature.review.ReviewItemDraft
import com.dong.homeworkbuddy.ui.ZoomablePhoto
import com.dong.homeworkbuddy.ui.subjectLabel
import java.io.File

/** One question in the editor. [key] keeps each text field with its own question when one is deleted. */
private data class EditItem(val key: Int, val draft: ReviewItemDraft)

private const val FIELDS_PER_ITEM = 7

// Saves the edits in the saved state, so a screen rotation does not lose them.
private val EditItemsSaver = listSaver<SnapshotStateList<EditItem>, String>(
    save = { items ->
        items.flatMap { (id, d) ->
            listOf(id.toString(), d.question, d.answer, d.hint, d.criteria, d.sourceQuote, d.origin.name)
        }
    },
    restore = { flat ->
        flat.chunked(FIELDS_PER_ITEM).map { f ->
            EditItem(f[0].toInt(), ReviewItemDraft(f[1], f[2], f[3], f[4], f[5], ReviewOrigin.valueOf(f[6])))
        }.toMutableStateList()
    },
)

/**
 * M3: the parent checks one lesson that a child sent: page photos on the left, the editor on the right.
 * - The edits stay in this screen's state, keyed by lesson id + [LessonEditor.version]. After "Đọc lại"
 *   the version grows, so the new items from Claude replace the local edits.
 * - "Duyệt" sends the full list. ParentViewModel drops items with a blank question or answer.
 * - The parent's messages (for example "Bài cần ít nhất 1 câu hỏi có đáp án.") show in ParentModeScreen's banner.
 */
@Composable
fun LessonReviewScreen(editor: LessonEditor, busy: Boolean, actions: ParentActions, modifier: Modifier = Modifier) {
    val lesson = editor.lesson
    val editKey = "${lesson.id}:${editor.version}"
    var title by rememberSaveable(editKey) { mutableStateOf(lesson.title) }
    var subject by rememberSaveable(editKey) { mutableStateOf(lesson.subject) }
    val items = rememberSaveable(editKey, saver = EditItemsSaver) {
        editor.items.mapIndexed { index, draft -> EditItem(index, draft) }.toMutableStateList()
    }
    var confirmReject by remember { mutableStateOf(false) }
    // True from the "Đọc lại bằng AI" tap until the AI call ends, to show the spinner on that button.
    var rereading by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (!busy) rereading = false
    }

    Column(modifier.fillMaxSize().padding(24.dp)) {
        Header("${editor.profile.nickname} · Bài cần duyệt", onBack = actions::onBack)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LessonPages(lesson, Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.weight(1.2f).fillMaxHeight()) {
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    LessonInfo(editor)
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Tên bài") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SubjectPicker(subject, enabled = !busy, onPick = { subject = it })
                    LessonText(lesson)
                    Text("Câu hỏi (${items.size})", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Câu thiếu câu hỏi hoặc đáp án sẽ bị bỏ khi duyệt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    items.forEachIndexed { index, item ->
                        key(item.key) {
                            ItemEditor(
                                number = index + 1,
                                item = item.draft,
                                enabled = !busy,
                                // Find the item by its key: the index can change before the next frame.
                                onChange = { changed ->
                                    val at = items.indexOfFirst { other -> other.key == item.key }
                                    if (at >= 0) items[at] = item.copy(draft = changed)
                                },
                                onDelete = { items.removeAll { other -> other.key == item.key } },
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val next = (items.maxOfOrNull { other -> other.key } ?: -1) + 1
                            items.add(EditItem(next, ReviewItemDraft("", "", "", "", "", ReviewOrigin.PARENT)))
                        },
                        enabled = !busy,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Thêm câu")
                    }
                }
                ActionBar(
                    busy = busy,
                    rereading = rereading,
                    onApprove = {
                        actions.onApproveLesson(lesson.id, title.trim(), subject, items.map { it.draft.trimmed() })
                    },
                    onReject = { confirmReject = true },
                    onReread = {
                        rereading = true
                        actions.onRereadLesson(lesson.id)
                    },
                )
            }
        }
    }

    if (confirmReject) {
        AlertDialog(
            onDismissRequest = { confirmReject = false },
            title = { Text("Không dùng bài này?") },
            text = { Text("Các câu hỏi của bài này sẽ không có trong buổi ôn. Ảnh vẫn ở trên tablet.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReject = false
                        actions.onRejectLesson(lesson.id)
                    },
                ) { Text("Không dùng") }
            },
            dismissButton = { TextButton(onClick = { confirmReject = false }) { Text("Hủy") } },
        )
    }
}

private fun ReviewItemDraft.trimmed() = copy(question = question.trim(), answer = answer.trim(), hint = hint.trim())

@Composable
private fun Header(title: String, onBack: () -> Unit) {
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
    }
}

/** The page photos. With more than one page, the parent picks the page with chips. */
@Composable
private fun LessonPages(lesson: Lesson, modifier: Modifier = Modifier) {
    val pages: List<File> = lesson.pages
    var selected by rememberSaveable(lesson.id) { mutableIntStateOf(0) }
    val current = pages.getOrNull(selected) ?: pages.firstOrNull()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Không có ảnh.", style = MaterialTheme.typography.bodyLarge)
            }
            return@Column
        }
        if (pages.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pages.forEachIndexed { index, file ->
                    FilterChip(
                        selected = file == current,
                        onClick = { selected = index },
                        label = { Text("Trang ${index + 1}") },
                    )
                }
            }
        }
        ZoomablePhoto(
            current,
            contentDescription = "Trang bài học ${pages.indexOf(current) + 1}",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        Text(
            "Dùng 2 ngón tay hoặc chạm 2 lần để phóng to.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LessonInfo(editor: LessonEditor) {
    val lesson = editor.lesson
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val sent = lesson.submittedAt?.let { " · gửi lúc ${formatTimeDate(it)}" }.orEmpty()
        Text(
            "${editor.profile.nickname} · Lớp ${editor.profile.grade}$sent",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (!lesson.extracted) {
            Text(
                "AI chưa đọc được các trang này. Anh/chị bấm \"Đọc lại bằng AI\" hoặc tự thêm câu hỏi.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SubjectPicker(subject: Subject, enabled: Boolean, onPick: (Subject) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Môn học", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Subject.entries.forEach { value ->
                FilterChip(
                    selected = value == subject,
                    onClick = { onPick(value) },
                    enabled = enabled,
                    label = { Text(subjectLabel(value)) },
                )
            }
        }
    }
}

/** The text Claude copied from the pages. Hidden at first: it can be long. */
@Composable
private fun LessonText(lesson: Lesson) {
    var open by rememberSaveable(lesson.id) { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Nội dung bài (AI chép lại)",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (open) "Ẩn nội dung bài" else "Xem nội dung bài",
            )
        }
        if (open) {
            Text(
                lesson.sourceText.ifBlank { "(Chưa có nội dung)" },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
        }
    }
}

private fun originText(origin: ReviewOrigin): String = when (origin) {
    ReviewOrigin.BOOK -> "Câu trong sách"

    ReviewOrigin.GENERATED -> "AI soạn"

    ReviewOrigin.PARENT -> "Anh/chị thêm"

    // Made on the web only, so a tablet draft never has it. Here so every origin has a text.
    ReviewOrigin.SIMILAR -> "Câu tương tự"
}

@Composable
private fun ItemEditor(
    number: Int,
    item: ReviewItemDraft,
    enabled: Boolean,
    onChange: (ReviewItemDraft) -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Câu $number", style = MaterialTheme.typography.titleMedium)
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        originText(item.origin),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete, enabled = enabled) {
                    Icon(Icons.Filled.Delete, contentDescription = "Xóa câu $number")
                }
            }
            OutlinedTextField(
                value = item.question,
                onValueChange = { onChange(item.copy(question = it)) },
                label = { Text("Câu hỏi") },
                isError = item.question.isBlank(),
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = item.answer,
                onValueChange = { onChange(item.copy(answer = it)) },
                label = { Text("Đáp án") },
                isError = item.answer.isBlank(),
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = item.hint,
                onValueChange = { onChange(item.copy(hint = it)) },
                label = { Text("Gợi ý (không nói ra đáp án)") },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            if (item.criteria.isNotBlank()) {
                Text(
                    "Tiêu chí chấm: ${item.criteria}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.sourceQuote.isNotBlank()) {
                Text(
                    "Trích trong bài: «${item.sourceQuote}»",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ActionBar(
    busy: Boolean,
    rereading: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onReread: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(onClick = onApprove, enabled = !busy) {
            Icon(Icons.Filled.Check, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Duyệt")
        }
        OutlinedButton(onClick = onReject, enabled = !busy) { Text("Không dùng bài này") }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = onReread, enabled = !busy) {
            if (busy && rereading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("AI đang đọc lại…")
            } else {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Đọc lại bằng AI")
            }
        }
    }
}
