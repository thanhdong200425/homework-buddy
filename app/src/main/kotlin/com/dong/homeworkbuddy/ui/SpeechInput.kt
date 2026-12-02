package com.dong.homeworkbuddy.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

private const val TAG = "SpeechInput"

/** The default language for the child's answers. English cards use [ENGLISH_TAG] (CONTRACT.md §19). */
const val VIETNAMESE_TAG = "vi-VN"
const val ENGLISH_TAG = "en-US"

/** How long the on-device check may take. A service that never answers counts as "no model". */
private const val CHECK_TIMEOUT_MS = 3_000L

/** After "Dừng", the recognizer should send the result quickly. If it does not, we give up. */
private const val STOP_TIMEOUT_MS = 5_000L

// Error codes from API 31. Written as numbers, so the code does not use newer constants on old Android.
private const val ERROR_TOO_MANY_REQUESTS = 10
private const val ERROR_SERVER_DISCONNECTED = 11
private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
private const val ERROR_LANGUAGE_UNAVAILABLE = 13

/** Shown when the child (or the parent) said no to the microphone. */
const val MIC_DENIED_TEXT = "Em chưa cho mình dùng micro, nên em gõ câu trả lời nhé."

/** How the tablet turns the child's voice into text. The child never sees which one is used. */
enum class SpeechMode {
    /** The Vietnamese model is on the tablet. No network needed. */
    ON_DEVICE,

    /** The normal recognizer (online, Google). Needs the network. */
    ONLINE,

    /** No recognizer: the child types the answer. */
    NONE,
}

/** The Vietnamese on-device model. Only Android 13+ (API 33) can tell. */
enum class OnDeviceModel {
    /** No on-device recognizer, no Vietnamese support, or Android 12 and older (cannot check). */
    UNAVAILABLE,

    /** Ready to use. */
    INSTALLED,

    /** The download is scheduled or running. */
    PENDING,

    /** Supported, but not downloaded yet: the parent can start the download. */
    DOWNLOADABLE,
}

data class SpeechSupport(val mode: SpeechMode, val onlineAvailable: Boolean, val onDeviceModel: OnDeviceModel)

sealed interface SpeechEvent {
    /** The microphone is open. */
    data object Ready : SpeechEvent

    /** The text so far, while the child speaks. */
    data class Partial(val text: String) : SpeechEvent

    /** The last event of a successful [SpeechInput.listen]. The text can be blank. */
    data class Final(val text: String) : SpeechEvent

    /** The last event of a failed [SpeechInput.listen]. */
    data class Failed(val error: SpeechError) : SpeechEvent
}

enum class SpeechError { NO_SPEECH, NETWORK, BUSY, NO_PERMISSION, LANGUAGE, OTHER }

/** Friendly text for the child. It never says which recognizer runs. */
fun speechErrorText(error: SpeechError): String = when (error) {
    SpeechError.NO_SPEECH -> "Mình chưa nghe thấy em nói. Em bấm micro rồi nói lại nhé."
    SpeechError.NETWORK -> "Mạng đang có vấn đề nên mình chưa nghe được. Em thử lại hoặc gõ câu trả lời nhé."
    SpeechError.BUSY -> "Micro đang bận. Em chờ một chút rồi bấm lại nhé."
    SpeechError.NO_PERMISSION -> MIC_DENIED_TEXT
    SpeechError.LANGUAGE, SpeechError.OTHER -> "Mình chưa nghe được. Em thử lại hoặc gõ câu trả lời nhé."
}

/** Updates after the parent taps "download the Vietnamese model". */
sealed interface ModelDownload {
    data class Progress(val percent: Int) : ModelDownload

    data object Done : ModelDownload

    /** The service will download it later (for example on Wi-Fi). */
    data object Scheduled : ModelDownload

    /** Android 13 has no progress updates: the request was sent, nothing more is known. */
    data object Requested : ModelDownload

    data class Failed(val code: Int) : ModelDownload
}

/**
 * Android SpeechRecognizer for [language] ("vi-VN" by default, "en-US" for English cards), as the user chose:
 * 1. The on-device recognizer when the tablet has the model of that language (checked on Android 13+).
 * 2. Otherwise the normal recognizer (online, Google).
 * 3. Otherwise none: the child types.
 * - Android 12 (API 31–32) has an on-device recognizer, but it cannot tell which languages it has.
 *   So there we use the online one.
 * - SpeechRecognizer must be used on the main thread. Every call here switches to it.
 * - One recognizer per [listen]. It is destroyed when the flow ends or is cancelled.
 */
