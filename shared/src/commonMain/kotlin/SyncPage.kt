package com.cinexdr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A code shown for a new device: its digits, how many devices there were then, and till when. */
private data class Offered(val digits: String, val were: Int, val until: Long)

fun ago(ms: Long): String = when { ms < 60_000 -> tr("just now"); ms < 3_600_000 -> tr("{1} min ago", ms / 60_000); ms < 86_400_000 -> tr("{1} h ago", ms / 3_600_000); else -> (ms / 86_400_000).let { if (it == 1L) "yesterday" else tr("{1} days ago", it) } }

/** What kind of device it is, by the words its app puts first in its name. */
private fun deviceIcon(name: String) = when {
    "TV" in name -> Icons.tv
    name.startsWith("Mac") || name.startsWith("Windows") || name.startsWith("Linux") -> Icons.laptop
    name.startsWith("Android") || name.startsWith("iPhone") || name.startsWith("iPad") -> Icons.phone
    else -> Icons.cloud
}

/** A line of dashes around it: a place for something still to come. */
private fun Modifier.dashed(color: Color, radius: Dp) = drawBehind {
    drawRoundRect(color, cornerRadius = CornerRadius(radius.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
}

/** A box of the page: round, raised, its parts apart. */
@Composable
private fun SyncCard(modifier: Modifier = Modifier, ground: Brush = SolidColor(Ink.raised), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(ground, RoundedCornerShape(24.dp)).padding(20.dp), Arrangement.spacedBy(14.dp), content = content)

/** One way of two or more, side by side in one bar. */
@Composable
private fun Ways(options: List<String>, chosen: Int, pick: (Int) -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().background(Ink.base, RoundedCornerShape(24.dp)).padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        options.forEachIndexed { i, o -> val on = i == chosen
            Box(Modifier.weight(1f).pressable(20.dp) { pick(i) }.background(if (on) Ink.line else Color.Transparent, RoundedCornerShape(20.dp)).heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 8.dp), Alignment.Center) {
                Txt(o, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center), maxLines = 2)
            }
        }
    }
}

/** A phone, a computer and a television, joined. */
@Composable
private fun Linked(modifier: Modifier = Modifier) {
    val c = Ink.pandan
    Canvas(modifier.size(234.dp, 56.dp)) {
        fun d(x: Number) = x.toFloat().dp.toPx()
        val line = Stroke(d(2), cap = StrokeCap.Round); val mid = size.height / 2
        fun dashes(from: Float) = drawLine(c, Offset(from, mid), Offset(from + d(28), mid), d(2), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(d(4), d(5))))
        drawRoundRect(c, Offset(0f, mid - d(22)), Size(d(26), d(44)), CornerRadius(d(6)), style = line)
        dashes(d(34))
        val lx = d(70); drawRoundRect(c, Offset(lx + d(4), mid - d(18)), Size(d(48), d(32)), CornerRadius(d(4)), style = line)
        drawLine(c, Offset(lx, mid + d(18)), Offset(lx + d(56), mid + d(18)), d(2), StrokeCap.Round)
        dashes(d(134))
        val tx = d(170); drawRoundRect(c, Offset(tx, mid - d(20)), Size(d(64), d(38)), CornerRadius(d(5)), style = line)
        drawLine(c, Offset(tx + d(22), mid + d(24)), Offset(tx + d(42), mid + d(24)), d(2), StrokeCap.Round)
    }
}

/** A device that syncs: what it is, what it is called, when it was last seen. */
@Composable
private fun DeviceTile(name: String, kind: String, seen: String, mine: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    Column(modifier.heightIn(min = 118.dp).pressable(18.dp, onClick = onClick).background(Ink.raised, shape).then(if (mine) Modifier.border(1.5.dp, Ink.pandan, shape) else Modifier).padding(16.dp), Arrangement.spacedBy(4.dp)) {
        Icon(deviceIcon(kind), 24.dp, if (mine) Ink.pandan else Ink.ivory, Modifier.padding(bottom = 6.dp))
        Txt(name, type.label, maxLines = 2)
        Txt(seen, type.small.copy(color = if (mine) Ink.pandan else Ink.mute))
    }
}

