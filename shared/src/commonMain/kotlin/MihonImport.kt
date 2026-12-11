package com.cinexdr

/**
 * What a Mihon backup (More → Settings → Data and storage → Create backup, a .tachibk) holds for reading. Its forks'
 * (Komikku, TachiyomiSY, J2K, Yōkai) are the same with more beside it, and Tachiyomi's older .proto.gz too. The file is
 * gzipped protobuf (Mihon's `Backup`):
 *  - 1   the manga: source (its id), url, title, cover (9), chapters (16), categories (17, by their order), history (104),
 *        favorite (100: in the library; others are kept only for their history)
 *  - 2   the categories: name (1), order (2)
 *  - 101 the sources: name (1), id (2), for those not installed here
 *  - 106 the lists of extensions: their address (1)
 * A chapter: url (1), name (2), read (4), last page read (6, from 0), number (9). History: the chapter's url (1), when (2).
 */
class MihonBackup(val manga: List<Manga>, val categories: List<String>, val sources: Map<String, String>, val repos: List<String>) {
    class Chapter(val url: String, val name: String, val read: Boolean, val lastPage: Int, val number: Float)
    class Manga(val source: String, val url: String, val title: String, val cover: String?, val favorite: Boolean, val added: Long,
        val chapters: List<Chapter>, /** Names of its categories. */ val categories: List<String>, /** Chapter url to when it was last read. */ val history: Map<String, Long>)
}

/** Null when [bytes] aren't a Mihon (or Tachiyomi) backup. */
fun parseMihonBackup(bytes: ByteArray): MihonBackup? = runCatching {
    val raw = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) gunzip(bytes) else bytes
    val root = Proto(raw)
    if (!root.valid) return null
    val categories = root.messages(2).map { c -> (c.string(1) ?: "") to c.long(2) }.filter { it.first.isNotBlank() }.sortedBy { it.second }
    val byOrder = categories.associate { it.second to it.first }
    val manga = root.messages(1).mapNotNull { m ->
        val url = m.string(2) ?: return@mapNotNull null
        val chapters = m.messages(16).mapNotNull { c ->
            MihonBackup.Chapter(c.string(1) ?: return@mapNotNull null, c.string(2) ?: "", c.bool(4), c.long(6).toInt(), c.float(9))
        }
        MihonBackup.Manga(m.long(1).toString(), url, m.string(3)?.ifBlank { null } ?: url, m.string(9)?.ifBlank { null },
            m.has(100).let { has -> !has || m.bool(100) }, m.long(13), chapters,
            m.longs(17).mapNotNull { byOrder[it] }.distinct(),
            m.messages(104).mapNotNull { h -> h.string(1)?.let { it to h.long(2) } }.toMap())
    }
    val sources = root.messages(101).associate { s -> s.long(2).toString() to (s.string(1) ?: "") }
    val repos = root.messages(106).mapNotNull { it.string(1)?.trim()?.trimEnd('/')?.ifEmpty { null } }
    if (manga.isEmpty() && repos.isEmpty()) null else MihonBackup(manga, categories.map { it.first }, sources, repos)
}.getOrNull()

/** A protobuf message, its fields by number as they came (a repeated one many times). */
internal class Proto(private val b: ByteArray, from: Int = 0, to: Int = b.size) {
    private class Field(val wire: Int, val value: Long, val start: Int, val end: Int)
    private val fields = HashMap<Int, MutableList<Field>>()
    var valid = true; private set

