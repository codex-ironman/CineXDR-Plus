// As Aniyomi's (Apache-2.0), without its torrent server: a magnet is read for its hash, name and trackers, a .torrent
// file for its files. CineXDR+ plays what comes of it through its own torrents (debrid or TorrServer).
package eu.kanade.tachiyomi.torrentutils

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.torrentutils.model.DeadTorrentException
import eu.kanade.tachiyomi.torrentutils.model.TorrentFile
import eu.kanade.tachiyomi.torrentutils.model.TorrentInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.injectLazy
import java.net.URLDecoder
import java.security.MessageDigest

object TorrentUtils {
    private val network: NetworkHelper by injectLazy()

    suspend fun getTorrentInfo(url: String, title: String): TorrentInfo = withContext(Dispatchers.IO) {
        if (url.startsWith("magnet")) fromMagnet(url, title)
        else network.client.newCall(GET(url)).execute().use { r -> if (!r.isSuccessful) throw DeadTorrentException(); fromFile(r.body.bytes(), title) }
    }

    @Deprecated("For extensions made for forks where it wasn't suspending", level = DeprecationLevel.HIDDEN)
    @JvmName("getTorrentInfo")
    fun blockingShimForGetTorrentInfo(url: String, title: String): TorrentInfo = runBlocking { getTorrentInfo(url, title) }

    private fun fromMagnet(url: String, title: String): TorrentInfo {
        val params = url.substringAfter('?').split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to URLDecoder.decode(it[1], "UTF-8") } }
        val hash = params.firstOrNull { it.first == "xt" && it.second.startsWith("urn:btih:") }?.second?.removePrefix("urn:btih:")?.lowercase() ?: throw DeadTorrentException()
        val trackers = params.filter { it.first == "tr" }.map { it.second }
        val name = params.firstOrNull { it.first == "dn" }?.second ?: title
        return TorrentInfo(title.ifEmpty { name }, listOf(TorrentFile(name, 0, -1, hash, trackers)), hash, -1, trackers)
    }

    /** A .torrent file (bencoded): its info's hash and files. */
    private fun fromFile(bytes: ByteArray, title: String): TorrentInfo {
        var at = 0
        var infoStart = -1; var infoEnd = -1
        fun ByteArray.indexOf(b: Byte, from: Int): Int { for (i in from until size) if (this[i] == b) return i; return -1 }
        fun read(depth: Int, key: String?): Any? {
            val c = bytes[at].toInt().toChar()
            return when {
                c == 'i' -> { val e = bytes.indexOf('e'.code.toByte(), at); val n = String(bytes, at + 1, e - at - 1).toLong(); at = e + 1; n }
                c == 'l' -> { at++; val l = ArrayList<Any?>(); while (bytes[at] != 'e'.code.toByte()) l += read(depth + 1, null); at++; l }
                c == 'd' -> {
                    val start = at; at++
                    val m = LinkedHashMap<String, Any?>()
                    while (bytes[at] != 'e'.code.toByte()) { val k = String(read(depth + 1, null) as ByteArray); m[k] = read(depth + 1, k) }
                    at++
                    if (depth == 1 && key == "info") { infoStart = start; infoEnd = at }
                    m
                }
                else -> { val colon = bytes.indexOf(':'.code.toByte(), at); val n = String(bytes, at, colon - at).toInt(); val s = bytes.copyOfRange(colon + 1, colon + 1 + n); at = colon + 1 + n; s }
            }
        }
        @Suppress("UNCHECKED_CAST") val root = read(0, null) as? Map<String, Any?> ?: throw DeadTorrentException()
        if (infoStart < 0) throw DeadTorrentException()
        val hash = MessageDigest.getInstance("SHA-1").digest(bytes.copyOfRange(infoStart, infoEnd)).joinToString("") { "%02x".format(it) }
        @Suppress("UNCHECKED_CAST") val info = root["info"] as Map<String, Any?>
        val name = (info["name"] as? ByteArray)?.decodeToString() ?: title
        val trackers = listOfNotNull((root["announce"] as? ByteArray)?.decodeToString()) +
            (root["announce-list"] as? List<*>).orEmpty().flatMap { (it as? List<*>).orEmpty() }.mapNotNull { (it as? ByteArray)?.decodeToString() }
        val files = (info["files"] as? List<*>)?.mapIndexedNotNull { i, f ->
            @Suppress("UNCHECKED_CAST") val m = f as? Map<String, Any?> ?: return@mapIndexedNotNull null
            val path = (m["path"] as? List<*>).orEmpty().mapNotNull { (it as? ByteArray)?.decodeToString() }.joinToString("/")
            TorrentFile("$name/$path", i, (m["length"] as? Long) ?: -1, hash, trackers.distinct())
        } ?: listOf(TorrentFile(name, 0, (info["length"] as? Long) ?: -1, hash, trackers.distinct()))
        return TorrentInfo(title.ifEmpty { name }, files, hash, files.sumOf { it.size.coerceAtLeast(0) }, trackers.distinct())
    }
}
