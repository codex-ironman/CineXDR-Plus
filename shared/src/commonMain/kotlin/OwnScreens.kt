package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Extensions' own screens where nothing else can show them: the engine tells what is on them, and is told what the person does. */
/** What the engine says that every system hands on alike, whatever draws extensions' screens there. */
object EngineEvents {
    /** An extension added a list of extensions (a "mega repository" adds many), as CloudStream lets them. */
    var onRepository: ((String) -> Unit)? = null
    /** A link (or subtitle) of a search for links, as it was found: `{"tell", "link" or "subtitle"}`. Any thread. */
    var onLink: ((JsonObject) -> Unit)? = null
}

class OwnScreens(private val scope: CoroutineScope, private val ask: suspend (method: String, params: JsonObject) -> JsonObject) {
    /** [windows] from the bottom up. */
    class Shown(val session: Int, val plugin: String, val windows: List<JsonObject>)
    var shown by mutableStateOf<Shown?>(null); private set
    val notes = mutableStateMapOf<String, String>()
    /** Shown by themselves since the app was started: once is enough. They wait where they can be asked for. */
    val seen = mutableStateListOf<String>()
    var onClosed: ((String) -> Unit)? = null
    var onSay: ((String) -> Unit)? = null
    var onPage: ((String) -> Unit)? = null
    var onCopy: ((String) -> Unit)? = null
    var onCard: (() -> Unit)? = null
    private fun supportOf(o: JsonObject) = (o["windows"] as? JsonArray).orEmpty().toString().let { "SUPPORT THE REPO" in it && "CS ASIAN" in it }
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    fun event(o: JsonObject) {
        when (o.str("event")) {
            // CS Asian's own word about support, opened by itself: its card stands for it, and what waits on it goes on.
            "ui" if (supportOf(o)) -> { val s = o.str("session")?.toIntOrNull() ?: return; scope.launch { runCatching { ask("closeUi", buildJsonObject { put("session", s); put("force", true) }) } }; val p = o.str("plugin").orEmpty(); if (p !in seen) { seen += p; onCard?.invoke() } }
            "ui" -> { val w = (o["windows"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("hidden") != "true" }; shown = if (w.isEmpty()) null else Shown(o.str("session")?.toIntOrNull() ?: return, o.str("plugin").orEmpty(), w) }
            "uiClosed" -> { if (shown?.session == o.str("session")?.toIntOrNull()) shown = null; onClosed?.invoke(o.str("plugin").orEmpty()) }
            "popups" -> { val t = (o["titles"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }; val p = o.str("plugin").orEmpty(); if (t.isEmpty()) notes.remove(p) else notes[p] = t.joinToString(" ") }
            "toast" -> o.str("text")?.let { onSay?.invoke(it) }
            "openUrl" -> o.str("url")?.takeIf { it.startsWith("http") }?.let { onPage?.invoke(it) }
            "copy" -> o.str("text")?.let { onCopy?.invoke(it) }
            "linkFound" -> EngineEvents.onLink?.invoke(o)
            "repositoryAdded" -> o.str("url")?.takeIf { it.isNotBlank() }?.let { EngineEvents.onRepository?.invoke(it) }
        }
    }
    fun act(node: Int, action: String, value: JsonElement? = null) { val s = shown ?: return; scope.launch { runCatching { ask("uiAction", buildJsonObject { put("session", s.session); put("node", node); put("action", action); value?.let { put("value", it) } }) } } }
    /** Its last window, as its back key would; all of it where it won't go. */
    fun close(all: Boolean = false) {
        val s = shown ?: return
        scope.launch {
            runCatching { ask("closeUi", buildJsonObject { put("session", s.session); put("force", all) }) }
            delay(1500)
            // Back that went nowhere: nothing it shows changed. (A step back within it shows another screen.)
            if (!all && shown === s) { runCatching { ask("closeUi", buildJsonObject { put("session", s.session); put("force", true) }) }; delay(800) }
            if (shown?.session == s.session && all) shown = null
        }
    }
    /** What an extension kept out of sight until it is asked for. */
    fun open(plugin: String) { scope.launch { runCatching { ask("openPopups", buildJsonObject { put("path", plugin) }) } } }
}

private class OwnNode(val o: JsonObject) {
    val id = (o["id"] as? JsonPrimitive)?.intOrNull ?: -1
    val kind = s("kind") ?: "other"
    fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
    fun flag(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true
    fun int(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull?.toInt()
    val enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull != false
    val tappable = flag("tappable")
    val words = (s("text")?.trim()?.ifEmpty { null } ?: s("label")?.trim()?.ifEmpty { null })
    val children = (o["children"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::OwnNode) }
    val group = kind == "row" || kind == "column" || kind == "list"
    val toggle = kind == "switch" || kind == "checkbox" || kind == "radio"
}
private fun all(n: OwnNode): List<OwnNode> = if (n.group) n.children.flatMap(::all) else listOf(n)

/** A thing on the screen, a line of its own. */
private sealed interface OwnPart { val key: String }
private class Say(val text: String, val heading: Boolean, override val key: String) : OwnPart
private class Press(val id: Int, val text: String, val note: String?, val main: Boolean, val enabled: Boolean, override val key: String, val value: String? = null) : OwnPart
private class Turn(val id: Int, val text: String, val note: String?, val on: Boolean, val enabled: Boolean, val one: Boolean, override val key: String) : OwnPart
private class Write(val node: OwnNode, val label: String?, override val key: String) : OwnPart
private class Choose(val id: Int, val label: String?, val options: List<String>, val at: Int, val enabled: Boolean, override val key: String) : OwnPart
private class Slide(val id: Int, val label: String?, val value: Int, val most: Int, val enabled: Boolean, override val key: String) : OwnPart
/** A row of its own: its words, a switch or box if it has one, and small controls beside them (a test, arrows to move it). */
private class Line(val text: String, val note: String?, val turn: Turn?, val small: List<Small>, override val key: String) : OwnPart
private class Small(val id: Int, val text: String, val icon: androidx.compose.ui.graphics.vector.ImageVector?, val flip: Boolean, val enabled: Boolean, val label: String = "")

/** Arrows that only point on (a card's "›"): nothing to read. */
private val arrows = setOf("›", ">", "→", "❯", "»", "〉", "⟩", "▸", "▶")
private fun glyph(t: String) = t.none { it.isLetterOrDigit() }

/** Words in their order, a glyph ("🛡️", "🔐") beside the words after it, and arrows that only point on left out. */
private fun joined(texts: List<String>): List<String> {
    val out = ArrayList<String>(); var held: String? = null
    for (t in texts.map { it.trim() }.filter { it.isNotEmpty() }) when {
        t in arrows -> {}
        glyph(t) && t.length <= 4 -> held = (held?.let { "$it " } ?: "") + t
        else -> { out += held?.let { "$it $t" } ?: t; held = null }
    }
    held?.let { out += it }
    return out
}

/** What a small control does, by its label (an icon's) or its words: back, close and the like. */
private fun iconOf(label: String, words: String?): Pair<androidx.compose.ui.graphics.vector.ImageVector, Boolean>? {
    val l = label.lowercase(); val w = l.split(' ', '-', '_')
    return when {
        words in setOf("‹", "<", "←", "❮", "〈") || l == "back" || l == "navigate up" -> Icons.back to false
        words in setOf("✕", "×", "✖", "x", "X") || l == "close" || l == "dismiss" -> Icons.close to false
        "up" in w -> Icons.down to true
        "down" in w -> Icons.down to false
        "delete" in w || "remove" in w -> Icons.bin to false
        "edit" in w -> Icons.edit to false
        "reset" in w || "refresh" in w || "reload" in w -> Icons.refresh to false
        "search" in w -> Icons.search to false
        "settings" in w -> Icons.settings to false
        l == "add" || "add" in w -> Icons.plus to false
        else -> null
    }
}

/** A control that fits beside a row's words: its own short words, or an icon its label names. */
private fun small(n: OwnNode): Small? {
    val words = n.s("text")?.trim()?.ifEmpty { null } ?: all(n).firstNotNullOfOrNull { it.s("text")?.trim()?.ifEmpty { null } }
    val icon = if (words == null || glyph(words)) iconOf(n.s("label").orEmpty(), words) else null
    if (icon == null && (words == null || words.length > 18)) return null
    return Small(n.id, words.orEmpty(), icon?.first, icon?.second == true, n.enabled, n.s("label")?.lowercase().orEmpty())
}
private val Small.back get() = icon == Icons.back
private val Small.close get() = icon == Icons.close

/** A bar along one line: back on the left, the rest (reset, save) on the right, its title and a line under it between. */
private class Bar(val title: String?, val note: String?, val left: List<Small>, val right: List<Small>, override val key: String) : OwnPart
/** Short choices side by side (a list's categories). */
private class Chips(val all: List<Small>, override val key: String) : OwnPart
/** Buttons one after another, side by side as far as they fit. */
private class Buttons(val all: List<Press>, override val key: String) : OwnPart

private fun units(x: OwnNode): List<OwnNode> = if (x.group && !x.tappable) x.children.flatMap(::units) else listOf(x)

/** A row of buttons and a title at most (and a line under it): a bar; of short choices alone, chips; else null. */
private fun bar(n: OwnNode): OwnPart? {
    if (n.kind != "row" || n.tappable) return null
    val u = units(n).filter { it.kind != "image" && it.kind != "other" }
    val texts = u.filter { it.kind == "text" && !it.tappable }
    val presses = u.filter { it.tappable && !it.toggle }
    if (presses.isEmpty() || presses.size + texts.size != u.size) return null
    val smalls = presses.map { small(it) ?: return null }
    val words = joined(texts.mapNotNull { it.words })
    if (words.size > 2) return null
    val backs = smalls.filter { it.back }
    // The panel has a close of its own.
    val rest = smalls.filter { !it.back && !it.close }
    if (words.isEmpty() && backs.isEmpty()) return if (rest.size >= 2 && rest.none { it.icon != null }) Chips(rest, "n${n.id}") else null
    if (rest.size > 3) return null
    return Bar(words.getOrNull(0), words.getOrNull(1), backs, rest, "n${n.id}")
}

/** A row with words and small controls beside them (StreamPlay's providers, StreamHubOne's): one line, or null. */
private fun line(n: OwnNode): Line? {
    if (n.kind != "row" || n.tappable) return null
    val u = units(n)
    if (u.any { it.kind in setOf("field", "dropdown", "slider", "page") }) return null
    val toggles = u.filter { it.toggle }
    val presses = u.filter { !it.toggle && (it.tappable || it.kind == "button" || it.kind == "iconButton") }
    // A lone letter standing for a picture (StreamHubOne's "V") isn't its name.
    val texts = joined(u.filter { it.kind == "text" && !it.tappable && it.words != null }.map { it.words!! }).let { t -> if (t.size > 1) t.filter { it.length > 1 } else t }
    if (toggles.size > 1 || presses.isEmpty()) return null
    val smalls = presses.map { small(it) ?: return null }
    val t = toggles.firstOrNull()
    val text = texts.firstOrNull() ?: t?.words ?: return null
    val note = (if (texts.isEmpty()) emptyList() else texts.drop(1)).joinToString("  ·  ").ifEmpty { null }
    return Line(text, note, t?.let { Turn(it.id, text, null, it.flag("checked"), it.enabled, it.kind == "radio", "n${it.id}") }, smalls, "n${n.id}")
}

/** What a tree comes to, line by line: words beside a control are its name. */
private fun parts(root: OwnNode, pages: Boolean): List<OwnPart> {
    val out = ArrayList<OwnPart>()
    fun label(): String? = (out.lastOrNull() as? Say)?.takeIf { !it.heading }?.text?.also { out.removeAt(out.size - 1) }
    // A slider's figure written over it is its own; its name the short words over that (a longer line under the name stays).
    fun named(value: Int): String? {
        (out.lastOrNull() as? Say)?.takeIf { it.text.trim() == value.toString() }?.let { out.removeAt(out.size - 1) }
        val near = (1..2).mapNotNull { k -> (out.getOrNull(out.size - k) as? Say)?.let { out.size - k to it } }.takeWhile { true }
        val (at, say) = near.firstOrNull { (_, it) -> !it.heading && it.text.length <= 40 && !it.text.trimEnd().endsWith('.') } ?: return label()
        out.removeAt(at)
        return say.text
    }
    fun walk(n: OwnNode) {
        if (n.group) {
            val leaves = all(n); val texts = leaves.filter { it.kind == "text" && it.words != null }; val toggles = leaves.filter { it.toggle }
            // A control and its words: one line.
            if (n.kind != "list" && toggles.size == 1 && texts.isNotEmpty() && texts.size <= 2 && leaves.all { it.toggle || it.kind == "text" || it.kind == "image" || it.kind == "other" }) {
                val t = toggles[0]; val own = t.words
                out += Turn(t.id, own ?: texts[0].words!!, if (own != null) texts[0].words else texts.getOrNull(1)?.words, t.flag("checked"), t.enabled, t.kind == "radio", "n${t.id}"); return
            }
            bar(n)?.let { out += it; return }
            line(n)?.let { out += it; return }
            // A card to press.
            if (n.tappable && leaves.all { it.kind == "text" || it.kind == "image" || it.kind == "other" } && (texts.isNotEmpty() || leaves.any { it.words != null } || n.words != null)) {
                val w = joined(texts.mapNotNull { it.words }).ifEmpty { listOfNotNull(leaves.firstNotNullOfOrNull { it.words } ?: n.words) }
                // Its state written short at its end ("50 of 50", "Off") is its value, on the right.
                val value = w.lastOrNull()?.takeIf { w.size >= 3 && it.length <= 24 }
                out += Press(n.id, w[0], (if (value != null) w.drop(1).dropLast(1) else w.drop(1)).joinToString("  ·  ").ifEmpty { null }, false, n.enabled, "n${n.id}", value); return
            }
            n.children.forEach(::walk); return
        }
        when {
            n.toggle -> out += Turn(n.id, n.words ?: label() ?: "", null, n.flag("checked"), n.enabled, n.kind == "radio", "n${n.id}")
            n.kind == "field" -> out += Write(n, label(), "n${n.id}")
            n.kind == "dropdown" -> out += Choose(n.id, label(), (n.o["options"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }, n.int("selected") ?: -1, n.enabled, "n${n.id}")
            n.kind == "slider" -> out += Slide(n.id, n.s("label")?.trim()?.ifEmpty { null } ?: named(n.int("value") ?: 0), n.int("value") ?: 0, (n.int("max") ?: 100).coerceAtLeast(1), n.enabled, "n${n.id}")
            n.kind == "button" -> n.words?.let { out += Press(n.id, it, null, true, n.enabled, "n${n.id}") }
            // The panel has one of its own.
            n.kind == "iconButton" && n.words?.lowercase() in setOf("close", "dismiss", "back") -> {}
            n.tappable -> out += Press(n.id, n.words ?: "…", null, n.kind != "text", n.enabled, "n${n.id}")
            n.kind == "page" -> out += Say(if (pages) tr("Its page opens in a window of its own") else tr("This part can't be shown on this device yet"), false, "n${n.id}")
            n.kind == "text" -> n.words?.let { out += Say(it, n.flag("heading"), "n${n.id}") }
        }
    }
    walk(root)
    return out.distinctBy { it.key }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun BoxScope.OwnScreen(own: OwnScreens, shown: OwnScreens.Shown, slide: Modifier) {
    val store = LocalStore.current; val wide = LocalWide.current; val type = LocalType.current
    val w = shown.windows.last()
    val whole = remember(w) { (w["root"] as? JsonObject)?.let { parts(OwnNode(it), store.platform.canSignIn) }.orEmpty() }
    val named = (w["title"] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
    // Its heading names it, after the arrow back that some put before it.
    val lead = whole.indexOfFirst { it !is Press || it.text.any(Char::isLetterOrDigit) }
    val first = (whole.getOrNull(lead) as? Say)?.takeIf { named == null && it.heading && it.text.length < 60 }
    // Or the title in its bar at the top, which the panel's own title then says.
    val barred = (whole.firstOrNull() as? Bar)?.title?.takeIf { named == null && first == null && it.length < 60 }
    val kept = if (first != null) whole.filterIndexed { i, _ -> i != lead } else whole
    val title = named ?: first?.text ?: barred ?: store.saved.installed.firstOrNull { it.path.substringAfterLast('/') == shown.plugin.substringAfterLast('/') }?.info?.name ?: ""
    // Its bar at the top is the panel's own: back before the title, the rest (save) before its close; the line under it stays.
    val top = (kept.firstOrNull() as? Bar)?.takeIf { it.title == null || it.title == title }
    val root = if (top == null) kept else listOfNotNull(top.note?.let { Say(it, false, top.key + "n") }) + kept.drop(1)
    // Still going away: it is no longer the one to answer.
    val here = own.shown === shown
    store.platform.BackHandler(here) { own.close() }
    var open by remember(shown.session) { mutableStateOf(-1) }
    val cancelable = (w["cancelable"] as? JsonPrimitive)?.booleanOrNull != false
    Drawer({ if (own.shown === shown) own.close() }, slide, 460.dp, .86f, ground = Ink.base, edge = Ink.line, outside = { if (cancelable && own.shown === shown) own.close() }) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            top?.left?.forEach { OwnSmall(own, it); Spacer(Modifier.width(10.dp)) }
            Txt(title, type.title, Modifier.weight(1f), 2)
            top?.right?.forEach { Spacer(Modifier.width(8.dp)); OwnSmall(own, it) }
            Box(Modifier.pressable(21.dp) { own.close(true) }.size(42.dp), Alignment.Center) { Icon(Icons.close, 18.dp) }
        }
        // Another of its screens begins at its top.
        // Buttons one after another go side by side.
        val laid = remember(root) {
            val out = ArrayList<OwnPart>()
            for (p in root) {
                val last = out.lastOrNull()
                if (p is Press && p.main && p.text.length <= 28) when {
                    last is Buttons -> { out[out.size - 1] = Buttons(last.all + p, last.key); continue }
                    last is Press && last.main && last.text.length <= 28 -> { out[out.size - 1] = Buttons(listOf(last, p), last.key); continue }
                }
                out += p
            }
            out
        }
        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(shown.session, title, root.firstOrNull()?.key) { list.scrollToItem(0) }
        Margins(60.dp, 70.dp) { LazyColumn(Modifier.fillMaxSize().focusGroup().scrollBar(list), list, contentPadding = PaddingValues(24.dp, 4.dp, 24.dp, 60.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((at, p) in laid.withIndex()) when (p) {
                is Say -> item(p.key) {
                    // A short name over what follows it ("Account") heads it.
                    val heads = !p.heading && p.text.length <= 28 && !p.text.trimEnd().endsWith('.') && laid.getOrNull(at + 1).let { it is Press || it is Line || it is Turn || it is Choose || it is Buttons }
                    Txt(p.text, if (p.heading) type.row else if (heads) type.small else type.body, Modifier.padding(top = if (p.heading || heads) 10.dp else 0.dp), 40)
                }
                is Buttons -> item(p.key) { FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { p.all.forEach { b -> Button(b.text, null, enabled = b.enabled) { own.act(b.id, "click") } } } }
                is Chips -> item(p.key) { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { p.all.forEach { c -> Chip(c.text, false) { if (c.enabled) own.act(c.id, "click") } } } }
                is Press -> item(p.key) { if (p.main) Button(p.text, null, enabled = p.enabled) { own.act(p.id, "click") } else OwnCard(own, p) }
                is Turn -> item(p.key) { Pick(p.text, p.on, value = if (p.one) null else if (p.on) tr("On") else tr("Off"), note = p.note) { if (p.enabled) own.act(p.id, "check", JsonPrimitive(!p.on)) } }
                is Choose -> {
                    item(p.key) { Pick(p.label ?: p.options.getOrNull(p.at).orEmpty(), false, value = if (p.label == null) null else p.options.getOrNull(p.at).orEmpty(), icon = Icons.down) { if (p.enabled) open = if (open == p.id) -1 else p.id } }
                    if (open == p.id) items(p.options.size, key = { "${p.key} $it" }) { i -> Pick("   " + p.options[i], i == p.at) { open = -1; own.act(p.id, "select", JsonPrimitive(i)) } }
                }
                is Line -> item(p.key) { OwnLine(own, p) }
                is Bar -> item(p.key) { OwnBar(own, p, p.title != title) }
                is Slide -> item(p.key) { val by = (p.most / 20).coerceAtLeast(1); Dial(p.label.orEmpty(), "${p.value}", less = { own.act(p.id, "slide", JsonPrimitive((p.value - by).coerceAtLeast(0))) }, more = { own.act(p.id, "slide", JsonPrimitive((p.value + by).coerceAtMost(p.most))) }) }
                is Write -> item(p.key) { OwnField(own, p.node, p.label) }
            }
        } }
    }
}

/** What is typed goes to the extension once the person pauses; what the extension writes shows while they aren't in it. */
@Composable
private fun OwnField(own: OwnScreens, n: OwnNode, label: String?) {
    val type = LocalType.current
    val text = remember(n.id) { TextFieldState(n.s("text").orEmpty()) }
    var inside by remember { mutableStateOf(false) }; var sent by remember { mutableStateOf(n.s("text").orEmpty()) }
    val theirs = n.s("text").orEmpty()
    LaunchedEffect(theirs) { if (!inside && theirs != text.text.toString()) { sent = theirs; text.setTextAndPlaceCursorAtEnd(theirs) } }
    LaunchedEffect(text.text.toString()) { val t = text.text.toString(); if (t != sent) { delay(350); sent = t; own.act(n.id, "text", JsonPrimitive(t)) } }
    Column(Modifier.onFocusChanged { inside = it.hasFocus }) {
        if (label != null) Txt(label, type.small, Modifier.padding(bottom = 6.dp), 2)
        Field(text, n.s("hint").orEmpty(), Modifier.fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done, hidden = n.s("input") == "password") { val t = text.text.toString(); sent = t; own.act(n.id, "text", JsonPrimitive(t)); own.act(n.id, "submit") }
    }
}

/** A small button of an extension's: its icon, or its few words. */
@Composable
private fun OwnSmall(own: OwnScreens, s: Small) {
    val type = LocalType.current
    Box(Modifier.pressable(18.dp) { if (s.enabled) own.act(s.id, "click") }.background(Ink.raised, RoundedCornerShape(18.dp)).height(36.dp).widthIn(min = 36.dp).padding(horizontal = if (s.icon != null || s.text.length <= 2) 0.dp else 15.dp), Alignment.Center) {
        if (s.icon != null) Icon(s.icon, 15.dp, Ink.ivory, Modifier.graphicsLayer { rotationZ = if (s.flip) 180f else 0f }) else Txt(s.text, type.small.copy(color = Ink.ivory), maxLines = 1)
    }
}

/** A glyph its words begin with ("🔐 CinemaCity Login"), and the words. */
private fun glyphOf(t: String): Pair<String?, String> {
    val cut = t.indexOfFirst { it.isLetterOrDigit() }
    val head = if (cut > 0) t.substring(0, cut).trim() else ""
    return if (head.isNotEmpty() && head.length <= 4 && head.none { it in "([\"'#@+-" }) head to t.substring(cut).trim() else null to t
}
/** Whether [note] only says [text] again ("Tap to Login to CinemaCity" under "CinemaCity Login"). */
private fun echoes(note: String, text: String): Boolean {
    fun words(x: String) = x.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
    val t = words(text); val n = words(note)
    return t.isNotEmpty() && n.containsAll(t) && (n - t).size <= 2
}

/** A card to open: its glyph in a square of its own, its words, its value at the end. */
@Composable
private fun OwnCard(own: OwnScreens, p: Press) {
    val type = LocalType.current
    val (glyph, text) = glyphOf(p.text)
    val note = p.note?.let { n -> glyphOf(n).let { (g, w) -> if (g != null && g == glyph) w else n } }?.takeUnless { echoes(it, text) }
    Row(Modifier.fillMaxWidth().pressable(14.dp) { if (p.enabled) own.act(p.id, "click") }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (glyph != null) Box(Modifier.size(38.dp).background(Ink.base, RoundedCornerShape(10.dp)), Alignment.Center) { Txt(glyph, type.row) }
        Column(Modifier.weight(1f)) { Txt(text, type.label, maxLines = 2); if (note != null) Txt(note, type.small, Modifier.padding(top = 2.dp), if (LocalWide.current) 1 else 3) }
        if (p.value != null) Txt(p.value, type.small.copy(color = Ink.mute))
        Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

@Composable
private fun OwnBar(own: OwnScreens, p: Bar, titled: Boolean) {
    val type = LocalType.current
    @Composable fun one(s: Small) = OwnSmall(own, s)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        p.left.forEach { one(it) }
        Column(Modifier.weight(1f)) {
            if (titled && p.title != null) Txt(p.title, type.label, maxLines = 2)
            if (p.note != null) Txt(p.note, type.small, maxLines = 2)
        }
        p.right.forEach { one(it) }
    }
}

@Composable
private fun OwnLine(own: OwnScreens, p: Line) {
    val type = LocalType.current
    val t = p.turn
    Row(Modifier.fillMaxWidth().then(if (t != null) Modifier.pressable(14.dp) { if (t.enabled) own.act(t.id, "check", JsonPrimitive(!t.on)) } else Modifier).background(Ink.raised, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) { Txt(p.text, type.label, maxLines = 2); if (p.note != null) Txt(p.note, type.small, Modifier.padding(top = 2.dp), 2) }
        for (s in p.small) Box(Modifier.pressable(16.dp) { if (s.enabled) own.act(s.id, "click") }.background(Ink.base, RoundedCornerShape(16.dp)).height(34.dp).widthIn(min = 34.dp).padding(horizontal = if (s.icon != null) 0.dp else 10.dp), Alignment.Center) {
            if (s.icon != null) Icon(s.icon, 15.dp, Ink.mute, Modifier.graphicsLayer { rotationZ = if (s.flip) 180f else 0f }) else Txt(s.text, type.small.copy(color = Ink.ivory), maxLines = 1)
        }
        if (t != null) Txt(if (t.on) tr("On") else tr("Off"), type.small.copy(color = if (t.on) Ink.pandan else Ink.mute), Modifier.padding(start = 4.dp, end = 6.dp))
    }
}
