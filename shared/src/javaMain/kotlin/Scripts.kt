package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.ids(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun quote(x: String) = JsonPrimitive(x).toString()

/** Runs scripts people add: in an engine of their own, with the web and nothing of this device. */
class Scripts(base: OkHttpClient) {
    private val client = base.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(40, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).dns(object : Dns {
        // A script has no business with this network's own machines.
        override fun lookup(hostname: String) = base.dns.lookup(hostname).filterNot { it.ofThisNetwork() }.ifEmpty { throw UnknownHostException("$hostname is of this network") }
    }).build()

    private val runner = ScriptRunner(Dispatchers.IO) { object : ScriptWorld {
        private val web = Web(client); private val pages = Pages()
        override suspend fun fetch(o: JsonObject) = web.fetch(o)
        override fun crypto(o: JsonObject) = Secrets.handle(o)
        override fun page(op: String, o: JsonObject) = pages.handle(op, o)
        override fun close() = web.close()
    } }
    /** What a Nuvio scraper answers: {"streams":[…]}, {"layout":[…]} or {"error":…}. */
    var heard by runner::heard
    var clearance by runner::clearance
    var captcha by runner::captcha
    suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long) = runner.sky(setup, code, call, timeoutMs)
    suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = runner.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)
}

/** Whether bytes read back as UTF-8 text, nothing lost. */
internal fun ByteArray.isText() = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(this)) }.isSuccess

private fun java.net.InetAddress.ofThisNetwork() = isLoopbackAddress || isSiteLocalAddress || isLinkLocalAddress || isAnyLocalAddress || (address.size == 16 && address[0].toInt() and 0xfe == 0xfc)

/** A body as a script asked for it: as base64 (a file), in a charset of its own (gbk), else as UTF-8. */
internal fun bodyText(bytes: ByteArray, how: String?, charset: String?): String = when {
    how == "base64" -> java.util.Base64.getEncoder().encodeToString(bytes)
    charset != null -> runCatching { String(bytes, java.nio.charset.Charset.forName(charset)) }.getOrElse { bytes.decodeToString() }
    else -> bytes.decodeToString()
}

/** A script's requests, with cookies that last as long as it runs. */
internal class Web(private val client: OkHttpClient) {
    private val cookies = HashMap<String, LinkedHashMap<String, String>>()
    private val calls = Collections.synchronizedSet(HashSet<okhttp3.Call>())
    @Volatile private var closed = false
    fun close() { closed = true; synchronized(calls) { calls.toList() }.forEach { it.cancel() } }

