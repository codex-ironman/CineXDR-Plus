package com.cinexdr

import kotlinx.coroutines.*
import java.io.File

/** Plays a sound file to its end, telling how far in it is (milliseconds) as it goes; cancelled, it stops. */
interface SoundPlayer {
    suspend fun play(file: File, at: (Long) -> Unit)
    fun stop()
}

/**
 * The system's voices, and Microsoft's online ones where they are turned on ([online]): those are asked for a sentence
 * ahead ([prepare]), played by [player], and their words lit by the time they are said at. Without a connection a
 * sentence is read by the system's voice instead.
 */
class OnlineVoice(private val system: Voice?, private val player: SoundPlayer, private val dir: File, private val region: () -> String) : Voice {
    override var online = false
    override val canGoOnline = true
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Sentences asked for, by what and how: the next one is ready as this one ends. */
    private val ready = LinkedHashMap<String, Deferred<Spoken>>()

    override suspend fun voices(): List<VoiceChoice> {
        val own = runCatching { system?.voices() }.getOrNull().orEmpty()
        return if (!online) own else own + runCatching { OnlineVoices.voices() }.getOrDefault(emptyList())
    }

    /** The voice it will be: the one chosen, else the best there is (online, where that is on). */
    private suspend fun which(language: String?, voice: String?): String? =
        // Off, nothing is sent: not even a sentence in an online voice chosen while it was on.
        if (!online) voice?.takeIf { !it.startsWith(OnlineVoices.PREFIX) } else voiceFor(voices(), voice, language, region()) ?: voice

    private fun key(text: String, voice: String, rate: Float) = "$voice|$rate|$text"
    private fun ask(text: String, voice: String, rate: Float): Deferred<Spoken> = synchronized(ready) {
        ready.getOrPut(key(text, voice, rate)) { scope.async { OnlineVoices.say(text, voice, rate, "audio-24khz-48kbitrate-mono-mp3") } }
            .also { while (ready.size > 6) ready.remove(ready.keys.first())?.cancel() }
    }

    override suspend fun prepare(text: String, language: String?, rate: Float, voice: String?) {
        val id = which(language, voice) ?: return
        if (id.startsWith(OnlineVoices.PREFIX)) ask(text, id, rate)
    }

    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
        val id = which(language, voice)
        if (id == null || !id.startsWith(OnlineVoices.PREFIX)) return system?.say(text, language, rate, id, onWord) ?: Unit
        val spoken = try { ask(text, id, rate).await() } catch (e: CancellationException) { throw e } catch (_: Throwable) {
            // Offline, or turned away: this sentence in the system's own voice.
            synchronized(ready) { ready.remove(key(text, id, rate)) }
            return system?.say(text, language, rate, null, onWord) ?: Unit
        }
        synchronized(ready) { ready.remove(key(text, id, rate)) }
        val file = withContext(Dispatchers.IO) { File(dir.apply { mkdirs() }, "said-${System.nanoTime()}.mp3").apply { writeBytes(spoken.sound) } }
        var lit = -1
        try {
            player.play(file) { ms ->
                val i = spoken.words.indexOfLast { it.first <= ms }
                if (i > lit) { lit = i; val (_, a, b) = spoken.words[i]; onWord(a, b) }
            }
        } finally { file.delete() }
    }

    override fun stop() { player.stop(); system?.stop() }
    override fun more() = system?.more() ?: false
}
