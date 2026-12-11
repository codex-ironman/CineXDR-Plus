package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The manga reader's settings, over the pages: on a phone from the bottom, in a wide window at the side, as the player's
 * are. This title's way of reading first (as its kind is read, or as chosen), then how pages look and are read, for
 * every title. [auto] is scrolling by itself, for now; [onAuto] turns it on or off.
 */
@Composable
internal fun ReaderPanel(r: Screen.Read, nav: Nav, guessed: Reading, mode: Reading, wide: Boolean, slices: Boolean, auto: Boolean, onAuto: (Boolean) -> Unit, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val tall = !LocalWide.current
    val p = store.prefs
    store.platform.BackHandler(true, onClose)
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, modifier: Modifier = Modifier, f: (T) -> Unit) = item(name, SettingRow) {
        Pick(name, false, value = label(now), modifier = modifier) { nav.sheet = Sheet(name, null, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }
    }
    val paged = mode != Reading.Strip
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } }, if (tall) Alignment.BottomCenter else Alignment.CenterEnd) {
        val shape = if (tall) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(0.dp)
        Column((if (tall) Modifier.fillMaxWidth().fillMaxHeight(.72f) else Modifier.width(420.dp).fillMaxHeight()).background(Ink.base, shape).pointerInput(Unit) { detectTapGestures { } }
            .then(if (tall) Modifier else Modifier.clearOfTop()).padding(top = 18.dp).keepsFocus()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(tr("Reader settings"), type.row, Modifier.weight(1f))
                PlayerKey(Icons.close, tr("Close"), 40, Ink.ivory, onClose)
            }
            // A narrow panel, even in a wide window: its lines' notes wrap as a phone's do.
            CompositionLocalProvider(LocalWide provides false) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 28.dp)) { grouped {
                heading(tr("This title"))
                // As its kind is read (removing what was chosen), or one of the ways.
                val chosen = p.readingOf[r.title.key]
                val ways = listOf<Reading?>(null) + Reading.entries
                choice(tr("Pages"), ways, chosen, { it?.label ?: tr("Automatic ({1})", guessed.label) }, modifier = Modifier.focusRequester(first)) { x ->
                    store.setPrefs { it.copy(readingOf = if (x == null) it.readingOf - r.title.key else it.readingOf + (r.title.key to x)) }
                }
                heading(tr("For every title"))
                mangaLook(store, nav, paged, wide && !slices, Auto(auto, onAuto))
            } } }
        }
    }
}

/** What every page is drawn with: around it, the words beside it, its colours, and its margins cut away. */
@Immutable
internal class PageLook(val ground: Color, val ink: Color, val filter: ColorFilter?, val crop: Boolean, /** Each picture's margins (by its file), once found. */ val crops: MutableMap<String, Crop>)
internal val LocalPageLook = staticCompositionLocalOf { PageLook(Color.Black, Color.White, null, false, mutableMapOf()) }

/** [ground] the colour around the pages, [app] the app's own. */
internal fun groundOf(g: PageGround, app: Color) = if (g == PageGround.Theme) app else Color(g.colour)
/** Dark words on a light ground. */
internal fun inkOn(ground: Color) = if ((ground.red * .3f + ground.green * .59f + ground.blue * .11f) > .55f) Color(0xFF17181C) else Color.White

internal fun filterOf(f: PageFilter): ColorFilter? = when (f) {
    PageFilter.None -> null
    PageFilter.Gray -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    PageFilter.Sepia -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        .393f, .769f, .189f, 0f, 0f,
        .349f, .686f, .168f, 0f, 0f,
        .272f, .534f, .131f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f)))
    PageFilter.Invert -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f)))
}

/** How much of a picture's width and height is plain margin on each side, 0 to 1. [None]: nothing to cut. */
@Immutable
internal data class Crop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val none get() = this == None
    /** The width over the height of what is left, of a picture [shape] (its width over its height). */
    fun shape(shape: Float) = shape * (1f - left - right) / (1f - top - bottom)
    companion object { val None = Crop(0f, 0f, 0f, 0f) }
}

/**
 * A scanned page's plain margins: rows and columns from each edge that are all the colour of its corner, where that is
 * white or black (a few stray dots allowed). Never more than leaves 40% of a side, which would be a light drawing
 * rather than a margin; [Crop.None] where there is little or nothing to cut.
 */
