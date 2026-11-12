package com.dong.homeworkbuddy.feature.debug

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.dong.homeworkbuddy.AppContainer
import com.dong.homeworkbuddy.BuildConfig
import com.dong.homeworkbuddy.core.ai.ImagePreparer
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.common.AppResult
import com.dong.homeworkbuddy.feature.character.Mood
import com.dong.homeworkbuddy.feature.character.OwlCharacter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Debug check: one photo → upload to our server → `/api/device/ai/read` → the result and the AI log.
 * The tablet never calls Claude itself; the server does. [serverUrl] is shown, the token never.
 */
data class AiTestUiState(
    val serverUrl: String,
    val hasDeviceToken: Boolean,
    val busy: Boolean = false,
    val output: String = "",
)

class AiTestViewModel(private val container: AppContainer) : ViewModel() {
    private val _uiState = MutableStateFlow(
        AiTestUiState(serverUrl = BuildConfig.SERVER_URL, hasDeviceToken = BuildConfig.DEVICE_TOKEN.isNotBlank()),
    )
    val uiState: StateFlow<AiTestUiState> = _uiState.asStateFlow()

    private val pretty = Json { prettyPrint = true }

    fun onImagePicked(context: Context, uri: Uri) {
        launchTask { readAndReport(withContext(Dispatchers.IO) { copyToCache(context, uri) }) }
    }

    /** Draws a printed math line into a JPEG, so the server path can be tested without any real photo. */
    fun onSampleImage(context: Context) {
        launchTask { readAndReport(withContext(Dispatchers.IO) { drawSample(context) }) }
    }

    private suspend fun readAndReport(file: File): String {
        val start = SystemClock.elapsedRealtime()
        fun step(name: String) = Log.i(TAG, "$name after ${SystemClock.elapsedRealtime() - start} ms")
        val image = try {
            withContext(Dispatchers.Default) { ImagePreparer.prepare(file) }
        } finally {
            // The JPEG is in memory now. The file name is new each time, so delete the file.
            withContext(Dispatchers.IO) { file.delete() }
        }
        step("image prepared ${image.width}x${image.height}, ${image.jpeg.size} bytes")
        val ai = withContext(Dispatchers.Default) { container.homeworkAi }
        step("client ready")
        val result = ai.read(taskImages = emptyList(), answerImages = listOf(image), grade = 2)
        step("read finished: ${result::class.simpleName}")
        val log = container.database.aiCallLogDao().latest(1).firstOrNull()
        return buildString {
            appendLine("Ảnh gửi đi: ${image.width}×${image.height}, ${image.jpeg.size / 1024} KB")
            if (log != null) {
                appendLine("Tokens: in ${log.inputTokens}, out ${log.outputTokens}")
                appendLine("Chi phí: ${log.costMicroUsd} micro-USD, ${log.durationMs} ms")
            }
            appendLine()
            when (result) {
                is AppResult.Ok -> append(pretty.encodeToString(ReadResult.serializer(), result.value))
                is AppResult.Error -> append("Lỗi: ${result.error}")
            }
        }
    }

    private fun drawSample(context: Context): File {
        val bitmap = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 96f
        }
        canvas.drawText("Bài 1. Tính:", 100f, 300f, paint)
        canvas.drawText("27 + 18 = 35", 100f, 500f, paint)
        val file = newTestFile(context)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return file
    }

    private companion object {
        const val TAG = "AiTest"
    }

    private fun launchTask(block: suspend () -> String) {
        _uiState.update { it.copy(busy = true, output = "") }
        viewModelScope.launch {
            val text = try {
                block()
            } catch (e: Exception) {
                // Only for this debug screen: show what broke (for example a photo that cannot be decoded).
                "Exception: ${e.javaClass.name}: ${e.message}"
            }
            _uiState.update { it.copy(busy = false, output = text) }
        }
    }

    /**
     * A new file name for each test. The name is the photo id on the server, and photo_uploads
     * remembers ids that are uploaded. So a fixed name would send the old photo to the AI.
     */
    private fun newTestFile(context: Context): File = File(context.cacheDir, "ai-test-${UUID.randomUUID()}.jpg")

    private fun copyToCache(context: Context, uri: Uri): File {
        val file = newTestFile(context)
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot open the picked image" }
            file.outputStream().use { input.copyTo(it) }
        }
        return file
    }
}

@Composable
fun AiTestScreen(viewModel: AiTestViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.onImagePicked(context, uri)
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Kiểm tra kỹ thuật", style = MaterialTheme.typography.headlineMedium)
        Text("Server: ${state.serverUrl.ifBlank { "CHƯA CÓ" }}")
        Text("Device token: ${if (state.hasDeviceToken) "có" else "CHƯA CÓ"}")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !state.busy, onClick = { viewModel.onSampleImage(context) }) {
                Text("Đọc ảnh mẫu (chữ in)")
            }
            Button(
                enabled = !state.busy,
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            ) { Text("Chọn ảnh và đọc qua server") }
            OutlinedButton(onClick = onBack) { Text("Quay lại") }
        }
        if (state.busy) CircularProgressIndicator()
        Text(state.output, fontFamily = FontFamily.Monospace)
        OwlSection()
    }
}

/** M4 check: the owl at the menu size and the corner size, with a button for each mood. */
@Composable
private fun OwlSection() {
    var mood by rememberSaveable { mutableStateOf(Mood.IDLE) }
    Text("Bạn cú", style = MaterialTheme.typography.headlineSmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        OwlCharacter(mood, Modifier.size(320.dp))
        OwlCharacter(mood, Modifier.size(100.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Mood.entries.forEach { item ->
            FilterChip(selected = item == mood, onClick = { mood = item }, label = { Text(item.name) })
        }
    }
}
