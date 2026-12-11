package com.cinexdr

import kotlinx.coroutines.*
import java.io.File

/**
 * Sound on a computer: an mpv of its own with no picture (the player the app carries), how far in it is read as it
 * plays. Where there is none (a Mac's tests), a Mac's afplay, how far in counted from when it began.
 */
internal class DesktopSound : SoundPlayer {
    private val lock = Any()
    private var mpv: JvmMpv? = null
    private var tried = false
    @Volatile private var now: Process? = null

    private fun mpv(): JvmMpv? = synchronized(lock) {
        if (!tried) {
            tried = true
            mpv = (JvmMpv.make() as? JvmMpv)?.also { m ->
                listOf("vid" to "no", "video" to "no", "vo" to "null", "audio-display" to "no", "terminal" to "no", "idle" to "yes", "keep-open" to "no", "ytdl" to "no").forEach { (k, v) -> m.option(k, v) }
                m.startSound()
            }
        }
        mpv
    }

    override suspend fun play(file: File, at: (Long) -> Unit) {
        val m = withContext(Dispatchers.IO) { mpv() }
        if (m != null) return withMpv(m, file, at)
        if (File("/usr/bin/afplay").canExecute()) return withAfplay(file, at)
    }

    private suspend fun withMpv(m: JvmMpv, file: File, at: (Long) -> Unit) = withContext(Dispatchers.IO) {
        try {
            m.command("loadfile", file.path, "replace")
            // Begun once it isn't idle; over once it is again (or its file ends).
            var begun = false
            val since = System.currentTimeMillis()
            while (isActive) {
                val idle = m.get("idle-active") == "yes"
                if (!idle) begun = true
                if (begun && idle) break
                if (!begun && System.currentTimeMillis() - since > 4000) break
                m.get("time-pos")?.toDoubleOrNull()?.let { at((it * 1000).toLong()) }
                delay(25)
            }
        } finally { if (!isActive) m.command("stop") }
    }

    private suspend fun withAfplay(file: File, at: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val p = ProcessBuilder("/usr/bin/afplay", file.path).redirectErrorStream(true).start()
        now = p
        try {
            val since = System.currentTimeMillis()
            while (p.isAlive && isActive) { at(System.currentTimeMillis() - since); delay(25) }
        } finally { if (p.isAlive) p.destroy() }
    }

    override fun stop() { mpv?.command("stop"); now?.destroy() }
}