    init {
        var i = from
        fun varint(): Long {
            var v = 0L; var shift = 0
            while (true) {
                if (i >= to || shift > 63) throw IllegalArgumentException("Cut short")
                val x = b[i++].toInt() and 0xff
                v = v or ((x and 0x7f).toLong() shl shift)
                if (x < 0x80) return v
                shift += 7
            }
        }
        try {
            while (i < to) {
                val tag = varint()
                val n = (tag ushr 3).toInt(); val wire = (tag and 7).toInt()
                if (n <= 0) throw IllegalArgumentException("No field")
                val f = when (wire) {
                    0 -> Field(0, varint(), 0, 0)
                    1 -> { if (i + 8 > to) throw IllegalArgumentException("Cut short"); var v = 0L; for (k in 0 until 8) v = v or ((b[i + k].toLong() and 0xff) shl (8 * k)); i += 8; Field(1, v, 0, 0) }
                    2 -> { val len = varint(); if (len < 0 || i + len > to) throw IllegalArgumentException("Cut short"); val s = i; i += len.toInt(); Field(2, 0, s, i) }
                    5 -> { if (i + 4 > to) throw IllegalArgumentException("Cut short"); var v = 0L; for (k in 0 until 4) v = v or ((b[i + k].toLong() and 0xff) shl (8 * k)); i += 4; Field(5, v, 0, 0) }
                    else -> throw IllegalArgumentException("Wire $wire")
                }
                fields.getOrPut(n) { mutableListOf() } += f
            }
        } catch (_: IllegalArgumentException) { valid = false; fields.clear() }
    }

    fun has(n: Int) = fields[n] != null
    fun long(n: Int) = fields[n]?.lastOrNull()?.takeIf { it.wire != 2 }?.value ?: 0L
    fun bool(n: Int) = long(n) != 0L
    fun float(n: Int) = fields[n]?.lastOrNull()?.takeIf { it.wire == 5 }?.let { Float.fromBits(it.value.toInt()) } ?: 0f
    fun string(n: Int) = fields[n]?.lastOrNull()?.takeIf { it.wire == 2 }?.let { b.decodeToString(it.start, it.end) }
    fun messages(n: Int) = fields[n].orEmpty().filter { it.wire == 2 }.map { Proto(b, it.start, it.end) }.filter { it.valid }
    /** A repeated number: packed (as proto3 writes it) or one a field. */
    fun longs(n: Int): List<Long> = fields[n].orEmpty().flatMap { f ->
        if (f.wire != 2) listOf(f.value) else buildList {
            var i = f.start
            while (i < f.end) {
                var v = 0L; var shift = 0
                while (i < f.end) { val x = b[i++].toInt() and 0xff; v = v or ((x and 0x7f).toLong() shl shift); if (x < 0x80) break; shift += 7 }
                add(v)
            }
        }
    }
}

/** A gzip file's contents (RFC 1952, its deflate as RFC 1951), its members one after the other. Throws when it isn't one. */
fun gunzip(src: ByteArray): ByteArray {
    val out = Grow()
    var at = 0
    while (at + 18 <= src.size && src[at] == 0x1f.toByte() && src[at + 1] == 0x8b.toByte()) {
        require(src[at + 2] == 8.toByte()) { "Not deflate" }
        val flags = src[at + 3].toInt()
        var i = at + 10
        if (flags and 4 != 0) i += 2 + ((src[i].toInt() and 0xff) or ((src[i + 1].toInt() and 0xff) shl 8))
        if (flags and 8 != 0) { while (src[i] != 0.toByte()) i++; i++ }
        if (flags and 16 != 0) { while (src[i] != 0.toByte()) i++; i++ }
        if (flags and 2 != 0) i += 2
        val bits = Bits(src, i)
        inflate(bits, out)
        at = bits.byteEnd() + 8
    }
    require(out.size > 0 || at > 0) { "Not gzip" }
    return out.bytes()
}

private class Grow {
    var a = ByteArray(1 shl 16); var size = 0
    fun add(x: Int) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = x.toByte() }
    fun bytes() = a.copyOf(size)
}

