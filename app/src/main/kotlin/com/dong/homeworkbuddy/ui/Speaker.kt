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
import com.dong.homeworkbuddy.core.text.SpeechPart
import com.dong.homeworkbuddy.core.text.SpokenLang
import com.dong.homeworkbuddy.core.text.speakableText
import com.dong.homeworkbuddy.ui.theme.KidSize
import java.util.Locale

/**
 * Reads text aloud. When the tablet has no voice for a language, that text is skipped (silent).
 * - [speak] with a String: Vietnamese, as before.
 * - [speak] with parts: each part in its own language (English lessons, CONTRACT.md §19).
 */
interface Speaker {
    fun speak(text: String)

    fun speak(parts: List<SpeechPart>)
}

/** For previews and tests. */
object SilentSpeaker : Speaker {
    override fun speak(text: String) = Unit

    override fun speak(parts: List<SpeechPart>) = Unit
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
    SpeakIconButton(onClick = { speaker.speak(text) }, modifier = modifier)
}

/** The 🔊 button for text with English parts (§19). */
@Composable
fun SpeakButton(parts: List<SpeechPart>, speaker: Speaker, modifier: Modifier = Modifier) {
    SpeakIconButton(onClick = { speaker.speak(parts) }, modifier = modifier)
}

@Composable
private fun SpeakIconButton(onClick: () -> Unit, modifier: Modifier) {
    FilledTonalIconButton(onClick = onClick, modifier = modifier.size(KidSize.IconButton)) {
        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Đọc to", modifier = Modifier.size(40.dp))
    }
}

/**
 * Android TextToSpeech with the vi-VN and en-US voices.
 * - TextToSpeech starts in the background. A tap before it is ready is kept and spoken when it is ready.
 * - A part whose voice is missing is skipped. An English voice reading Vietnamese text is worse than no voice.
 * - Each part sets its language and rate before it is queued (vi 0.9, en 0.8: slower for young children).
 *   The first part flushes the queue, the next ones are added after it.
 * - Risk: some engines (Samsung) may not keep the language per utterance. Fallback: setVoice() per part.
 */
private class TtsSpeaker(context: Context) : Speaker {
    private var initDone = false
    private var released = false
    private var pending: List<SpeechPart>? = null

    /** The languages that have a voice. Empty until the engine is ready. */
    private var voices: Set<SpokenLang> = emptySet()

    // The callback runs on the main thread, like speak() and release().
    private val tts: TextToSpeech? = try {
        TextToSpeech(context) { status -> onInit(status) }
    } catch (e: Exception) {
        Log.w(TAG, "TextToSpeech is not available", e)
        null
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (released) return
        initDone = true
        if (status != TextToSpeech.SUCCESS) {
            pending = null
            return
        }
        voices = SpokenLang.entries.filter { lang ->
            val result = engine.isLanguageAvailable(localeOf(lang))
            val ok = result >= TextToSpeech.LANG_AVAILABLE
            if (!ok) Log.w(TAG, "No $lang voice (isLanguageAvailable = $result)")
            ok
        }.toSet()
        pending?.let { speakNow(engine, it) }
        pending = null
    }

    override fun speak(text: String) = speak(listOf(SpeechPart(text, SpokenLang.VI)))

    override fun speak(parts: List<SpeechPart>) {
        val engine = tts ?: return
        // Blanks ("___", "M _ _ _") become pauses, so the voice does not read "underscore" again and again.
        val spoken = parts.map { it.copy(text = speakableText(it.text)) }.filter { it.text.isNotBlank() }
        if (released || spoken.isEmpty()) return
        if (initDone) speakNow(engine, spoken) else pending = spoken
    }

    private fun speakNow(engine: TextToSpeech, parts: List<SpeechPart>) {
        parts.filter { it.lang in voices }.forEachIndexed { index, part ->
            engine.setLanguage(localeOf(part.lang))
            engine.setSpeechRate(if (part.lang == SpokenLang.EN) ENGLISH_RATE else VIETNAMESE_RATE)
            val queue = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(part.text, queue, null, "speak-$index-${part.text.hashCode()}")
        }
    }

    fun release() {
        released = true
        pending = null
        tts?.stop()
        tts?.shutdown()
    }

    private companion object {
        const val TAG = "Speaker"
        const val VIETNAMESE_RATE = 0.9f
        const val ENGLISH_RATE = 0.8f

        // The same as Locale("vi", "VN"). That constructor is deprecated on new JDKs.
        val VIETNAMESE: Locale = Locale.forLanguageTag("vi-VN")
        val ENGLISH: Locale = Locale.forLanguageTag("en-US")

        fun localeOf(lang: SpokenLang): Locale = when (lang) {
            SpokenLang.VI -> VIETNAMESE
            SpokenLang.EN -> ENGLISH
        }
    }
}
