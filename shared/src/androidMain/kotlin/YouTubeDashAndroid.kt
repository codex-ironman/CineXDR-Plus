package com.cinexdr

import android.net.Uri
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal suspend fun OkHttpClient.youtubeDash(video: YouTubeFile, audio: YouTubeFile): String? {
    val duration = Uri.parse(video.url).getQueryParameter("dur")?.takeIf {
        Regex("""[0-9]+(\.[0-9]+)?""").matches(it) && it.toDouble() > 0
    } ?: return null
    if (video.mime?.startsWith("video/mp4;") != true || audio.mime?.startsWith("audio/mp4;") != true) return null
    val client = newBuilder().callTimeout(2, TimeUnit.SECONDS).build()
    fun track(file: YouTubeFile, kind: String): String? {
        val request = Request.Builder().url(file.url).apply {
            file.headers.forEach { (key, value) -> header(key, value) }
            header("Range", "bytes=0-32767")
        }.build()
        return client.newCall(request).execute().use { response ->
            if (response.code != 206) return null
            val source = response.body.source()
            source.request(32768L)
            val index = sidxRange(source.readByteArray(minOf(source.buffer.size, 32768L))) ?: return null
            dashTrack(file, kind, index)
        }
    }
    return try {
        withContext(Dispatchers.IO) {
            val picture = async { track(video, "video") }
            val sound = async { track(audio, "audio") }
            val v = picture.await() ?: return@withContext null
            val a = sound.await() ?: return@withContext null
            """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT${duration}S" minBufferTime="PT1S">
                <Period start="PT0S">$v$a</Period></MPD>"""
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}
