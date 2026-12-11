package com.cinexdr

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A shared folder on a NAS or computer (SMB 2 and 3), read with smbj. Its files reach the players through [SmbRelay], an
 * address on this device that only this app knows, so they seek in it as in any web video.
 */
class SmbFolders(private val address: String, path: String, private val user: String, private val password: String) : Folders {
    private val host = address.removePrefix("smb://").substringBefore('/')
    private val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
    private val shareName = parts.firstOrNull().orEmpty()
    private val root = parts.drop(1).joinToString("\\")
    @Volatile private var open: Pair<Session, DiskShare>? = null

    @Synchronized internal fun share(): DiskShare {
        open?.second?.takeIf { it.isConnected }?.let { return it }
        runCatching { open?.first?.close() }
        if (shareName.isEmpty()) throw ServerError(tr("Enter the shared folder, such as Videos"))
        val (name, port) = host.substringBefore(':') to (host.substringAfter(':', "").toIntOrNull() ?: 445)
        val connection = try { client.connect(name, port) } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is the address right, and is this device on the same network?", name)) }
        val session = try {
            connection.authenticate(if (user.isEmpty()) AuthenticationContext.guest() else AuthenticationContext(user.substringAfter('\\'), password.toCharArray(), user.substringBefore('\\', "").ifEmpty { null }))
        } catch (_: Throwable) { throw ServerError(tr("The name or password isn't right")) }
        val share = try { session.connectShare(shareName) as? DiskShare } catch (_: Throwable) { null } ?: throw ServerError(tr("There is no folder {1} there", shareName))
        open = session to share
        return share
    }
    private fun inside(path: String) = (if (root.isEmpty()) "" else root + "\\") + path.trim('/').replace('/', '\\')

    override suspend fun list(path: String): List<FileEntry> = withContext(Dispatchers.IO) {
        val s = share()
        val dir = inside(path).trimEnd('\\')
        if (dir.isNotEmpty() && !runCatching { s.folderExists(dir) }.getOrDefault(false)) throw ServerError(tr("There is no folder {1} there", (shareName + "/" + dir.replace('\\', '/')).trimEnd('/')))
        s.list(dir).filter { it.fileName != "." && it.fileName != ".." }.map { f ->
            val folder = f.fileAttributes and 0x10L != 0L
            FileEntry(f.fileName, (path.trim('/') + "/" + f.fileName).trim('/'), folder, f.endOfFile, f.lastWriteTime.toEpochMillis())
        }
    }
    override suspend fun open(path: String) = SmbRelay.address(this, inside(path)) to emptyMap<String, String>()

    /** Reads [length] bytes at [offset] of the file at [path] (inside the share) into [out]. */
    internal fun read(path: String, offset: Long, length: Long, out: java.io.OutputStream): Long {
        share().openFile(path, setOf(AccessMask.GENERIC_READ), null, setOf(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN, null).use { f ->
            val buf = ByteArray(256 * 1024); var at = offset; var left = length
            while (left > 0) {
                val n = f.read(buf, at, 0, minOf(buf.size.toLong(), left).toInt())
                if (n <= 0) break
                out.write(buf, 0, n); at += n; left -= n
            }
            return at - offset
        }
    }
    internal fun size(path: String): Long = share().getFileInformation(path).standardInformation.endOfFile

    companion object {
        // NTLM's MD4 isn't in every system's Java (Android's): Bouncy Castle's own is used.
        private val client by lazy { SMBClient(SmbConfig.builder().withSecurityProvider(com.hierynomus.security.bc.BCSecurityProvider()).withTimeout(30, TimeUnit.SECONDS).withSoTimeout(60, TimeUnit.SECONDS).build()) }
    }
}

/** Files of shares as web addresses on this device (127.0.0.1), each with a secret word: ranges, as players ask for them. */
// Bound to 127.0.0.1 by number: Android's loopback address is ::1, which the addresses given out don't reach.
object SmbRelay {
    private val word = java.util.UUID.randomUUID().toString().replace("-", "")
    private val files = ConcurrentHashMap<String, Pair<SmbFolders, String>>()
    private val server by lazy {
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).also { s ->
            Thread({ while (true) runCatching { val c = s.accept(); Thread({ serve(c) }, "smb-relay").apply { isDaemon = true; start() } } }, "smb-relay").apply { isDaemon = true; start() }
        }
    }
    fun address(of: SmbFolders, path: String): String {
        val id = java.util.UUID.nameUUIDFromBytes((System.identityHashCode(of).toString() + path).toByteArray()).toString().replace("-", "")
        files[id] = of to path
        val name = path.substringAfterLast('\\').let { n -> n.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c < '\u0080' && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') } }
        return "http://127.0.0.1:${server.localPort}/$word/$id/$name"
    }
    private fun serve(c: java.net.Socket) = c.use { k ->
        k.soTimeout = 60_000
        val input = k.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val line = input.readLine() ?: return
        val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val (method, target) = line.split(' ').let { it.getOrNull(0).orEmpty() to it.getOrNull(1).orEmpty() }
        val bits = target.trimStart('/').split('/')
        val out = java.io.BufferedOutputStream(k.getOutputStream(), 256 * 1024)
        fun answer(code: String, head: List<String>) { out.write(("HTTP/1.1 $code\r\n" + (head + "Connection: close").joinToString("") { "$it\r\n" } + "\r\n").toByteArray()); out.flush() }
        val file = if (bits.getOrNull(0) == word) files[bits.getOrNull(1)] else null
        if (file == null || (method != "GET" && method != "HEAD")) return answer("404 Not Found", listOf("Content-Length: 0"))
        val (share, path) = file
        val size = try { share.size(path) } catch (_: Throwable) { return answer("502 Bad Gateway", listOf("Content-Length: 0")) }
        val range = headers["range"]?.let { Regex("bytes=(\\d*)-(\\d*)").find(it) }
        val from = range?.groupValues?.get(1)?.toLongOrNull() ?: range?.groupValues?.get(2)?.toLongOrNull()?.let { size - it } ?: 0L
        val to = (range?.groupValues?.get(2)?.takeIf { range.groupValues[1].isNotEmpty() }?.toLongOrNull() ?: (size - 1)).coerceAtMost(size - 1)
        if (from >= size && size > 0) return answer("416 Range Not Satisfiable", listOf("Content-Range: bytes */$size", "Content-Length: 0"))
        val type = when (path.substringAfterLast('.').lowercase()) { "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; "avi" -> "video/x-msvideo"; "mov" -> "video/quicktime"; "ts", "m2ts" -> "video/mp2t"; "srt" -> "application/x-subrip"; "vtt" -> "text/vtt"; "ass", "ssa" -> "text/x-ssa"; else -> "application/octet-stream" }
        val head = listOf("Content-Type: $type", "Accept-Ranges: bytes", "Content-Length: ${to - from + 1}") + (if (range != null) listOf("Content-Range: bytes $from-$to/$size") else emptyList())
        answer(if (range != null) "206 Partial Content" else "200 OK", head)
        if (method == "GET") runCatching { share.read(path, from, to - from + 1, out); out.flush() }
    }
}