/** The same Keep watching, list and profiles on every device with the code. */
@Composable
fun SyncPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val sync = store.sync; val on = sync.on
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val edge = if (wide) 28.dp else 20.dp
    var working by remember { mutableStateOf(false) }; var starting by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    var pin by remember { mutableStateOf<String?>(null) }
    // Joining: by typing a code from a device that syncs (0), or by showing a PIN for it (1), first on a television, where typing is slow.
    var joining by remember { mutableIntStateOf(if (store.platform.isTv) 1 else 0) }
    // Adding a device, here where it syncs: by showing a code (0), or by the PIN the other shows (1).
    var adding by remember { mutableStateOf(false) }; var addBy by remember { mutableIntStateOf(0) }
    // Six digits shown here for a new device to type, how many devices there were then, and till when; whether its QR code is shown.
    var offer by remember { mutableStateOf<Offered?>(null) }
    var qrOn by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(0L) }
    val again = remember { FocusRequester() }; var pressed by remember { mutableStateOf(false) }
    val code = remember { TextFieldState() }; val their = remember { TextFieldState() }
    var devices by remember { mutableStateOf<List<SyncDevice>>(emptyList()) }
    val list = rememberLazyListState()
    fun go(f: suspend () -> Unit) { if (!working) scope.launch { working = true; said = null; try { f() } finally { working = false } } }
    fun newPin() = go { pin = sync.pin(); if (pin == null) said = bad(tr("The server can't be reached")) }
    LaunchedEffect(on) { list.scrollToItem(0); if (store.platform.keys) first.take() }
    LaunchedEffect(on) { pin = null; offer = null; qrOn = false; adding = false; if (on) said = null }
    // A PIN comes as soon as it is the way chosen.
    LaunchedEffect(on, joining) { if (!on && joining == 1 && pin == null) newPin() }
    LaunchedEffect(on, sync.state.lastAt / 15_000) { if (on) sync.devices().let { if (it.isNotEmpty()) devices = it } }
    LaunchedEffect(pin) { val p = pin ?: return@LaunchedEffect; while (true) { delay(3000); val got = sync.checkPin(p); if (got == true) break; if (got == null) { pin = null; said = bad(tr("The PIN is over. Show a new one")); break } } }
    // Till another device has come with it, or it is over.
    LaunchedEffect(offer) { val o = offer ?: return@LaunchedEffect
        launch { while (true) { left = (o.until - store.platform.now()).coerceAtLeast(0); if (left == 0L) { offer = null; said = bad(tr("The code is over. Show a new one")); break }; delay(1000 - left % 1000) } }
        while (true) { delay(4000); val now = sync.devices(); if (now.size > o.were) { devices = now; offer = null; adding = false; said = good(tr("Added. It syncs in a moment")); break } } }
    // The focus stays on the button pressed, where it comes and goes with the code.
    LaunchedEffect(offer != null) { if (pressed && store.platform.keys) again.take() }
    fun join() = go { if (code.text.isNotBlank()) said = sync.join(code.text.toString())?.let(::bad) }
    fun add() = go { if (their.text.isNotBlank()) { val ok = sync.approve(their.text.toString()); said = if (ok) good(tr("Added. It syncs in a moment")) else bad(tr("That PIN wasn't found, or is over")); if (ok) { their.setTextAndPlaceCursorAtEnd(""); adding = false } } }
    fun show() { pressed = true; go { val were = sync.devices().size; val got = sync.offer(); if (got == null) said = bad(tr("The server can't be reached")) else offer = Offered(got, were, store.platform.now() + OFFER_MS) } }

    // Not syncing yet: the way to start, the big thing.
    val hero = @Composable { m: Modifier ->
        SyncCard(m, Brush.verticalGradient(listOf(Ink.pandan.copy(alpha = .16f), Ink.raised))) {
            Linked(Modifier.padding(vertical = 6.dp))
            Txt(tr("Keep watching, your lists, profiles, settings, sign-ins, media servers, extensions and add-ons, the same on all your devices."), type.body, maxLines = 5)
            Button(if (starting) tr("One moment") else tr("Start syncing"), null, Look.Primary, Modifier.focusRequester(first).then(if (wide) Modifier else Modifier.fillMaxWidth())) {
                if (!working) { starting = true; go { try { said = sync.create()?.let(::bad) } finally { starting = false } } } }
            Txt(tr("Not syncing anywhere yet? Start here, then add your other devices"), type.small, maxLines = 3)
        }
    }
    // Or join the devices that already sync: their code typed here, or a PIN shown here for them.
    val joinCard = @Composable { m: Modifier ->
        SyncCard(m) {
            Txt(tr("Already syncing on another device?"), type.label, maxLines = 2)
            Ways(listOf(tr("Type a code"), tr("Show a PIN")), joining) { joining = it }
            if (joining == 0) {
                Txt(tr("On a device that already syncs, open Settings, then Sync, and choose Show a code. Type it here."), type.small, maxLines = 4)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Field(code, tr("Code from your other device"), Modifier.weight(1f), ImeAction.Done, ground = Ink.base) { join() }; Button(tr("Join"), null, Look.Primary) { join() } }
            } else { val p = pin
                if (p != null) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                        QrPicture("cinexdr://pair?pin=$p", if (wide) 132.dp else 112.dp)
                        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) { Txt(p.take(3) + " " + p.drop(3), type.hero); Txt(tr("On a device that already syncs, open Settings, then Sync, and enter this PIN under Add a device. Or scan this with a phone that syncs."), type.small, maxLines = 6) }
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Button(if (working) tr("One moment") else tr("Show another PIN"), Icons.refresh) { newPin() }; Txt(tr("One is good for ten minutes"), type.small, Modifier.weight(1f), 2) }
                } else {
                    Txt(tr("Easiest on a television: then enter it on a device that already syncs"), type.small, maxLines = 3)
                    Button(if (working) tr("One moment") else tr("Show a PIN"), null, Look.Primary) { newPin() }
                }
            }
        }
    }
    // Syncing: how it goes, and a press to sync now. Wide, a pill beside the page's name; on a phone, a box under it.
    val status = @Composable { pill: Boolean ->
        val wrong = sync.error != null; val dot = if (wrong) Ink.chili else Ink.pandan
        val detail = listOfNotNull(devices.size.takeIf { it > 0 }?.let { counted(it, "device") }, sync.error ?: if (sync.busy || (working && !adding)) tr("One moment") else if (sync.state.lastAt > 0) ago(store.platform.now() - sync.state.lastAt) else tr("Not yet")).joinToString(" · ")
        val now = @Composable { Box(Modifier.focusRequester(first).pressable(21.dp) { go { sync.run() } }.size(42.dp).background(Ink.line, CircleShape), Alignment.Center) { Icon(Icons.refresh, 20.dp, Ink.ivory) } }
        val light = @Composable { size: Dp -> Box(Modifier.size(size).background(dot.copy(alpha = .16f), CircleShape), Alignment.Center) { Box(Modifier.size(12.dp).background(dot, CircleShape)) } }
        if (pill) Row(Modifier.background(Ink.raised, RoundedCornerShape(30.dp)).padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            light(32.dp); Column(Modifier.widthIn(max = 260.dp)) { Txt(tr("Syncing"), type.label); Txt(detail, type.small.copy(color = if (wrong) Ink.chili else Ink.mute)) }; now()
        } else Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            light(44.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Txt(tr("Syncing"), type.label); Txt(detail, type.small.copy(color = if (wrong) Ink.chili else Ink.mute), maxLines = 3); Txt(tr("By itself every few seconds while the app is open"), type.small, maxLines = 3) }
            now()
        }
    }
    // Adding a device: a code shown here (the time it has left, another code, its QR code for a phone's camera), or the PIN the other shows.
    // Wide, the QR code is beside the code at all times; on a phone, under it when asked, and another code is a button beside the digits.
    val addCard = @Composable {
        SyncCard {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(tr("Add a device"), type.label, Modifier.weight(1f))
                Box(Modifier.pressable(18.dp) { adding = false; offer = null; qrOn = false }.size(36.dp), Alignment.Center) { Icon(Icons.close, 18.dp, Ink.mute) }
            }
            Ways(listOf(tr("Show a code"), tr("Enter a PIN")), addBy) { addBy = it; if (it == 0 && offer == null) show() }
            val o = offer
            if (addBy == 1) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Field(their, tr("The PIN the other device shows"), Modifier.weight(1f), ImeAction.Done, numeric = true, most = 6, ground = Ink.base) { add() }; Button(tr("Add"), null, Look.Primary) { add() } }
            else if (o == null) Button(if (working) tr("One moment") else tr("Show a code"), null, Look.Primary, Modifier.focusRequester(again)) { show() }
            else {
                val link = "cinexdr://sync?code=${o.digits}"
                val digits = @Composable { m: Modifier -> Txt(o.digits.take(3) + " " + o.digits.drop(3), type.hero, m) }
                val time = @Composable {
                    Box(Modifier.fillMaxWidth().height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) { Box(Modifier.fillMaxWidth((left.toFloat() / OFFER_MS).coerceIn(0f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(3.dp))) }
                    Txt(tr("{1} left", clock(left + 999)), type.small.copy(color = Ink.pandan))
                }
                val another = Modifier.focusRequester(again)
                if (wide) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(26.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                        digits(Modifier); time()
                        Txt(tr("On the new device, open Settings, then Sync, and type this code. On a phone, its camera can scan the QR code instead. It works once."), type.small, Modifier.padding(top = 4.dp), 5)
                        Box(Modifier.padding(top = 8.dp)) { Button(if (working) tr("One moment") else tr("Show another code"), Icons.refresh, modifier = another) { show() } }
                    }
                    QrPicture(link, 164.dp)
                } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { digits(Modifier.weight(1f)); Button("", Icons.refresh, modifier = another, enabled = !working) { show() } }
                    time()
                    Txt(tr("On the new device, open Settings, then Sync, and type this code. It works once."), type.small, Modifier.padding(top = 4.dp), 5)
                    if (qrOn) Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) { QrPicture(link, 128.dp); Txt(tr("Or scan this with the new phone's camera, with CineXDR+ installed on it."), type.small, Modifier.weight(1f), 5) }
                    Box(Modifier.padding(top = 4.dp)) { Button(if (qrOn) tr("Hide the QR code") else tr("Show a QR code")) { qrOn = !qrOn } }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(900.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(14.dp) {
        fun head(name: String) = heading(name)
        if (on && wide) item { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { PageName(tr("Sync"), nav, Modifier.weight(1f)); status(true) } }
        else item { PageName(tr("Sync"), nav) }
        said?.let { s -> item { Said(s) } }
        if (!on) {
            if (wide) item { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { hero(Modifier.weight(1.1f)); joinCard(Modifier.weight(1f)) } }
            else { item { hero(Modifier) }; item { joinCard(Modifier) } }
        } else {
            if (!wide) item { status(false) }
            if (adding) item(key = "add") { addCard() }
            head(tr("Devices"))
            // Pressed: renamed (this one at once), or taken off the list. Last, a place for one more.
            val now = store.platform.now(); val cols = if (wide) 4 else 2
            val tile = @Composable { d: SyncDevice?, m: Modifier ->
                if (d != null) { val mine = d.id == sync.state.device; val name = sync.nameOf(d.id, d.name); val rename = { nav.naming = Naming(device = d.id to d.name) }
                    DeviceTile(name, d.name, if (mine) tr("This device") else ago(now - d.lastSeen), mine, m) { if (mine) rename() else nav.sheet = Sheet(name, tr("It comes back if it syncs again. To stop it, stop syncing on that device."), listOf(tr("Rename") to rename, tr("Keep it") to {}, tr("Take it off the list") to { store.scope.launch { sync.forget(d.id); devices = devices - d }; Unit })) }
                } else Column(m.heightIn(min = 118.dp).pressable(18.dp) { if (!adding) { adding = true; addBy = 0; if (offer == null) show(); scope.launch { list.animateScrollToItem(0) } } }.dashed(Ink.mute.copy(alpha = .45f), 18.dp).padding(16.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Box(Modifier.size(36.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.plus, 18.dp, Ink.on) }
                    Txt(tr("Add a device"), type.label.copy(textAlign = TextAlign.Center), maxLines = 2)
                }
            }
            (devices + listOf<SyncDevice?>(null)).chunked(cols).forEachIndexed { i, row -> item(key = "tiles$i") { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { row.forEach { tile(it, Modifier.weight(1f)) }; repeat(cols - row.size) { Spacer(Modifier.weight(1f)) } } } }
            item { Box(Modifier.padding(top = 8.dp)) { Button(tr("Stop syncing on this device"), null, Look.Quiet) { nav.sheet = Sheet(tr("Stop syncing here?"), tr("What is here stays, and your other devices go on."), listOf(tr("Go on syncing") to {}, tr("Stop") to { sync.stop() })) } } }
        }
    } } } }
}
