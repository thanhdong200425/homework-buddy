package com.dong.homeworkbuddy.feature.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dong.homeworkbuddy.core.ai.MathBlank
import com.dong.homeworkbuddy.core.ai.MathItem
import com.dong.homeworkbuddy.core.ai.QuestionType
import com.dong.homeworkbuddy.feature.check.CheckQuestion
import com.dong.homeworkbuddy.feature.check.HelpReason
import com.dong.homeworkbuddy.feature.check.KidProfile
import com.dong.homeworkbuddy.feature.check.QuestionStatus
import com.dong.homeworkbuddy.feature.help.HelpRequest
import com.dong.homeworkbuddy.feature.help.HelpRequestDetail
import com.dong.homeworkbuddy.feature.help.HelpStatus
import com.dong.homeworkbuddy.ui.SpeakButton
import com.dong.homeworkbuddy.ui.Speaker
import com.dong.homeworkbuddy.ui.rememberSpeaker
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidSize
import com.dong.homeworkbuddy.ui.theme.TABLET_PREVIEW
import java.io.File
import java.time.Instant

private const val TITLE = "Anh/chị đã xem bài của em"

/**
 * "Anh/chị đã xem": the answers the older sibling gave since the child's last visit.
 * Shown after the child picks a profile, before the AI notice.
 * @param results null while loading.
 * @param onContinue the caller marks the results as seen, then shows the AI notice.
 */
@Composable
fun KidResultsScreen(results: List<HelpRequestDetail>?, onContinue: () -> Unit, modifier: Modifier = Modifier) {
    val speaker = rememberSpeaker()
    Column(
        modifier = modifier.fillMaxSize().padding(KidSize.ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Text("👀", fontSize = 64.sp)
            Text(
                TITLE,
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            SpeakButton(TITLE, speaker)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (results == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(96.dp), strokeWidth = 8.dp)
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 400.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    items(results, key = { it.request.id }) { ResultCard(it, speaker) }
                }
            }
        }
        KidButton(
            text = "Tiếp tục",
            onClick = onContinue,
            enabled = results != null,
            modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(min = 360.dp),
        )
    }
}

private data class ResultLook(val emoji: String?, val verdict: String, val container: Color)

@Composable
private fun resultLook(question: CheckQuestion?): ResultLook {
    val colors = MaterialTheme.colorScheme
    return when (question?.status) {
        QuestionStatus.CORRECT -> ResultLook("✅", "Đúng rồi!", colors.tertiaryContainer)

        // Amber, not red: red feels like a punishment to a child (same as the check flow).
        QuestionStatus.INCORRECT -> ResultLook("❌", "Chưa đúng", colors.secondaryContainer)

        else -> ResultLook(null, "Anh/chị đã xem", colors.surfaceContainerLowest)
    }
}

@Composable
private fun ResultCard(result: HelpRequestDetail, speaker: Speaker) {
    val question = result.question
    val look = resultLook(question)
    val label = question?.label ?: "Trang bài của em"
    val written = question?.let { it.confirmedAnswer ?: it.readAnswer }.orEmpty()
    val note = result.request.parentNote.trim()
    val spoken = buildString {
        append(label)
        append(". ")
        append(look.verdict)
        if (note.isNotEmpty()) append(" Anh/chị nhắn: ").append(note)
    }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = look.container),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(look.verdict, style = MaterialTheme.typography.titleLarge)
                }
                if (look.emoji != null) Text(look.emoji, fontSize = 56.sp)
                SpeakButton(spoken, speaker)
            }
            if (written.isNotBlank()) {
                Text(
                    "Em đã viết: $written",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (note.isNotEmpty()) {
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "💬 Anh/chị nhắn",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(note, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Start)
                    }
                }
            }
        }
    }
}

// ---------- Previews ----------

private val PREVIEW_AT: Instant = Instant.parse("2026-11-11T09:20:00Z")
private val PREVIEW_KID = KidProfile("p1", "Bé lớp 2", 2)

private fun previewResult(id: String, question: CheckQuestion?, note: String) = HelpRequestDetail(
    request = HelpRequest(
        id = id,
        profileId = PREVIEW_KID.id,
        sessionId = "s1",
        questionId = question?.id,
        reason = HelpReason.TOO_MANY_TRIES,
        status = HelpStatus.RESOLVED,
        createdAt = PREVIEW_AT,
        notifyResult = null,
        notifiedAt = null,
        resolvedAt = PREVIEW_AT.plusSeconds(3_600),
        parentNote = note,
        seenByKid = false,
    ),
    profile = PREVIEW_KID,
    question = question,
    answerPhotos = listOf(File("/preview/a1.jpg")),
    fixPhoto = null,
    attempts = emptyList(),
)

private fun previewQuestion(id: String, label: String, answer: String, status: QuestionStatus) = CheckQuestion(
    id = id,
    sessionId = "s1",
    index = 0,
    label = label,
    type = QuestionType.ARITHMETIC,
    taskText = "",
    passageText = "",
    readAnswer = answer,
    math = MathItem("", "", "", "", MathBlank.NONE),
    unsure = emptyList(),
    confirmedAnswer = answer,
    confirmedMath = null,
    readFixedByKid = false,
    status = status,
    outcome = null,
    helpLevel = 0,
    hints = emptyList(),
    messageForKid = "",
    wrongAttempts = 0,
)

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidResultsPreview() {
    HomeworkBuddyTheme {
        KidResultsScreen(
            results = listOf(
                previewResult("h1", previewQuestion("q1", "Bài 1a", "27 + 18 = 45", QuestionStatus.CORRECT), ""),
                previewResult(
                    "h2",
                    previewQuestion("q2", "Bài 2", "Vì rùa chăm chỉ.", QuestionStatus.INCORRECT),
                    "Em đọc lại đoạn 2 nhé, thỏ đã làm gì?",
                ),
                previewResult("h3", null, "Ảnh hơi mờ, lần sau em chụp gần hơn nhé."),
            ),
            onContinue = {},
        )
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidResultsLoadingPreview() {
    HomeworkBuddyTheme { KidResultsScreen(results = null, onContinue = {}) }
}
