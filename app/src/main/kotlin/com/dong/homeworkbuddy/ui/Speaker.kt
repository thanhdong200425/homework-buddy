package com.dong.homeworkbuddy.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.dong.homeworkbuddy.ui.theme.KidSize
import java.util.Locale

/** Reads Vietnamese text aloud. When the tablet has no Vietnamese voice, [speak] does nothing. */
interface Speaker {
    fun speak(text: String)
}

/** For previews and tests. */
object SilentSpeaker : Speaker {
    override fun speak(text: String) = Unit
}

/** A [Speaker] for this screen. It is released when the screen leaves the composition. */
@Composable
fun rememberSpeaker(): Speaker {
    if (LocalInspectionMode.current) return SilentSpeaker
    val context = LocalContext.current.applicationContext
    val speaker = remember(context) { TtsSpeaker(context) }
    DisposableEffect(speaker) {
        onDispose { speaker.release() }
    }
    return speaker
}

/** The 🔊 button. */
@Composable
fun SpeakButton(text: String, speaker: Speaker, modifier: Modifier = Modifier) {
    FilledTonalIconButton(onClick = { speaker.speak(text) }, modifier = modifier.size(KidSize.IconButton)) {
        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Đọc to", modifier = Modifier.size(40.dp))
    }
}

/**
 * Android TextToSpeech with the vi-VN voice.
 * - TextToSpeech starts in the background. A tap before it is ready is kept and spoken when it is ready.
 * - If the engine or the Vietnamese voice is missing, it stays silent. An English voice reading
 *   Vietnamese text is worse than no voice.
 */
private class TtsSpeaker(context: Context) : Speaker {
    private var ready = false
    private var released = false
    private var pending: String? = null

    // The callback runs on the main thread, like speak() and release().
    private val tts: TextToSpeech? = try {
        TextToSpeech(context) { status -> onInit(status) }
    } catch (e: Exception) {
        Log.w(TAG, "TextToSpeech is not available", e)
        null
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (released || status != TextToSpeech.SUCCESS) return
        val result = engine.setLanguage(VIETNAMESE)
        ready = result >= TextToSpeech.LANG_AVAILABLE
        if (!ready) {
            Log.w(TAG, "No Vietnamese voice (setLanguage = $result)")
            return
        }
        // A little slower than normal, for young children.
        engine.setSpeechRate(0.9f)
        pending?.let { speakNow(engine, it) }
        pending = null
    }

    override fun speak(text: String) {
        val engine = tts ?: return
        if (released || text.isBlank()) return
        if (ready) speakNow(engine, text) else pending = text
    }

    private fun speakNow(engine: TextToSpeech, text: String) {
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "speak-${text.hashCode()}")
    }

    fun release() {
        released = true
        pending = null
        tts?.stop()
        tts?.shutdown()
    }

    private companion object {
        const val TAG = "Speaker"

        // The same as Locale("vi", "VN"). That constructor is deprecated on new JDKs.
        val VIETNAMESE: Locale = Locale.forLanguageTag("vi-VN")
    }
}