    suspend fun fetch(o: JsonObject): String = withContext(Dispatchers.IO) {
        try { go(o) } catch (e: CancellationException) { throw e } catch (t: Throwable) { buildJsonObject { put("__nuvioError", t.message ?: t.javaClass.simpleName) }.toString() }
    }
    private fun go(o: JsonObject): String {
        var url = o.s("url").orEmpty().toHttpUrlOrNull() ?: throw IOException("Not an address")
        var method = (o.s("method") ?: "GET").uppercase()
        var body = o.s("body")
        var bytes = o.s("bodyBase64")?.let { runCatching { kotlin.io.encoding.Base64.decode(it) }.getOrNull() }
        val headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.orEmpty().filter { !it.first.equals("accept-encoding", true) }
        val follow = o.s("follow") != "false"
        var hops = 0
        while (true) {
            if (closed) throw IOException("closed")
            // Written as a number, an address isn't looked up.
            if (Regex("[0-9.]+|.*:.*").matches(url.host) && java.net.InetAddress.getByName(url.host).ofThisNetwork()) throw IOException("${url.host} is of this network")
            // As Nuvio's: a form when a POST doesn't say, JSON for the others.
            val kind = (headers.firstOrNull { it.first.equals("content-type", true) }?.second ?: if (method == "POST") "application/x-www-form-urlencoded" else "application/json").toMediaTypeOrNull()
            val payload = if (method == "GET" || method == "HEAD") null else (bytes ?: (body ?: "").toByteArray()).toRequestBody(kind)
            val jar = synchronized(cookies) { cookies[url.host]?.entries?.joinToString("; ") { "${it.key}=${it.value}" } }
            val r = Request.Builder().url(url).method(method, payload).apply {
                headers.forEach { (k, v) -> runCatching { header(k, v) } }
                if (headers.none { it.first.equals("user-agent", true) }) header("User-Agent", AGENT)
                if (headers.none { it.first.equals("accept", true) }) header("Accept", "*/*")
                if (!jar.isNullOrEmpty() && headers.none { it.first.equals("cookie", true) }) header("Cookie", jar)
            }.build()
            val call = client.newCall(r); calls += call
            try {
                call.execute().use { a ->
                    synchronized(cookies) { okhttp3.Cookie.parseAll(a.request.url, a.headers).forEach { c -> cookies.getOrPut(url.host) { LinkedHashMap() }[c.name] = c.value } }
                    val next = a.header("Location")?.let { url.resolve(it) }
                    if (a.code in 300..399 && next != null && follow && hops < 6) { hops++; url = next; if (a.code in 301..303 && method != "HEAD") { method = "GET"; body = null; bytes = null }; return@use null }
                    val media = a.body.contentType()?.let { it.type == "video" || it.type == "audio" || "${it.type}/${it.subtype}" in setOf("application/octet-stream", "application/x-matroska", "application/zip") } == true
                    val most = if (media) 1 shl 20 else 8 shl 20
                    val raw = a.body.byteStream().let { s -> val b = java.io.ByteArrayOutputStream(); val part = ByteArray(16384); while (b.size() < most) { val n = s.read(part, 0, minOf(part.size, most - b.size())); if (n < 0) break; b.write(part, 0, n) }; b.toByteArray() }
                    return buildJsonObject {
                        put("ok", a.isSuccessful); put("status", a.code); put("statusText", a.message); put("url", url.toString()); put("redirected", hops > 0); put("body", bodyText(raw, o.s("as"), o.s("charset")))
                        // Bytes that aren't text are given as they are too, for arrayBuffer().
                        if (!raw.isText()) put("bodyBase64", kotlin.io.encoding.Base64.encode(raw))
                        putJsonObject("headers") { a.headers.names().forEach { n -> put(n.lowercase(), a.header(n)) } }
                    }.toString()
                }
            } finally { calls -= call }
        }
    }
    private companion object { const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36" }
}

/** Pages a script takes apart, as cheerio would. */
internal class Pages {
    private class Page(val doc: Document) {
        val nodes = HashMap<String, Element>(); private val names = IdentityHashMap<Element, String>()
        val found = HashMap<String, Set<Element>>()
        fun name(e: Element) = names.getOrPut(e) { "n${names.size + 1}".also { nodes[it] = e } }
        fun select(s: String): Set<Element> = found.getOrPut(s) { Collections.newSetFromMap(IdentityHashMap<Element, Boolean>()).apply { runCatching { addAll(doc.select(s)) } } }
    }
    private val pages = HashMap<String, Page>()
    private fun arr(x: List<String>) = JsonArray(x.map(::JsonPrimitive)).toString()

