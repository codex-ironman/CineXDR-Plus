@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import platform.CoreCrypto.*
import platform.Foundation.*
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.ids(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
/** An element itself, rather than one like it. */
private class Same(val e: Element) { override fun equals(other: Any?) = other is Same && other.e === e; override fun hashCode() = e.tagName().hashCode() }

internal fun scripts() = ScriptRunner(Dispatchers.Default) { object : ScriptWorld {
    private val web = Web(); private val pages = Pages()
    override suspend fun fetch(o: JsonObject) = web.fetch(o)
    override fun crypto(o: JsonObject) = Secrets.handle(o)
    override fun page(op: String, o: JsonObject) = pages.handle(op, o)
    override fun close() = web.close()
} }

/** Written as a number, or by a name only this network knows: a script has no business there. */
internal fun ofThisNetwork(host: String): Boolean {
    val h = host.lowercase().trim('[', ']')
    if (h == "localhost" || h.endsWith(".local") || h.endsWith(".localhost") || '.' !in h && ':' !in h) return true
    if (':' in h) return h == "::1" || h == "::" || h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb") || h.startsWith("fc") || h.startsWith("fd") || "127.0.0.1" in h
    val p = h.split('.').map { it.toIntOrNull() ?: return false }
    if (p.size != 4) return true
    return p[0] == 0 || p[0] == 10 || p[0] == 127 || p[0] == 169 && p[1] == 254 || p[0] == 172 && p[1] in 16..31 || p[0] == 192 && p[1] == 168
}

/** A body as a script asked for it: as base64 (a file), else as UTF-8 (a charset of its own, gbk, isn't read here yet). */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
internal fun bodyText(bytes: ByteArray, how: String?): String = if (how == "base64") kotlin.io.encoding.Base64.encode(bytes) else bytes.decodeToString()

/** A script's requests, with cookies that last as long as it runs. */
internal class Web {
    private val cookies = HashMap<String, LinkedHashMap<String, String>>()
    private val lock = NSLock(); private var closed = false
    fun close() { closed = true }
    suspend fun fetch(o: JsonObject): String = try { go(o) } catch (e: CancellationException) { throw e } catch (t: Throwable) { buildJsonObject { put("__nuvioError", t.message ?: "failed") }.toString() }
    private suspend fun go(o: JsonObject): String {
        var url = o.s("url").orEmpty(); var method = (o.s("method") ?: "GET").uppercase(); var body = o.s("body")
        var bytes = o.s("bodyBase64")?.let { runCatching { kotlin.io.encoding.Base64.decode(it) }.getOrNull() }
        val headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.orEmpty().filter { !it.first.equals("accept-encoding", true) }
        val follow = o.s("follow") != "false"; var hops = 0
        while (true) {
            if (closed) throw NetError("closed")
            val u = NSURL.URLWithString(url)?.takeIf { it.scheme?.lowercase() in setOf("http", "https") } ?: throw NetError("Not an address")
            val host = u.host.orEmpty()
            if (ofThisNetwork(host)) throw NetError("$host is of this network")
            lock.lock(); val jar = cookies[host]?.entries?.joinToString("; ") { "${it.key}=${it.value}" }; lock.unlock()
            val all = LinkedHashMap<String, String>(); headers.forEach { (k, v) -> all[k] = v }
            if (headers.none { it.first.equals("user-agent", true) }) all["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
            if (headers.none { it.first.equals("accept", true) }) all["Accept"] = "*/*"
            if (!jar.isNullOrEmpty() && headers.none { it.first.equals("cookie", true) }) all["Cookie"] = jar
            // As Nuvio's: a form when a POST doesn't say, JSON for the others.
            if (method != "GET" && method != "HEAD" && headers.none { it.first.equals("content-type", true) }) all["Content-Type"] = if (method == "POST") "application/x-www-form-urlencoded" else "application/json"
            val b = okio.Buffer(); var code = 0; var got: Map<String, String> = emptyMap(); var most = 8L shl 20
            Net.stream(Net.request(url, all, method, if (method == "GET" || method == "HEAD") null else bytes ?: (body ?: "").encodeToByteArray(), 40.0), { c, h ->
                code = c; got = h
                val type = h["content-type"].orEmpty().substringBefore(';').trim().lowercase()
                if (type.startsWith("video/") || type.startsWith("audio/") || type in setOf("application/octet-stream", "application/x-matroska")) most = 1L shl 20
                true
            }, follow = false) { x -> b.write(x); b.size < most }
            got["set-cookie"]?.let { c -> lock.lock(); Regex("(?:^|,\\s*)([^=;,\\s]+)=([^;,]*)").findAll(c.replace(Regex("(?i)expires=[^;]*"), "")).forEach { m -> cookies.getOrPut(host) { LinkedHashMap() }[m.groupValues[1]] = m.groupValues[2] }; lock.unlock() }
            val next = got["location"]?.let { NSURL.URLWithString(it, relativeToURL = u)?.absoluteString }
            if (code in 300..399 && next != null && follow && hops < 6) { hops++; url = next; if (code in 301..303 && method != "HEAD") { method = "GET"; body = null; bytes = null }; continue }
            return buildJsonObject {
                put("ok", code in 200..299); put("status", code); put("statusText", ""); put("url", url); put("redirected", hops > 0)
                val raw = b.readByteArray().let { if (it.size > most) it.copyOf(most.toInt()) else it }
                put("body", bodyText(raw, o.s("as")))
                // Bytes that aren't text are given as they are too, for arrayBuffer().
                if (!raw.isText()) put("bodyBase64", kotlin.io.encoding.Base64.encode(raw))
                putJsonObject("headers") { got.forEach { (k, v) -> put(k, v) } }
            }.toString()
        }
    }
}

/** Whether bytes read back as UTF-8 text, nothing lost. */
internal fun ByteArray.isText() = runCatching { decodeToString(throwOnInvalidSequence = true) }.isSuccess

/** Pages a script takes apart, as cheerio would. */
internal class Pages {
    private class Page(val doc: Document) {
        val nodes = HashMap<String, Element>(); private val names = HashMap<Same, String>()
        val found = HashMap<String, Set<Same>>()
        fun name(e: Element) = names.getOrPut(Same(e)) { "n${names.size + 1}".also { nodes[it] = e } }
        fun select(s: String): Set<Same> = found.getOrPut(s) { HashSet<Same>().apply { runCatching { doc.select(s).forEach { add(Same(it)) } } } }
    }
    private val pages = HashMap<String, Page>()
    private fun arr(x: List<String>) = JsonArray(x.map(::JsonPrimitive)).toString()

    fun handle(op: String, o: JsonObject): String {
        if (op == "load") { val id = "d${pages.size + 1}"; pages[id] = Page(Ksoup.parse(o.s("html").orEmpty()).apply { outputSettings().prettyPrint(false) }); return id }
        val p = pages[o.s("doc").orEmpty()]
        val nodes = o.ids("nodes")
        return when (op) {
            "query" -> {
                val c = o.s("context")?.ifEmpty { null }; val root = c?.let { p?.nodes?.get(it) }
                if (p == null || c != null && root == null) "[]"
                else arr(runCatching { (root ?: p.doc).select(o.s("selector").orEmpty()).filter { it !== root } }.getOrDefault(emptyList()).map(p::name))
            }
            "filter" -> if (p == null) "[]" else p.select(o.s("selector").orEmpty()).let { m -> arr(nodes.filter { n -> p.nodes[n]?.let { Same(it) in m } == true }) }
            "relation" -> if (p == null) "[]" else relation(p, nodes, o.s("kind").orEmpty(), o.s("selector"))
            "describe" -> buildJsonArray { nodes.forEach { n -> p?.nodes?.get(n)?.let { e -> addJsonObject { put("id", n); put("tag", e.tagName()); put("text", e.wholeText()); putJsonObject("attrs") { e.attributes().forEach { a -> put(a.key, a.value) } } } } } }.toString()
            "tag" -> arr(nodes.map { p?.nodes?.get(it)?.tagName().orEmpty() })
            "text" -> if (p == null) "" else if (nodes.isEmpty()) p.doc.body().wholeText() else nodes.joinToString("") { p.nodes[it]?.wholeText().orEmpty() }
            "html" -> o.s("node").orEmpty().let { n -> if (p == null) "" else if (n.isEmpty()) p.doc.outerHtml() else p.nodes[n]?.html().orEmpty() }
            "attr" -> p?.nodes?.get(o.s("node").orEmpty())?.let { e -> e.attr(o.s("name").orEmpty()) }.orEmpty()
            "outer" -> o.s("node").orEmpty().let { n -> if (p == null) "" else if (n.isEmpty()) p.doc.outerHtml() else p.nodes[n]?.outerHtml().orEmpty() }
            else -> ""
        }
    }
    private fun relation(p: Page, ids: List<String>, kind: String, selector: String?): String {
        val set = selector?.ifEmpty { null }?.let(p::select)
        val out = LinkedHashSet<String>(); val places = ArrayList<String>()
        fun add(e: Element?) { if (e != null && e !is Document && (set == null || Same(e) in set)) out += p.name(e) }
        for (id in ids) {
            val e = p.nodes[id] ?: continue
            when (kind) {
                "parent" -> add(e.parent())
                "parents" -> e.parents().forEach(::add)
                "closest" -> generateSequence(e) { it.parent() }.firstOrNull { it !is Document && (set == null || Same(it) in set) }?.let(::add)
                "children" -> e.children().forEach(::add)
                "next" -> add(e.nextElementSibling())
                "nextAll" -> generateSequence(e.nextElementSibling()) { it.nextElementSibling() }.forEach(::add)
                "prev" -> add(e.previousElementSibling())
                "prevAll" -> generateSequence(e.previousElementSibling()) { it.previousElementSibling() }.forEach(::add)
                "siblings" -> e.parent()?.children()?.filter { it !== e }?.forEach(::add)
                "index" -> places += (e.parent()?.children()?.indexOfFirst { it === e } ?: -1).toString()
            }
        }
        return arr(if (kind == "index") places else out.toList())
    }
}

internal object Secrets {
    private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    private fun bytes(x: String?): ByteArray { val t = x.orEmpty().filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }.let { if (it.length % 2 == 0) it else "0$it" }; return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
    private fun alg(x: String?) = x.orEmpty().uppercase().filter { it.isLetterOrDigit() }.takeIf { it in sizes } ?: "SHA256"
    private val sizes = mapOf("MD5" to 16, "SHA1" to 20, "SHA224" to 28, "SHA256" to 32, "SHA384" to 48, "SHA512" to 64)
    private fun <R> ByteArray.at(f: (CPointer<ByteVar>) -> R): R = (if (isEmpty()) ByteArray(1) else this).usePinned { f(it.addressOf(0)) }
    private fun digest(a: String, b: ByteArray): ByteArray { val out = UByteArray(sizes.getValue(a)); val n = b.size.toUInt(); out.usePinned { o -> b.at { p -> val t = o.addressOf(0); @Suppress("DEPRECATION") when (a) { "MD5" -> CC_MD5(p, n, t); "SHA1" -> CC_SHA1(p, n, t); "SHA224" -> CC_SHA224(p, n, t); "SHA384" -> CC_SHA384(p, n, t); "SHA512" -> CC_SHA512(p, n, t); else -> CC_SHA256(p, n, t) } } }; return out.asByteArray() }
    private fun mac(a: String, key: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(sizes.getValue(a)); val how = when (a) { "MD5" -> kCCHmacAlgMD5; "SHA1" -> kCCHmacAlgSHA1; "SHA224" -> kCCHmacAlgSHA224; "SHA384" -> kCCHmacAlgSHA384; "SHA512" -> kCCHmacAlgSHA512; else -> kCCHmacAlgSHA256 }
        out.usePinned { o -> key.at { k -> b.at { p -> CCHmac(how, k, key.size.convert(), p, b.size.convert(), o.addressOf(0)) } } }; return out
    }
    fun handle(o: JsonObject): String = try {
        when (val op = o.s("op")) {
            "digest" -> hex(digest(alg(o.s("alg")), bytes(o.s("data"))))
            "hmac" -> hex(mac(alg(o.s("alg")), bytes(o.s("key")), bytes(o.s("data"))))
            "pbkdf2" -> hex(pbkdf2(alg(o.s("alg")), bytes(o.s("pass")), bytes(o.s("salt")), o.s("iterations")?.toDoubleOrNull()?.toInt() ?: 1000, (o.s("bits")?.toDoubleOrNull()?.toInt() ?: 256) / 8))
            "aes_encrypt", "aes_decrypt" -> hex(aes(op == "aes_encrypt", o.s("mode").orEmpty().uppercase(), bytes(o.s("key")), bytes(o.s("iv")), bytes(o.s("data"))))
            "random" -> { val n = (o.s("bytes")?.toDoubleOrNull()?.toInt() ?: 0).coerceIn(0, 65536); val b = ByteArray(n); if (n > 0) b.usePinned { SecRandomCopyBytes(kSecRandomDefault, n.convert(), it.addressOf(0)) }; hex(b) }
            else -> "__NUVIO_ERR__unsupported crypto op: $op"
        }
    } catch (t: Throwable) { "__NUVIO_ERR__${t.message}" }
    private fun pbkdf2(a: String, pass: ByteArray, salt: ByteArray, rounds: Int, want: Int): ByteArray {
        val out = okio.Buffer(); var block = 1
        while (out.size < want) {
            var u = mac(a, pass, salt + byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte())); val t = u.copyOf()
            repeat(rounds - 1) { u = mac(a, pass, u); for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte() }
            out.write(t); block++
        }
        return out.readByteArray().copyOf(want)
    }
    private fun aes(encrypt: Boolean, mode: String, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        if (key.size !in setOf(16, 24, 32)) error("Invalid AES key length: ${key.size} bytes")
        if ("GCM" in mode) { val n = if (iv.isEmpty()) ByteArray(12) else iv; require(n.size == 12) { "nonce" }; return if (encrypt) Gcm(key).seal(n, data) else Gcm(key).open(n, data) ?: error("Tag mismatch") }
        fun run(op: UInt, options: UInt, input: ByteArray, iv: ByteArray?): ByteArray {
            val out = ByteArray(input.size + 16); val v = iv ?: ByteArray(16)
            return memScoped {
                val n = alloc<platform.posix.size_tVar>()
                val s = out.usePinned { o -> key.at { k -> v.at { i -> input.at { p -> CCCrypt(op, kCCAlgorithmAES, options, k, key.size.convert(), i, p, input.size.convert(), o.addressOf(0), out.size.convert(), n.ptr) } } } }
                if (s != kCCSuccess) error("AES failed ($s)")
                out.copyOf(n.value.toInt())
            }
        }
        val pad = if ("NOPADDING" in mode) 0u else kCCOptionPKCS7Padding
        return when {
            "CTR" in mode -> {
                val c = iv.copyOf(16); val blocks = (data.size + 15) / 16; val stream = ByteArray(blocks * 16)
                for (b in 0 until blocks) { c.copyInto(stream, b * 16); var i = 15; while (i >= 0) { c[i]++; if (c[i] != 0.toByte()) break; i-- } }
                val k = if (blocks == 0) stream else run(kCCEncrypt, kCCOptionECBMode, stream, null)
                ByteArray(data.size) { (data[it].toInt() xor k[it].toInt()).toByte() }
            }
            "ECB" in mode -> run(if (encrypt) kCCEncrypt else kCCDecrypt, kCCOptionECBMode or pad, data, null)
            else -> run(if (encrypt) kCCEncrypt else kCCDecrypt, pad, data, iv.copyOf(16))
        }
    }
}
