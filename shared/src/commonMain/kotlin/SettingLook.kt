package com.cinexdr

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/** Where a line of settings lies among those beside it: the group's ends are round, the lines between it nearly square. */
internal enum class End { Only, First, Middle, Last;
    val shape get() = if (Ink.cinema) RoundedCornerShape(27.dp) else when (this) { Only -> RoundedCornerShape(20.dp); First -> RoundedCornerShape(20.dp, 20.dp, 6.dp, 6.dp); Middle -> RoundedCornerShape(6.dp); Last -> RoundedCornerShape(6.dp, 6.dp, 20.dp, 20.dp) } }

/** Where the [Pick] or [Dial] being drawn lies in its group; none outside a [grouped] list. */
internal val LocalEnd = staticCompositionLocalOf<End?> { null }

/** The kind of an item that is a line of settings: lines one after another make a group. */
object SettingRow

/** A heading over a group, as on the first page of Settings. */
fun LazyListScope.heading(name: String) = item { Txt(name, LocalType.current.small.copy(fontSize = 13.sp, letterSpacing = .3.sp), Modifier.padding(start = 6.dp, top = 18.dp)) }

/** A word about the lines beside it: lined up with the headings, an "i" before it. */
fun LazyListScope.aside(text: String, top: Dp = 2.dp, bottom: Dp = 2.dp) = item {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = top, bottom = bottom), Arrangement.spacedBy(8.dp)) {
        Icon(Icons.info, 15.dp, Ink.mute, Modifier.padding(top = 1.dp))
        Txt(text, LocalType.current.small, Modifier.weight(1f), 5)
    }
}

/**
 * A list of settings whose items of the kind [SettingRow], one after another, are drawn as one group.
 * Its items are known before any is drawn, so each line knows its neighbours from the start. The list's own spacing should be none.
 */
fun LazyListScope.grouped(gap: Dp = 8.dp, build: LazyListScope.() -> Unit) {
    val all = Recorder().apply(build).all
    for ((i, e) in all.withIndex()) {
        val line = e.type == SettingRow
        val up = line && all.getOrNull(i - 1)?.type == SettingRow; val down = line && all.getOrNull(i + 1)?.type == SettingRow
        val end = if (!line) null else when { up && down -> End.Middle; up -> End.Last; down -> End.First; else -> End.Only }
        // The list isn't told the kind: it is for the groups alone.
        item(e.key) {
            Box(Modifier.padding(top = if (i == 0) 0.dp else if (up) (if (Ink.cinema) 7.dp else 2.dp) else gap).overNeighboursWhenLit()) {
                CompositionLocalProvider(LocalEnd provides end) { e.content(this@item) }
            }
        }
    }
}

/** Over its neighbours while in focus or under the mouse, so the ring around it shows whole: put on what the list itself places (an item's outermost box). */
@Composable
fun Modifier.overNeighboursWhenLit(): Modifier {
    var focused by remember { mutableStateOf(false) }; var hovered by remember { mutableStateOf(false) }
    return zIndex(if (focused || hovered) 1f else 0f).onFocusChanged { focused = it.hasFocus }
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Enter) hovered = true else if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) hovered = false } } }
}

private class Entry(val key: Any?, val type: Any?, val content: @Composable LazyItemScope.() -> Unit)

private class Recorder : LazyListScope {
    val all = mutableListOf<Entry>()
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) { all += Entry(key, contentType, content) }
    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
        for (j in 0 until count) all += Entry(key?.invoke(j), contentType(j)) { itemContent(j) }
    }
}

/** On or off, as a switch: the knob slides to the side that is on. */
@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val still = LocalStore.current.light
    val x by animateDpAsState(if (on) 18.dp else 0.dp, if (still) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = .7f, stiffness = 600f))
    val track by animateColorAsState(if (on) Ink.pandan else Ink.mute.copy(alpha = .35f))
    Box(modifier.size(44.dp, 26.dp).background(track, CircleShape).padding(3.dp)) {
        Box(Modifier.offset(x = x).size(20.dp).background(Color.White, CircleShape), Alignment.Center) {}
    }
}

private typealias Spring = androidx.compose.animation.core.Spring

/** The colours of the settings' pictures: the same in every room, as an app's icons are. */
internal object Hue {
    val blue = Color(0xFF4C8DFF); val violet = Color(0xFF8E6CFF); val pink = Color(0xFFFF5C93); val red = Color(0xFFFF5A4F)
    val orange = Color(0xFFFF8A3D); val amber = Color(0xFFE9A93A); val green = Color(0xFF2FBF71); val teal = Color(0xFF1DB3AC)
    val slate = Color(0xFF8A94A6); val telegram = Color(0xFF2AABEE); val discord = Color(0xFF5865F2)
}