private class Bits(val b: ByteArray, var i: Int) {
    private var buf = 0; private var n = 0
    fun bit(): Int { if (n == 0) { require(i < b.size) { "Cut short" }; buf = b[i++].toInt() and 0xff; n = 8 }; val x = buf and 1; buf = buf ushr 1; n--; return x }
    fun bits(count: Int): Int { var v = 0; for (k in 0 until count) v = v or (bit() shl k); return v }
    fun align() { n = 0 }
    fun byteEnd() = i
}

/** Canonical Huffman codes from their lengths, read a bit at a time. */
private class Huffman(lengths: IntArray) {
    val counts = IntArray(16); val symbols = IntArray(lengths.size)
    init {
        for (l in lengths) counts[l]++
        counts[0] = 0
        val offs = IntArray(16)
        for (k in 1 until 16) offs[k] = offs[k - 1] + counts[k - 1]
        for ((s, l) in lengths.withIndex()) if (l != 0) symbols[offs[l]++] = s
    }
    fun decode(r: Bits): Int {
        var code = 0; var first = 0; var index = 0
        for (len in 1 until 16) {
            code = code or r.bit()
            val count = counts[len]
            if (code - first < count) return symbols[index + code - first]
            index += count; first += count; first = first shl 1; code = code shl 1
        }
        throw IllegalArgumentException("Bad code")
    }
}

private val lengthBase = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
private val lengthExtra = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
private val distBase = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
private val distExtra = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
private val fixedLit by lazy { Huffman(IntArray(288) { when { it < 144 -> 8; it < 256 -> 9; it < 280 -> 7; else -> 8 } }) }
private val fixedDist by lazy { Huffman(IntArray(30) { 5 }) }
private val order = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

private fun inflate(r: Bits, out: Grow) {
    do {
        val last = r.bit()
        when (r.bits(2)) {
            0 -> {
                r.align()
                require(r.i + 4 <= r.b.size) { "Cut short" }
                val len = (r.b[r.i].toInt() and 0xff) or ((r.b[r.i + 1].toInt() and 0xff) shl 8)
                r.i += 4
                require(r.i + len <= r.b.size) { "Cut short" }
                for (k in 0 until len) out.add(r.b[r.i + k].toInt())
                r.i += len
            }
            1 -> block(r, out, fixedLit, fixedDist)
            2 -> {
                val hlit = r.bits(5) + 257; val hdist = r.bits(5) + 1; val hclen = r.bits(4) + 4
                val cl = IntArray(19)
                for (k in 0 until hclen) cl[order[k]] = r.bits(3)
                val codes = Huffman(cl)
                val lengths = IntArray(hlit + hdist)
                var k = 0
                while (k < lengths.size) {
                    val s = codes.decode(r)
                    when {
                        s < 16 -> lengths[k++] = s
                        s == 16 -> { require(k > 0) { "Bad lengths" }; val prev = lengths[k - 1]; repeat(3 + r.bits(2)) { lengths[k++] = prev } }
                        s == 17 -> k += 3 + r.bits(3)
                        else -> k += 11 + r.bits(7)
                    }
                }
                require(k == lengths.size) { "Bad lengths" }
                block(r, out, Huffman(lengths.copyOfRange(0, hlit)), Huffman(lengths.copyOfRange(hlit, hlit + hdist)))
            }
            else -> throw IllegalArgumentException("Bad block")
        }
    } while (last == 0)
}

private fun block(r: Bits, out: Grow, lit: Huffman, dist: Huffman) {
    while (true) {
        val s = lit.decode(r)
        when {
            s < 256 -> out.add(s)
            s == 256 -> return
            else -> {
                val li = s - 257
                require(li < 29) { "Bad length" }
                val len = lengthBase[li] + r.bits(lengthExtra[li])
                val di = dist.decode(r)
                require(di < 30) { "Bad distance" }
                val d = distBase[di] + r.bits(distExtra[di])
                require(d <= out.size) { "Too far back" }
                val from = out.size - d
                for (k in 0 until len) out.add(out.a[from + k].toInt())
            }
        }
    }
}