    fun handle(op: String, o: JsonObject): String {
        if (op == "load") { val id = "d${pages.size + 1}"; pages[id] = Page(Jsoup.parse(o.s("html").orEmpty()).apply { outputSettings().prettyPrint(false) }); return id }
        val p = pages[o.s("doc").orEmpty()]
        val nodes = o.ids("nodes")
        return when (op) {
            "query" -> {
                val c = o.s("context")?.ifEmpty { null }; val root = c?.let { p?.nodes?.get(it) }
                if (p == null || c != null && root == null) "[]"
                else arr(runCatching { (root ?: p.doc).select(o.s("selector").orEmpty()).filter { it !== root } }.getOrDefault(emptyList()).map(p::name))
            }
            "filter" -> if (p == null) "[]" else p.select(o.s("selector").orEmpty()).let { m -> arr(nodes.filter { n -> p.nodes[n]?.let { it in m } == true }) }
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
        fun add(e: Element?) { if (e != null && e !is Document && (set == null || e in set)) out += p.name(e) }
        for (id in ids) {
            val e = p.nodes[id] ?: continue
            when (kind) {
                "parent" -> add(e.parent())
                "parents" -> e.parents().forEach(::add)
                "closest" -> generateSequence(e) { it.parent() }.firstOrNull { it !is Document && (set == null || it in set) }?.let(::add)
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
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(x: String?): ByteArray { val t = x.orEmpty().filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }.let { if (it.length % 2 == 0) it else "0$it" }; return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
    private fun alg(x: String?) = x.orEmpty().uppercase().filter { it.isLetterOrDigit() }.takeIf { it in setOf("MD5", "SHA1", "SHA224", "SHA256", "SHA384", "SHA512") } ?: "SHA256"
    private fun digest(a: String) = MessageDigest.getInstance(if (a == "MD5") a else "SHA-" + a.removePrefix("SHA"))
    private fun mac(a: String, key: ByteArray) = Mac.getInstance("Hmac$a").apply { init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "Hmac$a")) }

    fun handle(o: JsonObject): String = try {
        when (val op = o.s("op")) {
            "digest" -> hex(digest(alg(o.s("alg"))).digest(bytes(o.s("data"))))
            "hmac" -> hex(mac(alg(o.s("alg")), bytes(o.s("key"))).doFinal(bytes(o.s("data"))))
            "pbkdf2" -> hex(pbkdf2(alg(o.s("alg")), bytes(o.s("pass")), bytes(o.s("salt")), o.s("iterations")?.toDoubleOrNull()?.toInt() ?: 1000, (o.s("bits")?.toDoubleOrNull()?.toInt() ?: 256) / 8))
            "aes_encrypt", "aes_decrypt" -> hex(aes(op == "aes_encrypt", o.s("mode").orEmpty().uppercase(), bytes(o.s("key")), bytes(o.s("iv")), bytes(o.s("data"))))
            "random" -> hex(ByteArray((o.s("bytes")?.toDoubleOrNull()?.toInt() ?: 0).coerceIn(0, 65536)).also { SecureRandom().nextBytes(it) })
            else -> "__NUVIO_ERR__unsupported crypto op: $op"
        }
    } catch (t: Throwable) { "__NUVIO_ERR__${t.message}" }

    private fun pbkdf2(a: String, pass: ByteArray, salt: ByteArray, rounds: Int, want: Int): ByteArray {
        val m = mac(a, pass); val out = java.io.ByteArrayOutputStream(); var block = 1
        while (out.size() < want) {
            var u = m.doFinal(salt + byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte())); val t = u.copyOf()
            repeat(rounds - 1) { u = m.doFinal(u); for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte() }
            out.write(t); block++
        }
        return out.toByteArray().copyOf(want)
    }
    private fun aes(encrypt: Boolean, mode: String, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val how = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE; val k = SecretKeySpec(key, "AES")
        val pad = if ("NOPADDING" in mode) "NoPadding" else "PKCS5Padding"
        return when {
            "GCM" in mode -> Cipher.getInstance("AES/GCM/NoPadding").apply { init(how, k, GCMParameterSpec(128, if (iv.isEmpty()) ByteArray(12) else iv)) }
            "CTR" in mode -> Cipher.getInstance("AES/CTR/NoPadding").apply { init(how, k, IvParameterSpec(iv.copyOf(16))) }
            "ECB" in mode -> Cipher.getInstance("AES/ECB/$pad").apply { init(how, k) }
            else -> Cipher.getInstance("AES/CBC/$pad").apply { init(how, k, IvParameterSpec(iv.copyOf(16))) }
        }.doFinal(data)
    }
}
