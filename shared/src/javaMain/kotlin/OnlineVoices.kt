package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString
import java.util.UUID
import java.util.concurrent.TimeUnit

/** A sentence said by the online voices: its sound, and where each word begins in it (milliseconds) and in the text. */
class Spoken(val sound: ByteArray, val format: String, val words: List<Triple<Long, Int, Int>>)

/**
 * Microsoft's online voices, as Edge's Read aloud asks for them (no account; its own token, and a stamp that changes every
 * five minutes). Natural voices in every language the app has, a woman's and a man's. What is read is sent to Microsoft.
 */
object OnlineVoices {
    const val PREFIX = "edge:"
    private const val TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val EDGE = "143.0.3650.75"
    private const val BASE = "speech.platform.bing.com/consumer/speech/synthesize/readaloud"
    private val client by lazy { OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build() }
    private val lax = Json { ignoreUnknownKeys = true }

    /** How far this device's clock is from Microsoft's, in seconds: its stamp is of the time to five minutes. */
    @Volatile private var skew = 0.0
    /** Edge's stamp (version 2, [EdgeToken]) for now, as Microsoft's clock has it. */
    private fun stamp() = EdgeToken.at(System.currentTimeMillis() / 1000.0 + skew)
    private const val VERSION = "2-$EDGE"
    /** Turned away: its clock may be off from theirs. Their Date says by how much, for the next try. */
    private fun mended(r: Response?): Boolean {
        val date = r?.header("Date") ?: return false
        val theirs = runCatching { java.time.ZonedDateTime.parse(date, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond().toDouble() }.getOrNull() ?: return false
        val off = theirs - System.currentTimeMillis() / 1000.0
        if (kotlin.math.abs(off - skew) < 60) return false
        skew = off; return true
    }
    private fun Request.Builder.asEdge() = header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${EDGE.substringBefore('.')}.0.0.0 Safari/537.36 Edg/${EDGE.substringBefore('.')}.0.0.0")
        .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold").header("Pragma", "no-cache").header("Cache-Control", "no-cache")
        .header("Accept-Language", "en-US,en;q=0.9").header("Cookie", "muid=" + UUID.randomUUID().toString().replace("-", "").uppercase() + ";")

    private var known: List<VoiceChoice>? = null
    /** Every voice it has: its id (edge:en-US-AvaNeural), name, language and whether a woman's. */
    suspend fun voices(): List<VoiceChoice> = known ?: withContext(Dispatchers.IO) {
        val r = Request.Builder().url("https://$BASE/voices/list?trustedclienttoken=$TOKEN&Sec-MS-GEC=${stamp()}&Sec-MS-GEC-Version=$VERSION").asEdge().build()
        val text = client.newCall(r).execute().use { if (!it.isSuccessful) throw java.io.IOException("HTTP ${it.code}"); it.body.string() }
        lax.parseToJsonElement(text).jsonArray.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o["ShortName"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val locale = o["Locale"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            // "en-US-AvaMultilingualNeural": Ava, who reads other languages too.
            val name = id.removePrefix("$locale-").removeSuffix("Neural").replace("Multilingual", " Multilingual").trim()
            VoiceChoice(PREFIX + id, name, locale, when (o["Gender"]?.jsonPrimitive?.contentOrNull) { "Female" -> true; "Male" -> false; else -> null }, 3)
        }.also { if (it.isNotEmpty()) known = it }
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    private fun now() = java.text.SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())

    /**
     * [text] said by [voice] (its id, with or without [PREFIX]) at [rate] (1 its own pace), as [format]: Edge's
     * "audio-24khz-48kbitrate-mono-mp3", or "raw-24khz-16bit-mono-pcm" for plain samples. Words as they are said.
     */
    suspend fun say(text: String, voice: String, rate: Float, format: String): Spoken =
        try { ask(text, voice, rate, format) } catch (e: Refused) { if (mended(e.response)) ask(text, voice, rate, format) else throw java.io.IOException(e.message) }
    private class Refused(val response: Response?, message: String) : java.io.IOException(message)

    private suspend fun ask(text: String, voice: String, rate: Float, format: String): Spoken = withContext(Dispatchers.IO) {
        val name = voice.removePrefix(PREFIX)
        val lang = name.split('-').take(2).joinToString("-")
        val connection = UUID.randomUUID().toString().replace("-", "")
        val url = "wss://$BASE/edge/v1?TrustedClientToken=$TOKEN&ConnectionId=$connection&Sec-MS-GEC=${stamp()}&Sec-MS-GEC-Version=$VERSION"
        val sound = java.io.ByteArrayOutputStream(); val words = ArrayList<Triple<Long, Int, Int>>()
        val done = CompletableDeferred<Unit>()
        var searched = 0
        val said = text
        val socket = client.newWebSocket(Request.Builder().url(url).asEdge().build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("X-Timestamp:${now()}\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                    """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"true"},"outputFormat":"$format"}}}}""")
                val pct = ((rate - 1f) * 100).toInt()
                val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='$lang'><voice name='$name'><prosody pitch='+0Hz' rate='${if (pct >= 0) "+" else ""}$pct%' volume='+0%'>${xml(text)}</prosody></voice></speak>"
                webSocket.send("X-RequestId:$connection\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${now()}Z\r\nPath:ssml\r\n\r\n$ssml")
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val head = text.substringBefore("\r\n\r\n"); val body = text.substringAfter("\r\n\r\n", "")
                when {
                    "Path:turn.end" in head -> { done.complete(Unit); webSocket.close(1000, null) }
                    "Path:audio.metadata" in head -> runCatching {
                        for (m in lax.parseToJsonElement(body).jsonObject["Metadata"]?.jsonArray.orEmpty()) {
                            val o = m.jsonObject; if (o["Type"]?.jsonPrimitive?.contentOrNull != "WordBoundary") continue
                            val d = o["Data"]!!.jsonObject
                            val word = d["text"]!!.jsonObject["Text"]!!.jsonPrimitive.content
                            // Its place in the text: found onward from the last, as the service tells words, not places.
                            val start = wordAt(said, word, searched)
                            if (start >= 0) { searched = start + word.length; words += Triple(d["Offset"]!!.jsonPrimitive.long / 10_000, start, start + word.length) }
                        }
                    }
                }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val b = bytes.toByteArray(); if (b.size < 2) return
                val n = ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)
                if (b.size >= 2 + n && "Path:audio" in String(b, 2, n)) sound.write(b, 2 + n, b.size - 2 - n)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { done.completeExceptionally(if (response?.code == 403) Refused(response, "HTTP 403") else java.io.IOException(response?.let { "HTTP ${it.code}" } ?: t.message ?: "failed")) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { done.complete(Unit) }
        })
        try { withTimeout(45_000) { done.await() } } finally { socket.cancel() }
        if (sound.size() == 0) throw java.io.IOException("It gave no sound")
        Spoken(sound.toByteArray(), format, words)
    }
}