class SpeechInput(context: Context, private val language: String = VIETNAMESE_TAG) {
    private val context = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(this.context)

    /** The recognizer of the running [listen], so [stop] can reach it. */
    private var active: SpeechRecognizer? = null

    /** Kept alive while a model download runs, so the request is not cancelled. */
    private var downloader: SpeechRecognizer? = null

    suspend fun checkSupport(): SpeechSupport = withContext(Dispatchers.Main.immediate) {
        val online = SpeechRecognizer.isRecognitionAvailable(context)
        val model = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkOnDeviceModel()
        } else {
            OnDeviceModel.UNAVAILABLE
        }
        val mode = when {
            model == OnDeviceModel.INSTALLED -> SpeechMode.ON_DEVICE
            online -> SpeechMode.ONLINE
            else -> SpeechMode.NONE
        }
        SpeechSupport(mode, online, model)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun checkOnDeviceModel(): OnDeviceModel {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return OnDeviceModel.UNAVAILABLE
        val recognizer = create(SpeechMode.ON_DEVICE) ?: return OnDeviceModel.UNAVAILABLE
        try {
            val support = withTimeoutOrNull(CHECK_TIMEOUT_MS) {
                suspendCancellableCoroutine<RecognitionSupport?> { cont ->
                    // A failed connection only goes to the recognition listener, not to the support callback.
                    recognizer.setRecognitionListener(
                        object : BaseListener() {
                            override fun onError(error: Int) {
                                Log.w(TAG, "On-device check: connection error $error")
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                    try {
                        recognizer.checkRecognitionSupport(
                            recognizerIntent(SpeechMode.ON_DEVICE),
                            mainExecutor,
                            object : RecognitionSupportCallback {
                                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                                    if (cont.isActive) cont.resume(recognitionSupport)
                                }

                                override fun onError(error: Int) {
                                    Log.w(TAG, "On-device check: error $error")
                                    if (cont.isActive) cont.resume(null)
                                }
                            },
                        )
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "On-device check failed", e)
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
            return when {
                support == null -> OnDeviceModel.UNAVAILABLE
                support.installedOnDeviceLanguages.any(::matchesLanguage) -> OnDeviceModel.INSTALLED
                support.pendingOnDeviceLanguages.any(::matchesLanguage) -> OnDeviceModel.PENDING
                support.supportedOnDeviceLanguages.any(::matchesLanguage) -> OnDeviceModel.DOWNLOADABLE
                else -> OnDeviceModel.UNAVAILABLE
            }
        } finally {
            recognizer.destroy()
        }
    }

    /**
     * Listens once. Events: [SpeechEvent.Ready], [SpeechEvent.Partial] (many), then one
     * [SpeechEvent.Final] or [SpeechEvent.Failed], and the flow ends.
     * Cancel the collection to stop without a result.
     */
    fun listen(mode: SpeechMode): Flow<SpeechEvent> = callbackFlow {
        val recognizer = create(mode)
        if (recognizer == null) {
            trySend(SpeechEvent.Failed(SpeechError.OTHER))
            close()
            return@callbackFlow
        }
        active = recognizer
        recognizer.setRecognitionListener(
            object : BaseListener() {
                override fun onReadyForSpeech(params: Bundle?) {
                    trySend(SpeechEvent.Ready)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    firstText(partialResults)?.let { trySend(SpeechEvent.Partial(it)) }
                }

                override fun onResults(results: Bundle?) {
                    trySend(SpeechEvent.Final(firstText(results).orEmpty()))
                    close()
                }

                override fun onError(error: Int) {
                    // Only the code: the child's words are never logged.
                    Log.w(TAG, "Recognition error $error (mode $mode)")
                    trySend(SpeechEvent.Failed(speechError(error)))
                    close()
                }
            },
        )
        try {
            recognizer.startListening(recognizerIntent(mode))
        } catch (e: RuntimeException) {
            Log.w(TAG, "startListening failed", e)
            trySend(SpeechEvent.Failed(SpeechError.OTHER))
            close()
        }
        awaitClose {
            if (active === recognizer) active = null
            // destroy() also cancels a recognition that still runs.
            recognizer.destroy()
        }
    }.flowOn(Dispatchers.Main.immediate)

    /** "Dừng": the recognizer turns the speech so far into the final text. */
    @MainThread
    fun stop() {
        active?.stopListening()
    }

    /**
     * Parent mode: asks the on-device service to download the model of [language] (Android 13+).
     * The service may show its own dialog first. [onUpdate] runs on the main thread.
     */
    @MainThread
    fun downloadModel(onUpdate: (ModelDownload) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onUpdate(ModelDownload.Failed(SpeechRecognizer.ERROR_CLIENT))
            return
        }
        downloader?.destroy()
        val recognizer = create(SpeechMode.ON_DEVICE)
        downloader = recognizer
        if (recognizer == null) {
            onUpdate(ModelDownload.Failed(SpeechRecognizer.ERROR_CLIENT))
            return
        }
        recognizer.setRecognitionListener(
            object : BaseListener() {
                override fun onError(error: Int) {
                    onUpdate(ModelDownload.Failed(error))
                }
            },
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                triggerWithListener(recognizer, onUpdate)
            } else {
                recognizer.triggerModelDownload(recognizerIntent(SpeechMode.ON_DEVICE))
                onUpdate(ModelDownload.Requested)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "triggerModelDownload failed", e)
            onUpdate(ModelDownload.Failed(SpeechRecognizer.ERROR_CLIENT))
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun triggerWithListener(recognizer: SpeechRecognizer, onUpdate: (ModelDownload) -> Unit) {
        recognizer.triggerModelDownload(
            recognizerIntent(SpeechMode.ON_DEVICE),
            mainExecutor,
            object : ModelDownloadListener {
                override fun onProgress(completedPercent: Int) = onUpdate(ModelDownload.Progress(completedPercent))

                override fun onSuccess() = onUpdate(ModelDownload.Done)

                override fun onScheduled() = onUpdate(ModelDownload.Scheduled)

                override fun onError(error: Int) = onUpdate(ModelDownload.Failed(error))
            },
        )
    }

    /** Destroys the download recognizer. A running [listen] ends when its collection is cancelled. */
    @MainThread
    fun release() {
        downloader?.destroy()
        downloader = null
    }

    private fun create(mode: SpeechMode): SpeechRecognizer? = try {
        when (mode) {
            SpeechMode.ON_DEVICE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                null
            }

            SpeechMode.ONLINE -> SpeechRecognizer.createSpeechRecognizer(context)

            SpeechMode.NONE -> null
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "Cannot create a recognizer (mode $mode)", e)
        null
    }

    private fun recognizerIntent(mode: SpeechMode): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (mode == SpeechMode.ON_DEVICE) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    /** Same language code ("vi", "en"). The region can differ: "en-GB" counts for "en-US". */
    private fun matchesLanguage(tag: String): Boolean =
        Locale.forLanguageTag(tag).language == Locale.forLanguageTag(language).language
}

private fun firstText(bundle: Bundle?): String? =
    bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

private fun speechError(code: Int): SpeechError = when (code) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechError.NO_SPEECH

    SpeechRecognizer.ERROR_NETWORK,
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
    SpeechRecognizer.ERROR_SERVER,
    ERROR_SERVER_DISCONNECTED,
    -> SpeechError.NETWORK

    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, ERROR_TOO_MANY_REQUESTS -> SpeechError.BUSY

    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.NO_PERMISSION

    ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> SpeechError.LANGUAGE

    else -> SpeechError.OTHER
}

/** A listener that does nothing. Subclasses override only what they need. */
private open class BaseListener : RecognitionListener {
    override fun onReadyForSpeech(params: Bundle?) = Unit

    override fun onBeginningOfSpeech() = Unit

    override fun onRmsChanged(rmsdB: Float) = Unit

    override fun onBufferReceived(buffer: ByteArray?) = Unit

    override fun onEndOfSpeech() = Unit

    override fun onError(error: Int) = Unit

    override fun onResults(results: Bundle?) = Unit

    override fun onPartialResults(partialResults: Bundle?) = Unit

    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}

// ---------- Compose: voice input for the review screen ----------

/** What the review screen shows about voice input. Plain data, so previews can build it. */
data class VoiceUi(
    /** The mic works. False while checking, with no recognizer, or without the mic permission. */
    val available: Boolean = false,
    /** The mode check still runs: show the mic button, but disabled. */
    val checking: Boolean = false,
    val listening: Boolean = false,
    /** The live text while the child speaks. */
    val partial: String = "",
    /** A short friendly line (an error or the permission note). Null when none. */
    val message: String? = null,
)

/** Voice input for one screen. Use it on the main thread only. */
@Stable
interface VoiceInput {
    val ui: VoiceUi

    /** The mic tap. The first time it asks for the RECORD_AUDIO permission, then it listens. */
    fun start()

    /** "Dừng": the recognizer finishes with the speech it heard so far. */
    fun stop()

    /** Stops without a result. */
    fun cancel()

    fun dismissMessage()
}

/** For previews: shows [ui] and does nothing. */
class PreviewVoiceInput(override val ui: VoiceUi) : VoiceInput {
    override fun start() = Unit
    override fun stop() = Unit
    override fun cancel() = Unit
    override fun dismissMessage() = Unit
}

/**
 * Voice input for this screen. [onFinal] gets the confirmed-to-be-heard text (not blank).
 * - Checks the mode once when the screen opens. The child never sees which mode is used.
 * - Listening stops when the app goes to the background, and the recognizer is destroyed with the screen.
 * - [language]: "vi-VN" or "en-US" (English cards, §19). A new language makes a new controller. The old one
 *   is released (its listening is cancelled) by the DisposableEffect below, and the mode is checked again.
 */
@Composable
fun rememberVoiceInput(language: String = VIETNAMESE_TAG, onFinal: (String) -> Unit): VoiceInput {
    if (LocalInspectionMode.current) return remember { PreviewVoiceInput(VoiceUi(available = true)) }
    val context = LocalContext.current
    val currentOnFinal by rememberUpdatedState(onFinal)
    val scope = rememberCoroutineScope()
    val controller = remember(language) {
        VoiceController(
            speech = SpeechInput(context, language),
            scope = scope,
            onFinal = { currentOnFinal(it) },
            hasPermission = { hasMicPermission(context) },
            languageName = languageName(language),
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        controller.onPermissionResult(ok)
    }
    SideEffect { controller.requestPermission = { launcher.launch(Manifest.permission.RECORD_AUDIO) } }
    LaunchedEffect(controller) { controller.checkSupport() }
    // The parent may turn the permission on in Settings and come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.refreshPermission() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.cancel() }
    DisposableEffect(controller) { onDispose { controller.release() } }
    return controller
}

/** "tiếng Anh" for English, else "tiếng Việt". Used in the "cannot hear" text. */
private fun languageName(language: String): String =
    if (Locale.forLanguageTag(language).language == "en") "tiếng Anh" else "tiếng Việt"

private fun hasMicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** All state is Compose state, so the screen updates by itself. Runs on the main thread. */
private class VoiceController(
    private val speech: SpeechInput,
    private val scope: CoroutineScope,
    private val onFinal: (String) -> Unit,
    private val hasPermission: () -> Boolean,
    private val languageName: String,
) : VoiceInput {
    var requestPermission: () -> Unit = {}

    private var support: SpeechSupport? = null
    private var mode by mutableStateOf<SpeechMode?>(null)
    private var granted = hasPermission()
    private var denied by mutableStateOf(false)
    private var askingPermission = false
    private var listening by mutableStateOf(false)
    private var partial by mutableStateOf("")
    private var message by mutableStateOf<String?>(null)
    private var job: Job? = null

    override val ui: VoiceUi
        get() = VoiceUi(
            available = mode.let { it != null && it != SpeechMode.NONE } && !denied,
            checking = mode == null,
            listening = listening,
            partial = partial,
            message = message,
        )

    suspend fun checkSupport() {
        val result = speech.checkSupport()
        support = result
        mode = result.mode
    }

    fun refreshPermission() {
        granted = hasPermission()
        if (granted && denied) {
            denied = false
            message = null
        }
    }

    fun onPermissionResult(ok: Boolean) {
        askingPermission = false
        granted = ok
        if (ok) {
            denied = false
            message = null
            listen()
        } else {
            denied = true
            message = MIC_DENIED_TEXT
        }
    }

    override fun start() {
        if (listening || !ui.available) return
        message = null
        if (granted) {
            listen()
        } else if (!askingPermission) {
            askingPermission = true
            requestPermission()
        }
    }

    private fun listen() {
        val listenMode = mode ?: return
        if (listening || listenMode == SpeechMode.NONE) return
        listening = true
        partial = ""
        job = scope.launch {
            try {
                var heard: String? = null
                speech.listen(listenMode).collect { event ->
                    when (event) {
                        SpeechEvent.Ready -> Unit

                        is SpeechEvent.Partial -> partial = event.text

                        // Some recognizers send an empty final result after good partial results.
                        is SpeechEvent.Final -> heard = event.text.ifBlank { partial }

                        is SpeechEvent.Failed -> onError(event.error, listenMode)
                    }
                }
                val text = heard?.trim()
                when {
                    text == null -> Unit
                    text.isEmpty() -> message = speechErrorText(SpeechError.NO_SPEECH)
                    else -> onFinal(text)
                }
            } finally {
                listening = false
                partial = ""
                job = null
            }
        }
    }

    private fun onError(error: SpeechError, listenMode: SpeechMode) {
        when (error) {
            SpeechError.LANGUAGE -> if (listenMode == SpeechMode.ON_DEVICE && support?.onlineAvailable == true) {
                // The on-device model is gone or broken: use the online recognizer from now on.
                mode = SpeechMode.ONLINE
                message = speechErrorText(SpeechError.OTHER)
            } else {
                mode = SpeechMode.NONE
                message = "Mình chưa nghe được $languageName. Em gõ câu trả lời nhé."
            }

            SpeechError.NO_PERMISSION -> {
                granted = false
                denied = true
                message = MIC_DENIED_TEXT
            }

            else -> message = speechErrorText(error)
        }
    }

    override fun stop() {
        val running = job ?: return
        speech.stop()
        // Most recognizers send the result at once. If not, close the microphone anyway.
        scope.launch {
            delay(STOP_TIMEOUT_MS)
            if (job === running) {
                running.cancel()
                message = speechErrorText(SpeechError.NO_SPEECH)
            }
        }
    }

    override fun cancel() {
        job?.cancel()
    }

    override fun dismissMessage() {
        message = null
    }

    fun release() {
        cancel()
        speech.release()
    }
}

// ---------- Compose: info for the parent ----------

/**
 * Parent mode: which recognizer the review sessions use. On Android 13+ it also offers to download
 * the Vietnamese on-device model, when the tablet supports it but has not downloaded it yet.
 */
@Composable
fun SpeechStatusCard(modifier: Modifier = Modifier) {
    if (LocalInspectionMode.current) {
        SpeechStatusContent(
            support = SpeechSupport(SpeechMode.ONLINE, onlineAvailable = true, OnDeviceModel.DOWNLOADABLE),
            note = null,
            onDownload = {},
            modifier = modifier,
        )
        return
    }
    val context = LocalContext.current
    val speech = remember { SpeechInput(context) }
    DisposableEffect(speech) { onDispose { speech.release() } }
    var support by remember { mutableStateOf<SpeechSupport?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    // Grows to check again: on resume (the parent may change things in Settings) and after a download.
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    LaunchedEffect(checks) {
        if (checks > 0) support = speech.checkSupport()
    }
    SpeechStatusContent(
        support = support,
        note = note,
        onDownload = {
            note = "Đang gửi yêu cầu tải…"
            speech.downloadModel { update ->
                note = downloadText(update)
                if (update is ModelDownload.Done || update is ModelDownload.Scheduled) checks++
            }
        },
        modifier = modifier,
    )
}

private fun downloadText(update: ModelDownload): String = when (update) {
    is ModelDownload.Progress -> "Đang tải tiếng Việt: ${update.percent}%"
    ModelDownload.Done -> "Đã tải xong tiếng Việt cho tablet."
    ModelDownload.Scheduled -> "Tablet sẽ tải tiếng Việt sau (thường khi có Wi-Fi)."
    ModelDownload.Requested -> "Đã gửi yêu cầu tải. Anh/chị mở lại màn hình này sau vài phút để xem."
    is ModelDownload.Failed -> "Chưa tải được (mã lỗi ${update.code})."
}

@Composable
private fun SpeechStatusContent(
    support: SpeechSupport?,
    note: String?,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modeText = when (support?.mode) {
        null -> "đang kiểm tra…"
        SpeechMode.ON_DEVICE -> "trên tablet"
        SpeechMode.ONLINE -> "online qua Google"
        SpeechMode.NONE -> "không có"
    }
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nhận dạng giọng nói: $modeText", style = MaterialTheme.typography.titleMedium)
            val detail = when {
                support == null -> null

                support.mode == SpeechMode.NONE -> "Tablet không có dịch vụ nhận dạng giọng nói. Các em gõ câu trả lời."

                support.onDeviceModel == OnDeviceModel.PENDING -> "Tablet đang tải tiếng Việt để nghe không cần mạng."

                support.onDeviceModel == OnDeviceModel.DOWNLOADABLE ->
                    "Tablet có thể tải tiếng Việt để nghe không cần mạng."

                else -> null
            }
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (support?.onDeviceModel == OnDeviceModel.DOWNLOADABLE) {
                OutlinedButton(onClick = onDownload) { Text("Tải tiếng Việt cho tablet") }
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
