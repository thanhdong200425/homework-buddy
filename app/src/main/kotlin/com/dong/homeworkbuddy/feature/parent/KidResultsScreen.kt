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
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
import com.dong.homeworkbuddy.feature.help.ReviewHelpInfo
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
private const val EXPLAIN_LABEL = "Câu ôn bài"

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
                    // An explanation is longer text: its card uses the whole row, so nothing is cut.
                    items(
                        results,
                        key = { it.request.id },
                        span = { if (it.isExplain()) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                    ) { ResultCard(it, speaker) }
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

/** A "Nhờ anh/chị giải thích" answer (review session), not a homework check result. */
private fun HelpRequestDetail.isExplain(): Boolean = request.reason == HelpReason.REVIEW_EXPLAIN

@Composable
private fun ResultCard(result: HelpRequestDetail, speaker: Speaker) {
    if (result.isExplain()) {
        ExplainCard(result, speaker)
        return
    }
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

/**
 * The parent's written explanation of a review card ("Nhờ anh/chị giải thích", server/CONTRACT.md §16).
 * The list has only requests with a note (HelpRequestDao.unseenResolved), so the note is never empty here.
 * [HelpRequestDetail.review] is null when the item is gone: then only the note shows.
 */
@Composable
private fun ExplainCard(result: HelpRequestDetail, speaker: Speaker) {
    val review = result.review
    val question = review?.question?.trim().orEmpty()
    val answer = review?.answer?.trim().orEmpty()
    val note = result.request.parentNote.trim()
    val title = if (question.isEmpty()) EXPLAIN_LABEL else "$EXPLAIN_LABEL: $question"
    val spoken = buildString {
        append(title).append(". ")
        if (answer.isNotEmpty()) append("Đáp án: ").append(answer).append(". ")
        append("Anh/chị giải thích: ").append(note)
    }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The emoji and 🔊 are in the top row, so the question below gets the whole width and is never cut.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("🙋", fontSize = 48.sp)
                Text(EXPLAIN_LABEL, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                SpeakButton(spoken, speaker)
            }
            if (question.isNotEmpty()) Text(question, style = MaterialTheme.typography.headlineSmall)
            if (answer.isNotEmpty()) Text("Đáp án: $answer", style = MaterialTheme.typography.titleLarge)
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "💬 Anh/chị giải thích:",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(note, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Start)
                }
            }
        }
    }
}

// ---------- Previews ----------

private val PREVIEW_AT: Instant = Instant.parse("2026-11-11T09:20:00Z")
private val PREVIEW_KID = KidProfile("p1", "Bé lớp 2", 2)

private fun previewRequest(id: String, questionId: String?, reason: HelpReason, note: String) = HelpRequest(
    id = id,
    profileId = PREVIEW_KID.id,
    sessionId = if (reason == HelpReason.REVIEW_EXPLAIN) null else "s1",
    questionId = questionId,
    reason = reason,
    status = HelpStatus.RESOLVED,
    createdAt = PREVIEW_AT,
    notifyResult = null,
    notifiedAt = null,
    resolvedAt = PREVIEW_AT.plusSeconds(3_600),
    parentNote = note,
    seenByKid = false,
    reviewItemId = if (reason == HelpReason.REVIEW_EXPLAIN) "i1" else null,
    reviewSessionId = if (reason == HelpReason.REVIEW_EXPLAIN) "rs1" else null,
)

private fun previewResult(id: String, question: CheckQuestion?, note: String) = HelpRequestDetail(
    request = previewRequest(id, question?.id, HelpReason.TOO_MANY_TRIES, note),
    profile = PREVIEW_KID,
    question = question,
    answerPhotos = listOf(File("/preview/a1.jpg")),
    fixPhoto = null,
    attempts = emptyList(),
    review = null,
)

private fun previewExplain(id: String, review: ReviewHelpInfo?, note: String) = HelpRequestDetail(
    request = previewRequest(id, null, HelpReason.REVIEW_EXPLAIN, note),
    profile = PREVIEW_KID,
    question = null,
    answerPhotos = emptyList(),
    fixPhoto = null,
    attempts = emptyList(),
    review = review,
)

private val PREVIEW_EXPLAIN = previewExplain(
    "h4",
    ReviewHelpInfo("Vì sao voi con muốn mình giống bạn hươu?", "Vì voi con thấy hươu có đôi sừng đẹp."),
    "Voi con thích đôi sừng của hươu nên muốn có sừng giống bạn. Cuối bài voi con hiểu mình đẹp nhất " +
        "khi là chính mình.",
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
                PREVIEW_EXPLAIN,
            ),
            onContinue = {},
        )
    }
}

/** Only explanations of review cards. The second one has no item any more (its lesson was deleted). */
@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidResultsExplainPreview() {
    HomeworkBuddyTheme {
        KidResultsScreen(
            results = listOf(PREVIEW_EXPLAIN, previewExplain("h5", null, "Em đọc lại đoạn 2 của bài nhé.")),
            onContinue = {},
        )
    }
}

@Preview(device = TABLET_PREVIEW, showBackground = true)
@Composable
private fun KidResultsLoadingPreview() {
    HomeworkBuddyTheme { KidResultsScreen(results = null, onContinue = {}) }
}
