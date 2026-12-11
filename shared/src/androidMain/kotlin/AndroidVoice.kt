package com.cinexdr

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.*
import java.util.Locale
import kotlin.coroutines.resume

/** Android's own voice (the one chosen in its settings), with the word being said where it tells it (Android 8 and later). */
internal class AndroidVoice(private val context: Context) : Voice {
    private var tts: TextToSpeech? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private val waiting = HashMap<String, CancellableContinuation<Unit>>()
    private var words: ((Int, Int) -> Unit)? = null
    private var seq = 0

    private suspend fun engine(): TextToSpeech? {
        tts?.let { if (ready?.await() == true) return it }
        val r = CompletableDeferred<Boolean>().also { ready = it }
        val t = withContext(Dispatchers.Main) { TextToSpeech(context.applicationContext) { r.complete(it == TextToSpeech.SUCCESS) } }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            @Deprecated("Deprecated in Java") override fun onError(id: String) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            override fun onError(id: String, code: Int) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            override fun onStop(id: String, interrupted: Boolean) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { words?.invoke(start, end) }
        })
        tts = t
        return if (withTimeoutOrNull(8000) { r.await() } == true) t else null
    }

    /** Its voices, those it has on the device first; Android doesn't say which are a woman's or a man's. */
    override suspend fun voices(): List<VoiceChoice> {
        val t = engine() ?: return emptyList()
        return runCatching { t.voices.orEmpty() }.getOrDefault(emptySet()).filter { !it.isNetworkConnectionRequired && android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }.map { v ->
            // "en-us-x-tpf-local": its place and its own short name.
            val own = v.name.substringAfter("-x-", "").substringBefore('-').uppercase().ifEmpty { v.name }
            VoiceChoice(v.name, v.locale.getDisplayCountry().ifEmpty { v.locale.displayName } + " " + own, v.locale.toLanguageTag(), null, if (v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH) 2 else if (v.quality >= android.speech.tts.Voice.QUALITY_HIGH) 1 else 0)
        }
    }

    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
        val t = engine() ?: return
        val chosen = voice?.let { id -> runCatching { t.voices?.firstOrNull { it.name == id } }.getOrNull() }
        if (chosen != null) { if (t.voice?.name != chosen.name) t.voice = chosen }
        else language?.let { l -> val loc = Locale.forLanguageTag(l); if (t.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE && t.voice?.locale?.language != loc.language) t.language = loc }
        t.setSpeechRate(rate)
        words = onWord
        val id = "u${++seq}"
        try {
            suspendCancellableCoroutine { c ->
                synchronized(waiting) { waiting[id] = c }
                c.invokeOnCancellation { synchronized(waiting) { waiting.remove(id) }; t.stop() }
                if (t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) synchronized(waiting) { waiting.remove(id) }?.resume(Unit)
            }
        } finally { words = null }
    }

    override fun stop() { tts?.stop() }
    override fun more() = runCatching { context.startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
}