internal fun bordersOf(w: Int, h: Int, at: (x: Int, y: Int) -> Int): Crop {
    if (w < 8 || h < 8) return Crop.None
    val ground = at(0, 0)
    fun ch(c: Int, s: Int) = (c shr s) and 0xFF
    val light = ch(ground, 16) >= 200 && ch(ground, 8) >= 200 && ch(ground, 0) >= 200
    val dark = ch(ground, 16) <= 50 && ch(ground, 8) <= 50 && ch(ground, 0) <= 50
    if (!light && !dark) return Crop.None
    fun plain(c: Int) = abs(ch(c, 16) - ch(ground, 16)) <= 28 && abs(ch(c, 8) - ch(ground, 8)) <= 28 && abs(ch(c, 0) - ch(ground, 0)) <= 28
    val sx = maxOf(1, w / 240); val sy = maxOf(1, h / 240)
    fun rowPlain(y: Int, from: Int, to: Int): Boolean { var off = 0; var n = 0; var x = from; while (x < to) { n++; if (!plain(at(x, y))) off++; x += sx }; return off * 100 <= n }
    fun columnPlain(x: Int, from: Int, to: Int): Boolean { var off = 0; var n = 0; var y = from; while (y < to) { n++; if (!plain(at(x, y))) off++; y += sy }; return off * 100 <= n }
    var top = 0; while (top < h && rowPlain(top, 0, w)) top++
    if (top >= h) return Crop.None
    var bottom = h - 1; while (bottom > top && rowPlain(bottom, 0, w)) bottom--
    var left = 0; while (left < w && columnPlain(left, top, bottom + 1)) left++
    var right = w - 1; while (right > left && columnPlain(right, top, bottom + 1)) right--
    // A sliver of margin kept, so the drawing's own edge isn't touched.
    val keepX = w / 200; val keepY = h / 200
    left = maxOf(0, left - keepX); top = maxOf(0, top - keepY); right = minOf(w - 1, right + keepX); bottom = minOf(h - 1, bottom + keepY)
    if ((right - left + 1) * 10 < w * 4 || (bottom - top + 1) * 10 < h * 4) return Crop.None
    val c = Crop(left / w.toFloat(), top / h.toFloat(), (w - 1 - right) / w.toFloat(), (h - 1 - bottom) / h.toFloat())
    return if (maxOf(c.left, c.top, c.right, c.bottom) < .01f) Crop.None else c
}

/** A picture laid out larger than its room by [c] and moved, so its room shows what is inside the margins: clip the room. */
internal fun Modifier.cropped(c: Crop) = layout { m, room ->
    val w = room.maxWidth; val h = room.maxHeight
    val iw = (w / (1f - c.left - c.right)).roundToInt(); val ih = (h / (1f - c.top - c.bottom)).roundToInt()
    val placed = m.measure(Constraints.fixed(iw, ih))
    layout(w, h) { placed.place(-(c.left * iw).roundToInt(), -(c.top * ih).roundToInt()) }
}

/**
 * Pulled on past the end of the pages (or before the first): once far enough and let go, [onPull] with 1 (the next
 * chapter) or -1. A wheel or trackpad, which isn't let go, goes once it is pulled twice as far. [backwards]: a pager
 * laid out from the right, whose next page is to the left.
 */
internal class ChapterPull(private val vertical: Boolean, private val backwards: Boolean, private val room: Float, private val can: (Int) -> Boolean, private val onPull: (Int) -> Unit) : NestedScrollConnection {
    /** How far it is pulled: more than 0 towards the next chapter. */
    var far by mutableFloatStateOf(0f)
    /** A finger or the mouse's button is down. */
    var held = false
    val ready get() = abs(far) >= room
    private fun along(o: Offset) = if (vertical) -o.y else -o.x * (if (backwards) -1 else 1)
    private fun offset(d: Float) = if (vertical) Offset(0f, -d) else Offset(-d * (if (backwards) -1 else 1), 0f)
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        // Going back from a pull: what was pulled is undone first.
        val d = along(available)
        if (far == 0f || d == 0f || (far > 0) == (d > 0) || source != NestedScrollSource.UserInput) return Offset.Zero
        val take = if (abs(d) > abs(far)) -far else d
        far += take
        return offset(take)
    }
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // A finger's, a wheel's: not what a fling carries on with after it is let go.
        val d = along(available)
        if (d == 0f || source != NestedScrollSource.UserInput || !can(if (d > 0) 1 else -1)) return Offset.Zero
        far += d
        if (!held && abs(far) >= room * 2) { val way = if (far > 0) 1 else -1; far = 0f; onPull(way) }
        return available
    }
    override suspend fun onPreFling(available: Velocity): Velocity {
        val f = far; far = 0f
        if (abs(f) >= room) { onPull(if (f > 0) 1 else -1); return available }
        return Velocity.Zero
    }
}

/** [bordersOf] a picture as it was drawn (Coil's); [Crop.None] where it can't be read. Slow: not on the main thread. */
internal expect fun bordersOfImage(image: coil3.Image): Crop

/** Scrolling by itself, for now: on or off ([on]), where it can be turned on (the reader's panel, not Settings). */
internal class Auto(val on: Boolean, val turn: (Boolean) -> Unit)

/**
 * The manga reader's settings for every title, as lines of a [grouped] list: in the reader's panel, and in Settings,
 * Manga reader. [paged]: null where any way of reading may be the one (Settings), so all are shown. [twoHere]: two
 * pages side by side could be shown now (in Settings, always offered). [auto]: only in the reader.
 */
