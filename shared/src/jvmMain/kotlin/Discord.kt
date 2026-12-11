package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import java.io.File
import java.io.RandomAccessFile
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel

/** Discord's own app on this computer, over its local socket (a pipe on Windows): what is watched shows as its owner's activity. Without Discord open, nothing happens. */
class Discord(private val app: String, scope: CoroutineScope, private val dirs: List<String> = listOfNotNull(System.getenv("XDG_RUNTIME_DIR"), System.getenv("TMPDIR"), System.getenv("TMP"), System.getenv("TEMP"), "/tmp"), private val gap: Long = 4000) {
    private val wanted = Channel<Showing?>(Channel.CONFLATED)
    private var line: Line? = null
    private var told: Showing? = null; private var cleared = true
    private var triedAt = 0L

    init { if (app.isNotEmpty()) scope.launch(Dispatchers.IO) { for (s in wanted) { tell(s); delay(gap) } } }

    fun show(s: Showing?) { if (app.isNotEmpty()) wanted.trySend(s) }

    private fun tell(s: Showing?) {
        if (s == null && cleared) return
        if (s != null && !s.differs(told)) return
        val l = line ?: open() ?: return
        val ok = runCatching {
            l.send(1, buildJsonObject {
                put("cmd", "SET_ACTIVITY"); put("nonce", java.util.UUID.randomUUID().toString())
                put("args", buildJsonObject { put("pid", ProcessHandle.current().pid()); if (s != null) put("activity", activity(s)) })
            })
            l.receive()
        }.getOrNull()
        if (ok == null) { l.close(); line = null; return }
        told = s; cleared = s == null
    }

    private fun open(): Line? {
        val now = System.currentTimeMillis(); if (now - triedAt < 15_000) return null; triedAt = now
        for (i in 0..9) {
            val l = Line.open(i, dirs) ?: continue
            val ready = runCatching { l.send(0, buildJsonObject { put("v", 1); put("client_id", app) }); l.receive() }.getOrNull()
            if (ready?.get("evt")?.jsonPrimitive?.contentOrNull == "READY") { line = l; told = null; cleared = true; return l }
            l.close()
        }
        return null
    }

    /** One way in, as Mac and Linux have a socket and Windows a pipe. A frame: what it is and how long, little-endian, then JSON. */
    private class Line(private val sock: SocketChannel?, private val pipe: RandomAccessFile?) {
        fun send(op: Int, o: JsonObject) {
            val body = o.toString().encodeToByteArray()
            val b = ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN).putInt(op).putInt(body.size).put(body).flip()
            if (sock != null) while (b.hasRemaining()) sock.write(b) else pipe!!.write(b.array())
        }
        fun receive(): JsonObject {
            val head = read(8).order(ByteOrder.LITTLE_ENDIAN); val op = head.int; val n = head.int
            require(n in 0..1_000_000)
            val o = Json.parseToJsonElement(read(n).array().decodeToString()).jsonObject
            check(op != 2) { "closed: $o" }
            check(o["evt"]?.jsonPrimitive?.contentOrNull != "ERROR") { "error: $o" }
            return o
        }
        private fun read(n: Int): ByteBuffer {
            val b = ByteBuffer.allocate(n)
            if (sock != null) { while (b.hasRemaining()) if (sock.read(b) < 0) throw java.io.EOFException() } else pipe!!.readFully(b.array())
            return b.rewind()
        }
        fun close() { runCatching { sock?.close() }; runCatching { pipe?.close() } }

        companion object {
            fun open(i: Int, dirs: List<String>): Line? {
                val name = "discord-ipc-$i"
                if (System.getProperty("os.name").startsWith("Win")) return runCatching { Line(null, RandomAccessFile("\\\\.\\pipe\\$name", "rw")) }.getOrNull()
                for (d in dirs) {
                    val f = File(d, name); if (!f.exists()) continue
                    runCatching { SocketChannel.open(StandardProtocolFamily.UNIX).apply { connect(UnixDomainSocketAddress.of(f.toPath())) } }.getOrNull()?.let { return Line(it, null) }
                }
                return null
            }
        }
    }
}

/** As Discord takes it: Watching, with the title in the member list, and a bar for the time when it plays. A manga: Playing CineXDR+, and the time since it opened. */
internal fun activity(s: Showing): JsonObject = buildJsonObject {
    // Music: Listening, the song in the member list; a manga: Playing CineXDR+; a video: Watching.
    if (s.listening) { put("type", 2); put("status_display_type", 2) } else if (s.reading) { put("type", 0); put("status_display_type", 0) } else { put("type", 3); put("status_display_type", 2) }
    put("details", s.title.take(128).padEnd(2))
    val state = if (s.paused) listOfNotNull(s.line, tr("Paused")).joinToString("  ·  ") else s.line
    if (state != null) put("state", state.take(128).padEnd(2))
    if (s.startMs != null) put("timestamps", buildJsonObject { put("start", s.startMs); if (s.endMs != null) put("end", s.endMs) })
    put("assets", buildJsonObject {
        put("large_image", s.poster ?: "logo"); put("large_text", (s.album ?: s.title).take(128).padEnd(2))
        if (s.poster != null) { put("small_image", "logo"); put("small_text", "CineXDR+") }
    })
}
