package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.cinexdr.res.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val pictureBytes = HashMap<Int, ByteArray>()

/** A profile's picture: its own where it has one. */
@Composable
fun Avatar(p: Profile, size: Dp, locked: Boolean = false) = Avatar(p.avatar, size, locked, p.photo)

/** A profile's picture, with rounded corners: [photo], the person's own, in place of the one numbered [n]. */
@Composable
fun Avatar(n: Int, size: Dp, locked: Boolean = false, photo: String? = null) {
    Box(Modifier.size(size)) {
        val shape = RoundedCornerShape(size * .18f)
        if (photo != null) PhotoFace(photo, size, shape, Modifier.fillMaxSize().clip(shape)) else {
            val bytes by produceState(pictureBytes[n], n) { value = pictureBytes.getOrPut(n) { Res.readBytes(pictureFile(n)) } }
            val px = with(LocalDensity.current) { size.roundToPx() }
            val context = LocalPlatformContext.current
            val request = remember(bytes, px) { bytes?.let { ImageRequest.Builder(context).data(it).size(px, px).memoryCacheKey("avatar$n@$px").build() } }
            if (request != null) AsyncImage(request, null, Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop) else Box(Modifier.fillMaxSize().background(Ink.raised, shape))
        }
        if (locked) Box(Modifier.align(Alignment.BottomEnd).padding(size * .05f).background(Color(0xCC000000), CircleShape).padding(size * .05f)) { Icon(Icons.lock, size * .16f, Color.White) }
    }
}

/** A picture to pick: a ring where the remote is, and a check on the one that is set. */
@Composable
private fun PickPicture(n: Int, size: Dp, chosen: Boolean, modifier: Modifier = Modifier, locked: Boolean = false, label: String? = null, over: (@Composable BoxScope.() -> Unit)? = null, onFocus: (() -> Unit)? = null, photo: String? = null, onClick: () -> Unit) {
    val type = LocalType.current
    var on by remember { mutableStateOf(false) }
    Column(Modifier.width(size + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The check lies over the ring.
        Box {
            Box(modifier.onFocusChanged { on = it.isFocused }.pressable(size * .18f, onFocus = onFocus, onClick = onClick)) { Avatar(n, size, locked, photo); over?.invoke(this) }
            if (chosen) Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).background(Ink.pandan, CircleShape).border(2.dp, Ink.base, CircleShape).padding(5.dp)) { Icon(Icons.check, 12.dp, Ink.on) }
        }
        if (label != null) Txt(label, type.label.copy(color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.padding(top = 12.dp).fillMaxWidth())
    }
}

