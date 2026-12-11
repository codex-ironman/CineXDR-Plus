package com.cinexdr

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.resume

/** Android's own player for a sentence of an online voice: how far in it is read as it plays. */
internal class AndroidSound : SoundPlayer {
    @Volatile private var now: MediaPlayer? = null

    override suspend fun play(file: File, at: (Long) -> Unit) = withContext(Dispatchers.Main) {
        val p = MediaPlayer()
        now = p
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(file.path)
            suspendCancellableCoroutine { c -> p.setOnPreparedListener { c.resume(Unit) }; p.setOnErrorListener { _, _, _ -> c.resume(Unit); true }; p.prepareAsync() }
            val done = CompletableDeferred<Unit>()
            p.setOnCompletionListener { done.complete(Unit) }
            p.start()
            val ticks = launch { while (isActive) { runCatching { at(p.currentPosition.toLong()) }; delay(25) } }
            try { done.await() } finally { ticks.cancel() }
        } finally { runCatching { p.stop() }; p.release(); if (now === p) now = null }
    }

    override fun stop() { runCatching { now?.stop() } }
}
