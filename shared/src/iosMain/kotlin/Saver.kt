@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import platform.Foundation.*
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicLong

/** Keeps a stream as files in a folder, as Java's does: the same names, so either goes on from what is there. */
internal class IosSaver {
    private val files = FileSystem.SYSTEM
    private fun size(p: Path) = files.metadataOrNull(p)?.size ?: 0L
    private fun text(p: Path) = if (files.exists(p)) files.read(p) { readUtf8() } else null
    private fun put(p: Path, t: String) = files.write(p) { writeUtf8(t) }
    private fun full(e: Throwable) = generateSequence(e) { it.cause }.any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space", true) == true }

    suspend fun save(url: String, hls: Boolean, headers: Map<String, String>, dir: Path, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): Path = withContext(Dispatchers.Default) {
        files.createDirectories(dir)
        if (hls) list(url, headers, dir, most, parallel, wants, told) else file(url, headers, dir, name, most, parallel, wants, told)
    }
    private fun request(url: String, headers: Map<String, String>, from: Long = 0, length: Long = -1): NSMutableURLRequest {
        val r = Net.request(url, headers.filterKeys { !it.equals("range", true) }, seconds = 25.0)
        if (length >= 0) r.setValue("bytes=$from-${from + length - 1}", forHTTPHeaderField = "Range") else if (from > 0) r.setValue("bytes=$from-", forHTTPHeaderField = "Range")
        return r
    }
    private fun ok(code: Int) { if (code in setOf(401, 403, 404, 410, 451)) throw SaveError(tr("The server refused it ({1})", code), stale = true); if (code !in 200..299) throw NetError("HTTP $code") }
    /** Over again a few times, with waits: a connection drops more often than a server does. */
    private suspend fun <T> tries(f: suspend () -> T): T {
        var wait = 600L
        for (n in 0..5) {
            try { return f() } catch (e: CancellationException) { throw e } catch (e: SaveError) { throw e } catch (e: Exception) { if (full(e)) throw SaveError(tr("There is no room left"), full = true); if (n == 5) throw e }
            delay(wait); wait = minOf(wait * 2, 8000)
        }
        error("")
    }

    private suspend fun file(url: String, headers: Map<String, String>, dir: Path, name: String, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): Path {
        files.list(dir).firstOrNull { it.name.substringAfterLast('.', "").lowercase() in videoFileEnds }?.let { return it }
        // The name it will have, told by the first answer: kept, as a later one (a range of it) may not tell it.
        val part = dir / "video.part"; val mark = dir / "size"; val named = dir / "name"
        var ext = "mp4"; var list = false; var total = -1L; var idle = 0
        while (true) {
            val before = size(part)
            try {
                val have = size(part); var out: okio.BufferedSink? = null; var at = 0L; var last = 0L; var wrong: Throwable? = null; var whole = false
                try {
                    Net.stream(request(url, headers, have), { code, h ->
                        try {
                            if (code == 416 && have > 0) { total = have; whole = true; false } else {
                                ok(code)
                                val type = h["content-type"].orEmpty().lowercase()
                                if (have == 0L && "mpegurl" in type) { list = true; false } else {
                                    if (have == 0L && ("text/html" in type || "application/json" in type)) throw SaveError(tr("The server answered with a page rather than a video"), stale = true)
                                    ext = fileEnd(type, url)
                                    val from = if (code == 206) have else 0
                                    total = h["content-range"]?.substringAfter('/')?.toLongOrNull() ?: h["content-length"]?.toLongOrNull()?.let { it + from } ?: -1
                                    // Another file than the one that was begun.
                                    if (from > 0 && text(mark)?.toLongOrNull() != total) { files.delete(part, false); throw NetError("changed") }
                                    put(mark, "$total"); at = from
                                    if (from == 0L || !files.exists(named)) put(named, videoName(sourceName(url, h["content-disposition"]), name, ext))
                                    out = (if (from == 0L) files.sink(part) else files.appendingSink(part)).buffer()
                                    true
                                }
                            }
                        } catch (t: Throwable) { wrong = t; false }
                    }) { b ->
                        try {
                            if (have == 0L && at == 0L && b.size >= 7 && b.decodeToString(0, 7) == "#EXTM3U") { list = true; false }
                            else { out!!.write(b); at += b.size; val now = (NSDate().timeIntervalSince1970 * 1000).toLong(); if (now - last > 400) { last = now; told(at, total, if (total > 0) at.toFloat() / total else 0f) }; true }
                        } catch (t: Throwable) { wrong = t; false }
                    }
                } finally { runCatching { out?.close() }.onFailure { if (wrong == null) wrong = it } }
                wrong?.let { throw it }
                if (list) { files.delete(part, false); files.delete(mark, false); return list(url, headers, dir, most, parallel, wants, told) }
                if (total < 0 && !whole) total = size(part)
                if (size(part) >= total) break
            } catch (e: CancellationException) { throw e } catch (e: SaveError) { throw e } catch (e: Exception) { if (full(e)) throw SaveError(tr("There is no room left"), full = true); if (size(part) > before) idle = 0; if (++idle > 6) throw e }
            delay(minOf(800L shl idle.coerceAtMost(4), 10_000))
        }
        val done = dir / (keptName(text(named)) ?: videoName(null, name, ext))
        files.atomicMove(part, done); files.delete(mark, false); files.delete(named, false)
        told(size(done), size(done), 1f)
        return done
    }

    private suspend fun list(url: String, headers: Map<String, String>, dir: Path, most: Int, parallel: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): Path = coroutineScope {
        val p = hlsPlan(url, most, wants, { b, u -> NSURL.URLWithString(u, relativeToURL = NSURL.URLWithString(b))?.absoluteString }) { u -> tries { val g = Net.ask(request(u, headers)); ok(g.code); g.url to g.text } }
        val planned = dir / "plan"
        // What was begun with other pieces is of no use: the names and sizes tell.
        text(planned)?.let { if (it != p.sign) files.list(dir).forEach { f -> files.delete(f, false) } }; put(planned, p.sign)
        val bytes = AtomicLong(p.todo.sumOf { size(dir / it.name) }); val count = AtomicInt(p.todo.count { files.exists(dir / it.name) }); val last = AtomicLong(0)
        fun tell(n: Long) {
            val b = bytes.addAndGet(n); val c = count.incrementAndGet(); val now = (NSDate().timeIntervalSince1970 * 1000).toLong()
            if (now - last.value > 400 || c == p.todo.size) { last.value = now; told(b, b / c * p.todo.size, c.toFloat() / p.todo.size) }
        }
        told(bytes.value, -1, if (p.todo.isEmpty()) 0f else count.value.toFloat() / p.todo.size)
        val gate = Semaphore(parallel)
        val jobs = ArrayList<Job>()
        for (x in p.todo) if (!files.exists(dir / x.name)) { gate.acquire(); jobs += launch {
            try {
                val tmp = dir / (x.name + ".part")
                tries {
                    val g = Net.ask(request(x.url, headers, x.from, x.length)); ok(g.code)
                    var b = g.data.toBytes()
                    if (x.length >= 0 && g.code == 200) b = b.copyOfRange(x.from.toInt().coerceAtMost(b.size), (x.from + x.length).toInt().coerceAtMost(b.size))
                    if (b.isEmpty()) throw NetError("empty")
                    files.write(tmp) { write(b) }
                }
                val n = size(tmp); files.atomicMove(tmp, dir / x.name); tell(n)
            } finally { gate.release() }
        } }
        // Every piece is in before the list says so.
        jobs.joinAll()
        for ((f, t) in p.writes) put(dir / f, t)
        dir / "index.m3u8"
    }
}
