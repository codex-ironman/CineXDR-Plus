package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A QR code of [text]: true is dark. Bytes, middling error correction, up to some 210 letters. */
fun qr(text: String): Array<BooleanArray> {
    val data = text.encodeToByteArray()
    val perBlock = intArrayOf(0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26); val blocksOf = intArrayOf(0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)
    fun raw(v: Int): Int { var n = (16 * v + 128) * v + 64; if (v >= 2) { val a = v / 7 + 2; n -= (25 * a - 10) * a - 55; if (v >= 7) n -= 36 }; return n / 8 }
    val v = (1..10).first { val bits = 4 + (if (it < 10) 8 else 16) + data.size * 8; bits <= (raw(it) - perBlock[it] * blocksOf[it]) * 8 }
    val room = raw(v) - perBlock[v] * blocksOf[v]
    val bits = ArrayList<Boolean>()
    fun put(value: Int, n: Int) { for (i in n - 1 downTo 0) bits += (value shr i) and 1 == 1 }
    put(4, 4); put(data.size, if (v < 10) 8 else 16); for (b in data) put(b.toInt() and 0xff, 8)
    put(0, minOf(4, room * 8 - bits.size)); while (bits.size % 8 != 0) bits += false
    var pad = 0xEC; while (bits.size < room * 8) { put(pad, 8); pad = pad xor (0xEC xor 0x11) }
    val bytes = IntArray(room) { i -> (0 until 8).fold(0) { a, j -> (a shl 1) or (if (bits[i * 8 + j]) 1 else 0) } }
    // Error correction, block by block.
    fun mul(x: Int, y: Int): Int { var z = 0; for (i in 7 downTo 0) { z = (z shl 1) xor ((z ushr 7) * 0x11D); z = z xor (((y ushr i) and 1) * x) }; return z }
    val ecc = perBlock[v]; val blocks = blocksOf[v]
    val div = IntArray(ecc).also { it[ecc - 1] = 1; var root = 1; repeat(ecc) { _ -> for (j in 0 until ecc) { it[j] = mul(it[j], root); if (j + 1 < ecc) it[j] = it[j] xor it[j + 1] }; root = mul(root, 2) } }
    val short = blocks - raw(v) % blocks; val shortLen = raw(v) / blocks
    var at = 0
    val parts = (0 until blocks).map { b ->
        val d = bytes.copyOfRange(at, at + shortLen - ecc + (if (b < short) 0 else 1)); at += d.size
        val rest = IntArray(ecc)
        for (x in d) { val f = x xor rest[0]; rest.copyInto(rest, 0, 1); rest[ecc - 1] = 0; for (j in 0 until ecc) rest[j] = rest[j] xor mul(div[j], f) }
        d to rest
    }
    val out = ArrayList<Int>()
    for (i in 0..shortLen - ecc) for ((d, _) in parts) if (i < d.size) out += d[i]
    for (i in 0 until ecc) for ((_, r) in parts) out += r[i]
    // The picture.
    val n = v * 4 + 17
    val m = Array(n) { BooleanArray(n) }; val fixed = Array(n) { BooleanArray(n) }
    fun set(x: Int, y: Int, on: Boolean) { m[y][x] = on; fixed[y][x] = true }
    for (i in 0 until n) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
    for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) for (dy in -4..4) for (dx in -4..4) { val x = cx + dx; val y = cy + dy; val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)); if (x in 0 until n && y in 0 until n) set(x, y, d != 2 && d != 4) }
    if (v >= 2) {
        val a = v / 7 + 2; val step = (v * 8 + a * 3 + 5) / (a * 4 - 4) * 2
        val places = listOf(6) + (a - 2 downTo 0).map { n - 7 - it * step }
        for ((i, x) in places.withIndex()) for ((j, y) in places.withIndex()) if (!(i == 0 && j == 0 || i == 0 && j == a - 1 || i == a - 1 && j == 0))
            for (dy in -2..2) for (dx in -2..2) set(x + dx, y + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
    }
    fun format(mask: Int) {
        val f = mask; var r = f; repeat(10) { r = (r shl 1) xor ((r ushr 9) * 0x537 ) }
        val b = ((f shl 10) or r) xor 0x5412
        fun bit(i: Int) = (b ushr i) and 1 == 1
        for (i in 0..5) set(8, i, bit(i)); set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8)); for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(n - 1 - i, 8, bit(i)); for (i in 8..14) set(8, n - 15 + i, bit(i)); set(8, n - 8, true)
    }
    format(0)
    if (v >= 7) { var r = v; repeat(12) { r = (r shl 1) xor ((r ushr 11) * 0x1F25) }; val b = (v shl 12) or r; for (i in 0 until 18) { val on = (b ushr i) and 1 == 1; set(n - 11 + i % 3, i / 3, on); set(i / 3, n - 11 + i % 3, on) } }
    var i = 0; var right = n - 1
    while (right >= 1) {
        if (right == 6) right = 5
        for (vert in 0 until n) for (j in 0..1) { val x = right - j; val up = (right + 1) and 2 == 0; val y = if (up) n - 1 - vert else vert; if (!fixed[y][x] && i < out.size * 8) { m[y][x] = (out[i ushr 3] ushr (7 - (i and 7))) and 1 == 1; i++ } }
        right -= 2
    }
    // The mask that leaves the fewest long runs.
    fun masked(k: Int) = Array(n) { y -> BooleanArray(n) { x -> m[y][x] != (!fixed[y][x] && when (k) { 0 -> (x + y) % 2; 1 -> y % 2; 2 -> x % 3; 3 -> (x + y) % 3; 4 -> (x / 3 + y / 2) % 2; 5 -> x * y % 2 + x * y % 3; 6 -> (x * y % 2 + x * y % 3) % 2; else -> ((x + y) % 2 + x * y % 3) % 2 } == 0) } }
    fun cost(p: Array<BooleanArray>): Int {
        var c = 0
        for (s in 0..1) for (a in 0 until n) { var run = 1; for (b in 1 until n) { val same = if (s == 0) p[a][b] == p[a][b - 1] else p[b][a] == p[b - 1][a]; if (same) { run++; if (run == 5) c += 3 else if (run > 5) c++ } else run = 1 } }
        for (y in 1 until n) for (x in 1 until n) if (p[y][x] == p[y - 1][x] && p[y][x] == p[y][x - 1] && p[y][x] == p[y - 1][x - 1]) c += 3
        return c
    }
    val best = (0..7).minBy { format(it); cost(masked(it)) }
    format(best)
    return masked(best)
}