internal fun LazyListScope.mangaLook(store: Store, nav: Nav, paged: Boolean?, twoHere: Boolean, auto: Auto?, first: Modifier = Modifier) {
    val p = store.prefs; val look = p.reader
    fun set(f: (ReaderLook) -> ReaderLook) = store.setPrefs { it.copy(reader = f(it.reader)) }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, f: (ReaderLook) -> ReaderLook) = item(name, SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note) { set(f) } }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, about: String? = null, modifier: Modifier = Modifier, f: (T) -> Unit) = item(name, SettingRow) {
        Pick(name, false, value = label(now), note = note, modifier = modifier) { nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }
    }
    val pages = paged != false
    if (pages) choice(tr("Page fit"), PageFit.entries, look.fit, { it.label }, modifier = first, about = tr("Automatic shows a book's page whole in a wide window, and as wide as a phone's screen, scrolling down")) { x -> set { it.copy(fit = x) } }
    // In a wide window, page by page: one page or two side by side. This screen's.
    if (pages && twoHere) item("two", SettingRow) { Pick(tr("Two pages side by side"), p.twoPages, value = if (p.twoPages) tr("On") else tr("Off"), note = tr("In a wide window, as a book lies open")) { store.setPrefs { it.copy(twoPages = !it.twoPages) } } }
    if (pages) switch(tr("Crop borders"), look.crop, tr("The plain white or black margins around a scanned page")) { it.copy(crop = !it.crop) }
    switch(tr("Long strip for long pages"), look.stripWhenLong, tr("When a chapter's pages are a webtoon's tall slices")) { it.copy(stripWhenLong = !it.stripWhenLong) }
    // A long strip in a window: how wide its pages are. Its scroll bar is the app's (Appearance, Always show scroll bars).
    if (paged != true && store.platform.hasWindow) {
        choice(tr("Page width"), listOf(0, 600, 700, 800, 900, 1000, 1200, -1), look.width, { if (it == 0) tr("Automatic") else if (it < 0) tr("As wide as the window") else "$it" },
            about = tr("How wide a long strip's pages are. Automatic is narrower than a wide window, as a webtoon's site has it")) { x -> set { it.copy(width = x) } }
    }
    choice(tr("Background"), PageGround.entries, look.ground, { it.label }) { x -> set { it.copy(ground = x) } }
    choice(tr("Colour filter"), PageFilter.entries, look.filter, { it.label }) { x -> set { it.copy(filter = x) } }
    choice(tr("Tint"), PageTint.entries, look.tint, { it.label }, tr("A colour over the pages, as a night light")) { x -> set { it.copy(tint = x) } }
    if (look.tint != PageTint.None) item("tint strength", SettingRow) { NumberDial(tr("Tint strength"), look.tintStrength, 10..80, 10) { v -> set { it.copy(tintStrength = v) } } }
    item("light", SettingRow) {
        Dial(tr("Brightness"), listOf(-1) + (1..10).map { it * 10 }, look.light, { if (it < 0) tr("As the system") else "$it%" },
            note = if (store.platform.hasWindow) tr("Darkens the pages; the screen itself is the system's") else null) { v -> set { it.copy(light = v) } }
    }
    heading(tr("While reading"))
    switch(tr("Page number"), look.pageNumber, tr("At the bottom while the bars are hidden")) { it.copy(pageNumber = !it.pageNumber) }
    switch(tr("Load the whole chapter at once"), look.loadAll, tr("Every page is fetched as the chapter opens, so none waits as you scroll")) { it.copy(loadAll = !it.loadAll) }
    switch(tr("Pull to change chapter"), look.pull, tr("Pulled on past the last page, the next chapter opens; before the first, the one before")) { it.copy(pull = !it.pull) }
    auto?.let { a -> item("auto", SettingRow) { Pick(tr("Scroll by itself"), a.on, value = if (a.on) tr("On") else tr("Off"), note = tr("Until the end of the chapter, or until you turn it off")) { a.turn(!a.on) } } }
    item("speed", SettingRow) { NumberDial(if (auto == null) tr("Speed of scrolling by itself") else tr("Speed"), look.speed, 1..10, 1, { "$it" }) { v -> set { it.copy(speed = v) } } }
    if (store.platform.volumeKeys) {
        switch(tr("Volume keys turn pages"), look.volumeKeys, tr("Down for the next page")) { it.copy(volumeKeys = !it.volumeKeys) }
        if (look.volumeKeys) switch(tr("The other way round"), look.volumeInverted, tr("Up for the next page")) { it.copy(volumeInverted = !it.volumeInverted) }
    }
    switch(tr("Keep the screen on"), look.awake) { it.copy(awake = !it.awake) }
    // A computer's window fills the screen or not, as it does anywhere in the app; a phone hides its bars.
    if (store.platform.hasWindow) { if (auto != null) item("full", SettingRow) { Pick(tr("Full screen"), store.platform.full, value = if (store.platform.full) tr("On") else tr("Off")) { store.platform.toggleFull() } } }
    else switch(tr("Full screen"), look.fullScreen, tr("The system's bars are hidden while reading")) { it.copy(fullScreen = !it.fullScreen) }
}