/** A page's picture and its colour, as its line on the first page of Settings has them. */
internal val Part.icon get() = when (this) {
    Part.Player -> Icons.play; Part.Sync -> Icons.cloud; Part.Trackers -> Icons.pulse; Part.Watching -> Icons.clock; Part.Downloads -> Icons.download
    Part.Services -> Icons.key; Part.Appearance -> Icons.palette; Part.Network -> Icons.globe; Part.Advanced -> Icons.options; Part.Logs, Part.Licences -> Icons.paper
    Part.Servers -> Icons.server; Part.Backup -> Icons.box; Part.Live -> Icons.tv; Part.Novels -> Icons.book; Part.Manga -> Icons.picture; Part.Tabs -> Icons.home; Part.TitlePage -> Icons.film
}
internal val Part.hue get() = when (this) {
    Part.Player, Part.Live -> Hue.red; Part.Sync, Part.Watching, Part.Network -> Hue.blue; Part.Trackers -> Hue.pink; Part.Downloads, Part.Backup -> Hue.green
    Part.Services, Part.Novels -> Hue.amber; Part.Appearance, Part.Tabs, Part.TitlePage -> Hue.violet; Part.Manga -> Hue.teal
    Part.Advanced, Part.Logs, Part.Licences, Part.Servers -> Hue.slate
}
/** What a page is for: the words under its line on the first page. */
internal val Part.about: String? get() = when (this) {
    Part.Player -> tr("Playing, quality, sound, subtitles and skipping"); Part.Sync -> tr("Keep watching, lists, profiles and extensions on all your devices")
    Part.Trackers -> tr("Trakt, Simkl, AniList and MyAnimeList"); Part.Watching -> tr("What is kept, and the look for new episodes")
    Part.Downloads -> tr("Where they are kept, how large, and over what"); Part.Services -> tr("Subtitles, TMDB for Explore, and torrents")
    Part.Appearance -> tr("Colours, the home screen, and how much moves"); Part.Network -> tr("Secure DNS, a proxy and the GitHub mirror"); Part.Advanced -> tr("Logs and reset")
    Part.Logs -> tr("What the app has said lately, for finding faults"); Part.Licences -> tr("Free software under the GPL-3.0. It comes without any sources of its own")
    Part.Servers -> tr("Your own collection: Jellyfin, Emby, Plex, or folders on your NAS"); Part.Backup -> tr("Your lists, profiles and settings in a file, for another device or after installing again")
    Part.Live -> tr("Playlists (.m3u), the live channels of add-ons, and the row on Home"); Part.Novels -> tr("Text, paper, and the voice that reads aloud")
    Part.Manga -> tr("How pages fit and look, and how they turn"); Part.Tabs, Part.TitlePage -> null
}

/** A picture in its colour on a tile of it, as on the first page of Settings. */
@Composable
internal fun HueTile(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color, size: Dp = 38.dp) =
    Box(Modifier.size(size).background(hue.copy(alpha = if (Ink.light) .14f else .2f), RoundedCornerShape(size * if (Ink.cinema) .5f else .32f)), Alignment.Center) { Icon(icon, size * .53f, hue) }

/** The top of a page of Settings: the way back, its picture, its name, and what it is for. */
@Composable
fun SettingHead(part: Part, nav: Nav, about: String? = part.about, modifier: Modifier = Modifier) {
    val type = LocalType.current
    // The way back and the picture sit beside the name's first line; what it is for goes under the name, not under them.
    val line = with(androidx.compose.ui.platform.LocalDensity.current) { type.hero.lineHeight.toDp() }.coerceAtLeast(46.dp)
    Row(modifier.padding(bottom = 14.dp), Arrangement.spacedBy(14.dp), Alignment.Top) {
        Row(Modifier.height(line), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { BackKey(nav); HueTile(part.icon, part.hue, 46.dp) }
        androidx.compose.foundation.layout.Column(Modifier.weight(1f, fill = false)) {
            Box(Modifier.heightIn(min = line), contentAlignment = Alignment.CenterStart) { Txt(part.label, type.hero, maxLines = 2) }
            if (about != null) Txt(about, type.body, Modifier.padding(top = 6.dp), 3)
        }
    }
}

/** What a line is set to, in a pill; one that is on (signed in, a key of its own) in the accent, with a dot. */
@Composable
fun ValuePill(value: String, on: Boolean, modifier: Modifier = Modifier) {
    val type = LocalType.current
    Row(modifier.widthIn(max = 190.dp).background(if (on) Ink.pandan.copy(alpha = if (Ink.light) .16f else .14f) else Ink.line, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (on) Box(Modifier.size(6.dp).background(Ink.pandan, CircleShape))
        Txt(value, type.small.copy(color = if (on) Ink.pandan else Ink.ivory, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.weight(1f, fill = false))
    }
}

/** A field and its button as a line of a group: on the line's ground, with its corners for its place there. */
@Composable
fun FieldLine(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().background(Ink.raised, LocalEnd.current?.shape ?: RoundedCornerShape(20.dp)).padding(10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically, content = content)