@Composable
fun QrPicture(text: String, size: Dp, modifier: Modifier = Modifier) {
    val m = remember(text) { qr(text) }
    Box(modifier.size(size).background(Color.White, RoundedCornerShape(16.dp)).padding(14.dp).drawBehind {
        // Whole pixels, so no line runs between the squares.
        val cell = kotlin.math.floor(this.size.minDimension / m.size).coerceAtLeast(1f); val off = kotlin.math.floor((this.size.minDimension - cell * m.size) / 2)
        for (y in m.indices) {
            // A line of squares in one piece.
            var x = 0
            while (x < m.size) { if (!m[y][x]) { x++; continue }; val from = x; while (x < m.size && m[y][x]) x++; drawRect(Color.Black, Offset(off + from * cell, off + y * cell), Size((x - from) * cell, cell + .5f)) }
        }
    })
}

/** A page to open on a phone, as a television has nothing to open it with. */
@Composable
fun BoxScope.LinkPanel(title: String, url: String, onOpen: (() -> Boolean)? = null, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Column(Modifier.align(Alignment.Center).width(320.dp).background(Ink.panel, RoundedCornerShape(26.dp)).padding(26.dp).keepsFocus(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Txt(title, type.title.copy(textAlign = TextAlign.Center), maxLines = 2)
        QrPicture(url, 200.dp)
        Txt(tr("Scan it with a phone, or open\n{1}", url.removePrefix("https://")), type.small.copy(textAlign = TextAlign.Center), maxLines = 3)
        // Where nothing here opens pages, the code is the way.
        var none by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onOpen != null && !none) Button(tr("Open here"), look = Look.Primary, modifier = Modifier.focusRequester(first)) { if (onOpen()) onClose() else { none = true; store.notice = tr("There is no browser here: scan it with a phone") } }
            Button(tr("Close"), look = if (onOpen != null && !none) Look.Quiet else Look.Primary, modifier = if (onOpen == null || none) Modifier.focusRequester(first) else Modifier, onClick = onClose)
        }
        LaunchedEffect(none) { if (none) first.take() }
    }
}