/** Who's watching? As the app starts ([gate]), it is all there is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilesScreen(nav: Nav, gate: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    var managing by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Pair<Profile, () -> Unit>?>(null) }
    val first = remember { FocusRequester() }
    val all = store.profiles
    val now = store.profile
    // With nothing to ask, only the PIN of the one in use stands between.
    LaunchedEffect(Unit) { if (gate && store.asked && now.locked) asking = now to { store.enter(now.id) } }
    // As the app starts, its window may not have the focus yet.
    val up = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    if (store.platform.keys) LaunchedEffect(asking == null, up) { if (asking == null) { repeat(5) { if (first.take()) return@LaunchedEffect } } }
    fun with(p: Profile, always: Boolean = true, then: () -> Unit) { if (p.locked && always) asking = p to then else then() }
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls().clearOfTop().padding(24.dp), Arrangement.spacedBy(30.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Txt(if (managing) tr("Manage profiles") else tr("Who's watching?"), type.hero)
            val size = if (wide) 116.dp else 96.dp
            FlowRow(Modifier.widthIn(max = 760.dp).focusGroup(), Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(22.dp)) {
                for (p in all) PickPicture(
                    p.avatar, size, p.id == now.id, if (p.id == now.id) Modifier.focusRequester(first) else Modifier, p.locked, p.label,
                    if (managing) ({ Box(Modifier.matchParentSize().background(Color(0x99000000), RoundedCornerShape(size * .18f)), Alignment.Center) { Icon(Icons.edit, 32.dp, Color.White) } }) else null,
                    // The page keeps the colours of the profile in use, whichever is pointed at.
                    null, p.photo,
                ) {
                    if (managing) with(p, p.id != now.id) { nav.push(Screen.EditProfile(p.id)) }
                    else if (!gate && p.id == now.id) nav.pop()
                    else with(p) { store.enter(p.id) }
                }
                if (!gate && all.size < MOST_PROFILES) {
                    var on by remember { mutableStateOf(false) }
                    Column(Modifier.width(size + 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.onFocusChanged { on = it.isFocused }.pressable(size * .18f) { nav.push(Screen.EditProfile(null)) }.size(size).background(Ink.raised, RoundedCornerShape(size * .18f)), Alignment.Center) { Icon(Icons.plus, 36.dp, Ink.mute) }
                        Txt(tr("Add profile"), type.label.copy(color = if (on) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.padding(top = 12.dp).fillMaxWidth())
                    }
                }
            }
            if (!gate) Button(if (managing) tr("Done") else tr("Manage profiles")) { managing = !managing }
        }
        Logo(if (wide) 44.dp else 36.dp, Modifier.clearOfTop().padding(start = if (wide) 28.dp else 12.dp, top = if (wide) 20.dp else 10.dp))
        asking?.let { (p, then) ->
            val cancel = if (gate && store.asked && all.size < 2) null else ({ asking = null; if (gate) store.askAgain() })
            if (p.password) PasswordPad(tr("Enter the password for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; then() }, cancel, photo = p.photo)
            else PinPad(tr("Enter the PIN for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; then() }, cancel, photo = p.photo)
        }
    }
}

/** Four digits, by remote, finger, mouse or keyboard. */
@Composable
fun PinPad(title: String, avatar: Int?, check: (String) -> Boolean, onDone: (String) -> Unit, onCancel: (() -> Unit)?, photo: String? = null) {
    val store = LocalStore.current; val type = LocalType.current
    var typed by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    // Typing goes where the focus is: it is brought in here, and again while the profile pressed to open this still holds it
    // (a click leaves it there), so that a keyboard's digits are the PIN's from the start.
    var holds by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { repeat(40) { if (holds) return@LaunchedEffect; runCatching { first.requestFocus() }; kotlinx.coroutines.delay(50) } }
    fun add(d: Char) {
        wrong = false
        if (typed.length < 4) typed += d
        if (typed.length == 4) { val pin = typed; if (check(pin)) onDone(pin) else { wrong = true; typed = "" } }
    }
    fun drop() { typed = typed.dropLast(1) }
    store.platform.BackHandler(onCancel != null) { onCancel?.invoke() }
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null) { onCancel?.invoke() }.focusProperties { canFocus = false })
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(
            Modifier.width(300.dp).background(Ink.panel, RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(24.dp).onPreviewKeyEvent { e ->
                // By the key pressed: a key's own character isn't always with its press (a computer's keyboard), and the number pad's are keys of their own.
                val c = digitOf(e.key) ?: e.utf16CodePoint.toChar()
                if (e.type != KeyEventType.KeyDown) false
                else if (c in '0'..'9') { add(c); true }
                else if (e.key == Key.Backspace) { drop(); true } else false
            }.focusProperties { canFocus = true }.onFocusChanged { holds = it.hasFocus }.keepsFocus(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            if (avatar != null) Avatar(avatar, 64.dp, photo = photo)
            Txt(title, type.row.copy(textAlign = TextAlign.Center), maxLines = 2)
            Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(16.dp)) { repeat(4) { i -> Box(Modifier.size(14.dp).background(if (i < typed.length) Ink.pandan else Ink.line, CircleShape)) } }
            Txt(if (wrong) tr("Wrong PIN. Try again.") else " ", type.small.copy(color = Ink.chili))
            for (line in listOf("123", "456", "789", "x0<")) Row(Modifier, Arrangement.spacedBy(12.dp)) {
                for (c in line) Box(
                    (if (c == '1') Modifier.focusRequester(first) else Modifier).pressable(24.dp) { when (c) { 'x' -> onCancel?.invoke(); '<' -> drop(); else -> add(c) } }.size(68.dp, 48.dp).background(Ink.line, RoundedCornerShape(24.dp)), Alignment.Center,
                ) { when (c) { 'x' -> if (onCancel != null) Icon(Icons.close, 17.dp, Ink.mute); '<' -> Icon(Icons.back, 18.dp, Ink.mute); else -> Txt("$c", type.row) } }
            }
        }
    }
}

/** Letters and digits, by keyboard; [choosing] shows what is typed and takes no fewer than four. */
@Composable
fun PasswordPad(title: String, avatar: Int?, check: (String) -> Boolean, onDone: (String) -> Unit, onCancel: (() -> Unit)?, choosing: Boolean = false, photo: String? = null) {
    val store = LocalStore.current; val type = LocalType.current
    val text = remember { TextFieldState() }
    var wrong by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    // As the PIN pad's: the field takes the focus from the profile pressed to open this, so typing goes into it.
    var holds by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { repeat(40) { if (holds) return@LaunchedEffect; runCatching { first.requestFocus() }; kotlinx.coroutines.delay(50) } }
    fun go() {
        val t = text.text.toString()
        when {
            choosing && t.trim().length < 4 -> wrong = tr("At least four letters or digits")
            check(t) -> onDone(t)
            else -> { wrong = tr("Wrong password. Try again."); text.edit { replace(0, length, "") } }
        }
    }
    store.platform.BackHandler(onCancel != null) { onCancel?.invoke() }
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null) { onCancel?.invoke() }.focusProperties { canFocus = false })
    Box(Modifier.fillMaxSize().imePadding(), Alignment.Center) {
        Column(
            Modifier.width(320.dp).background(Ink.panel, RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(24.dp).keepsFocus(),
            Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            if (avatar != null) Avatar(avatar, 64.dp, photo = photo)
            Txt(title, type.row.copy(textAlign = TextAlign.Center), maxLines = 2)
            Field(text, tr("Password"), Modifier.fillMaxWidth().onFocusChanged { holds = it.hasFocus }.focusRequester(first), ImeAction.Done, hidden = !choosing) { go() }
            Txt(wrong ?: " ", type.small.copy(color = Ink.chili, textAlign = TextAlign.Center), maxLines = 2)
            Row(Modifier, Arrangement.spacedBy(12.dp)) {
                if (onCancel != null) Button(tr("Cancel")) { onCancel() }
                Button(tr("OK"), null, Look.Primary) { go() }
            }
        }
    }
}

private fun Room.swatch(dark: Boolean) = resolved(dark)

/** A profile's name, colours, lock, extensions and picture; null makes a new one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditProfile(id: String?, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val old = remember { store.profiles.firstOrNull { it.id == id } }
    val look = remember { old?.let { store.lookOf(it) } ?: (store.prefs.room to store.prefs.accent) }
    val name = remember { TextFieldState(old?.name.orEmpty()) }
    var avatar by remember { mutableIntStateOf(old?.avatar ?: unusedPicture(store.profiles)) }
    var photo by remember { mutableStateOf(old?.photo) }
    val scope = rememberCoroutineScope()
    var room by remember { mutableStateOf(look.first) }
    var accent by remember { mutableStateOf(look.second) }
    var newPin by remember { mutableStateOf<String?>(null) }
    var pinned by remember { mutableStateOf(old?.locked == true) }
    var password by remember { mutableStateOf(old?.password == true) }
    var choosing by remember { mutableStateOf(false) }
    var choosingWord by remember { mutableStateOf(false) }
    // A new one shares by itself; one that is, stays as it is until another way is picked.
    var kits by remember { mutableStateOf<Kits?>(if (old == null) Kits.Shared else null) }
    val first = remember { FocusRequester() }; val pinButton = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    if (store.platform.keys) { var was by remember { mutableStateOf(false) }; LaunchedEffect(choosing, choosingWord) { val now = choosing || choosingWord; if (was && !now) pinButton.take(); was = now } }
    // Seen as it will be, at once; left without saving, it goes back.
    LaunchedEffect(room, accent) { nav.peek = room to accent }
    DisposableEffect(Unit) { onDispose { nav.peek = null } }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val edge = if (wide) 28.dp else 20.dp
    fun save() { store.saveProfile(old, name.text.toString().trim().take(24), avatar, room, accent, newPin, pinned, password, kits, photo); nav.pop() }
    BoxWithConstraints(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        // As many as fit, each as large as fills the row from edge to edge.
        val across = minOf(maxWidth, 780.dp) - edge * 2 + 16.dp
        val columns = (across / (if (wide) 92.dp else 76.dp)).toInt().coerceAtLeast(3)
        val picture = across / columns - 16.dp
        Margins(150.dp, 90.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { PageName(if (old == null) tr("New profile") else tr("Edit profile"), nav) }
            item { Row(Modifier.padding(top = 8.dp, end = 4.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                Avatar(avatar, 84.dp, photo = photo)
                Field(name, tr("Me"), Modifier.weight(1f).focusRequester(first), ImeAction.Done) {}
                Button(tr("Save"), null, Look.Primary) { save() }
            } }
            item { Txt(tr("Background"), type.row, Modifier.padding(top = 14.dp)) }
            item { Swatches(Room.entries, room, { it.label }, { r ->
                val c = Color(r.swatch(dark).base); val other = Color(r.swatch(dark).line)
                if (r == Room.System) drawBehindHalves(Color(Room.Ink.base), Color(Room.Light.base))
                else if (r.glass) { drawCircle(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF7B5CFF), Color(0xFF00A6C8)))); drawArc(Color(0x55FFFFFF), -45f, 180f, true) }
                else drawBehindHalves(c, other)
            }) { room = it; if (it == Room.Pink && accent == Accent.Lime) accent = Accent.Pink } }
            item { Txt(tr("Colour"), type.row, Modifier.padding(top = 6.dp)) }
            item { Swatches(Accent.entries, accent, { it.label }, { a -> Color(if (room.swatch(dark).light) a.deep else a.argb).let { drawBehindHalves(it, it) } }) { accent = it } }
            item { Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                Txt(tr("Lock"), type.row)
                Txt(when { !pinned -> tr("Anyone on this device can open this profile."); password -> tr("A password is asked for when switching to this profile, and when the app opens on it."); else -> tr("Four digits are asked for when switching to this profile, and when the app opens on it.") }, type.small, maxLines = 3)
                FlowRow(Modifier.padding(top = 4.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
                    if (!pinned) {
                        Button(tr("Set a PIN"), modifier = Modifier.focusRequester(pinButton)) { choosing = true }
                        Button(tr("Set a password")) { choosingWord = true }
                    } else if (password) {
                        Button(tr("Change password"), modifier = Modifier.focusRequester(pinButton)) { choosingWord = true }
                        Button(tr("Use a PIN instead")) { choosing = true }
                    } else {
                        Button(tr("Change PIN"), modifier = Modifier.focusRequester(pinButton)) { choosing = true }
                        Button(tr("Use a password instead")) { choosingWord = true }
                    }
                    if (pinned) Button(tr("Remove lock")) { pinned = false; password = false; newPin = null; pinButton.requestFocus() }
                }
            } }
            item { Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                Txt(tr("Extensions"), type.row)
                val was = old?.ownExtensions == true
                val own = when (kits) { null -> was; Kits.Shared -> false; else -> true }
                Txt(if (own) tr("This profile has extensions, lists and add-ons of its own: what is added or removed in it is its alone.") else tr("This profile shares extensions, lists and add-ons with every other profile that shares them."), type.small, maxLines = 3)
                Pick(tr("Shared"), !own, note = tr("The same extensions as the other profiles that share theirs")) {
                    if (was && kits != Kits.Shared) nav.sheet = Sheet(tr("Share extensions?"), tr("This profile's own extensions go, and it gets the shared ones."), listOf(tr("Keep its own") to {}, tr("Share") to { kits = Kits.Shared; Unit }))
                    else kits = if (was) Kits.Shared else if (old == null) Kits.Shared else null
                }
                if (!was) Pick(if (old == null) tr("Copy from {1}", store.profile.label) else tr("Its own, starting with the shared ones"), kits == Kits.Copy, note = if (old == null) tr("Its own, starting with the extensions {1} has now", store.profile.label) else tr("What it has now becomes its own")) { kits = Kits.Copy }
                else Pick(tr("Its own"), kits == null, note = tr("Keep the extensions it has")) { kits = null }
                Pick(tr("Start empty"), kits == Kits.Fresh, note = tr("Its own, with no extensions yet")) {
                    if (was) nav.sheet = Sheet(tr("Start empty?"), tr("This profile's extensions go."), listOf(tr("Keep them") to {}, tr("Start empty") to { kits = Kits.Fresh; Unit }))
                    else kits = Kits.Fresh
                }
            } }
            item { Txt(tr("Profile picture"), type.row, Modifier.padding(top = 14.dp)) }
            // One of the person's own: a photo, or a GIF that moves.
            if (!store.platform.isTv) item { FlowRow(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
                Button(tr("Choose a photo or GIF")) {
                    val asked = store.platform.pickPicture { bytes -> scope.launch {
                        val got = withContext(Dispatchers.Default) { choosePhoto(bytes)?.let { c -> store.keepPhoto(c.text)?.let { it to c.stillGif } } }
                        if (got == null) store.notice = tr("This picture can't be read")
                        else { photo = got.first; if (got.second) store.notice = tr("This GIF is too big to move, so it stands still: one under {1} moves.", "300 KB") }
                    } }
                    if (!asked) store.notice = tr("This device has nothing to choose a picture with")
                }
                if (photo != null) Button(tr("Remove photo"), look = Look.Plain) { photo = null }
            } }
            items(pictureOrder.chunked(columns), key = { it[0] }, contentType = { 1 }) { line ->
                Row(Modifier.requiredWidth(across).padding(vertical = 2.dp), Arrangement.Start) { for (n in line) PickPicture(n, picture, photo == null && n == avatar.mod(PICTURES)) { avatar = n; photo = null } }
            }
            if (old != null && old.id != MAIN) item { Box(Modifier.padding(top = 18.dp)) { Button(tr("Delete profile"), look = Look.Plain) {
                nav.sheet = Sheet(tr("Delete {1}?", old.label), tr("Their Keep watching, My list and searches go."), listOf(tr("Keep it") to {}, tr("Delete it") to { nav.pop(); store.removeProfile(old.id); Unit }))
            } } }
        } }
        if (choosing) PinPad(tr("Choose a 4-digit PIN"), avatar, { true }, { newPin = it; pinned = true; password = false; choosing = false }, { choosing = false }, photo)
        if (choosingWord) PasswordPad(tr("Choose a password"), avatar, { true }, { newPin = it; pinned = true; password = true; choosingWord = false }, { choosingWord = false }, choosing = true, photo = photo)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBehindHalves(a: Color, b: Color) {
    drawCircle(a)
    if (a != b) drawArc(b, -45f, 180f, true)
}

@Composable
private fun <T> Swatches(all: List<T>, now: T, label: (T) -> String, paint: androidx.compose.ui.graphics.drawscope.DrawScope.(T) -> Unit, set: (T) -> Unit) {
    val type = LocalType.current
    Margins(20.dp, 20.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 0.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(all.size) { i ->
            val x = all[i]
            Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.pressable(22.dp) { set(x) }.size(44.dp).drawBehind { paint(x) }.border(1.5.dp, Ink.line, CircleShape), Alignment.Center) {
                    if (x == now) Box(Modifier.size(22.dp).background(Ink.ivory, CircleShape), Alignment.Center) { Icon(Icons.check, 13.dp, Ink.base) }
                }
                Txt(label(x), type.small.copy(color = if (x == now) Ink.ivory else Ink.mute, textAlign = TextAlign.Center), Modifier.padding(top = 8.dp).fillMaxWidth(), 2)
            }
        }
    } }
}

/** The digit a key is, on the row above the letters or on the number pad; null for any other. */
fun digitOf(k: Key): Char? = when (k) {
    Key.Zero, Key.NumPad0 -> '0'; Key.One, Key.NumPad1 -> '1'; Key.Two, Key.NumPad2 -> '2'; Key.Three, Key.NumPad3 -> '3'; Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'; Key.Six, Key.NumPad6 -> '6'; Key.Seven, Key.NumPad7 -> '7'; Key.Eight, Key.NumPad8 -> '8'; Key.Nine, Key.NumPad9 -> '9'
    else -> null
}
