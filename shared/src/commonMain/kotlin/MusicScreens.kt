package com.cinexdr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Music's own signs. */
object MusicIcons {
    val heart = Icons.huge("M2 8.69444C2 13.0348 7.58942 17.858 10.4107 19.9677C11.3601 20.6776 12.6399 20.6776 13.5893 19.9677C16.4106 17.858 22 13.0348 22 8.69444C22 5.82563 19.8947 3.5 17 3.5C15.5 3.5 14 4 12 6C10 4 8.5 3.5 7 3.5C4.10526 3.5 2 5.82563 2 8.69444Z", solid = true) // Favourite
    val heartLine = Icons.huge("M2 8.69444C2 13.0348 7.58942 17.858 10.4107 19.9677C11.3601 20.6776 12.6399 20.6776 13.5893 19.9677C16.4106 17.858 22 13.0348 22 8.69444C22 5.82563 19.8947 3.5 17 3.5C15.5 3.5 14 4 12 6C10 4 8.5 3.5 7 3.5C4.10526 3.5 2 5.82563 2 8.69444Z") // Favourite
    val shuffle = Icons.huge("M19.5576 4L20.4551 4.97574C20.8561 5.41165 21.0566 5.62961 20.9861 5.81481C20.9155 6 20.632 6 20.0649 6C18.7956 6 17.2771 5.79493 16.1111 6.4733C15.3903 6.89272 14.8883 7.62517 14.0392 9M3 18H4.58082C6.50873 18 7.47269 18 8.2862 17.5267C9.00708 17.1073 9.50904 16.3748 10.3582 15", "M19.5576 20L20.4551 19.0243C20.8561 18.5883 21.0566 18.3704 20.9861 18.1852C20.9155 18 20.632 18 20.0649 18C18.7956 18 17.2771 18.2051 16.1111 17.5267C15.2976 17.0534 14.7629 16.1815 13.6935 14.4376L10.7038 9.5624C9.63441 7.81853 9.0997 6.9466 8.2862 6.4733C7.47269 6 6.50873 6 4.58082 6H3") // Shuffle
    val repeat = Icons.huge("M16.3884 3L17.3913 3.97574C17.8393 4.41165 18.0633 4.62961 17.9844 4.81481C17.9056 5 17.5888 5 16.9552 5H9.19422C5.22096 5 2 8.13401 2 12C2 13.4872 2.47668 14.8662 3.2895 16", "M7.61156 21L6.60875 20.0243C6.16074 19.5883 5.93673 19.3704 6.01557 19.1852C6.09441 19 6.4112 19 7.04478 19H14.8058C18.779 19 22 15.866 22 12C22 10.5128 21.5233 9.13383 20.7105 8") // Repeat
    val repeatOne = Icons.huge("M16.3884 3L17.3913 3.97574C17.8393 4.41165 18.0633 4.62961 17.9844 4.81481C17.9056 5 17.5888 5 16.9552 5H9.19422C5.22096 5 2 8.13401 2 12C2 13.4872 2.47668 14.8662 3.2895 16", "M7.61156 21L6.60875 20.0243C6.16074 19.5883 5.93673 19.3704 6.01557 19.1852C6.09441 19 6.4112 19 7.04478 19H14.8058C18.779 19 22 15.866 22 12C22 10.5128 21.5233 9.13383 20.7105 8", "M13 15L13 9.31633C13 9.05613 12.7178 8.90761 12.52 9.06373L11 10.2636") // RepeatOne01
    val dots = Icons.huge("M11.9967 12.5V12M11.9967 6.5V6M11.9967 18.5V18M12.9967 12.5C12.9967 11.9477 12.549 11.5 11.9967 11.5C11.4444 11.5 10.9967 11.9477 10.9967 12.5C10.9967 13.0523 11.4444 13.5 11.9967 13.5C12.549 13.5 12.9967 13.0523 12.9967 12.5ZM12.9967 6.5C12.9967 5.94772 12.549 5.5 11.9967 5.5C11.4444 5.5 10.9967 5.94772 10.9967 6.5C10.9967 7.05228 11.4444 7.5 11.9967 7.5C12.549 7.5 12.9967 7.05228 12.9967 6.5ZM12.9967 18.5C12.9967 17.9477 12.549 17.5 11.9967 17.5C11.4444 17.5 10.9967 17.9477 10.9967 18.5C10.9967 19.0523 11.4444 19.5 11.9967 19.5C12.549 19.5 12.9967 19.0523 12.9967 18.5Z") // MoreVertical
    val queue = Icons.huge("M2 3L20 3", "M2 10L15 10", "M2 17L9 17", "M18.25 19C18.25 20.6569 16.8509 22 15.125 22C13.3991 22 12 20.6569 12 19C12 17.3431 13.3991 16 15.125 16C16.8509 16 18.25 17.3431 18.25 19ZM18.25 19V10C18.6667 10.6 19 13.12 22 13.6") // Playlist03
    val words = Icons.huge("M3 3H21", "M3 9H11", "M3 15H21", "M3 21H11") // TextAlignLeft
    val sparkle = Icons.huge("M12 3L13.7 8.3L19 10L13.7 11.7L12 17L10.3 11.7L5 10L10.3 8.3Z", "M18.5 15L19.2 16.8L21 17.5L19.2 18.2L18.5 20L17.8 18.2L16 17.5L17.8 16.8Z", "M5.5 2L6.1 3.4L7.5 4L6.1 4.6L5.5 6L4.9 4.6L3.5 4L4.9 3.4Z") // Sparkles: the hologram
    val note = Icons.huge("M3 18.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0z", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z", "M10 18.5L10 7C10 6.07655 10 5.61483 10.2635 5.32794C10.5269 5.04106 11.0175 4.9992 11.9986 4.91549C16.022 4.57222 18.909 3.26005 20.3553 2.40978C20.6508 2.236 20.7986 2.14912 20.8993 2.20672C21 2.26432 21 2.4315 21 2.76587V16", "M10 10C15.8667 10 19.7778 7.66667 21 7") // MusicNote03
    val person = Icons.huge("M20 21.0001C19.713 17.269 16.7289 14.3151 12.995 14.0662L12 13.9999C11.6446 14.0096 11.3134 14.0225 11.0008 14.0378C7.3 14.2192 4.28417 17.3057 4 21.0001", "M8 6.99988a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z") // User
    val radio = Icons.huge("M2 13C2 9.70017 2 8.05025 2.87868 7.02513C3.75736 6 5.17157 6 8 6H16C18.8284 6 20.2426 6 21.1213 7.02513C22 8.05025 22 9.70017 22 13C22 16.2998 22 17.9497 21.1213 18.9749C20.2426 20 18.8284 20 16 20H8C5.17157 20 3.75736 20 2.87868 18.9749C2 17.9497 2 16.2998 2 13Z", "M6 20V22M18 20V22", "M5 6L19 2", "M9 11H6", "M12 13a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z", "M7.125 15H7M7.25 15C7.25 15.1381 7.13807 15.25 7 15.25C6.86193 15.25 6.75 15.1381 6.75 15C6.75 14.8619 6.86193 14.75 7 14.75C7.13807 14.75 7.25 14.8619 7.25 15Z") // Radio02
}

/** Corners of music's pictures: near square, as sleeves are. */
private val Sleeve = 6.dp

/** A picture of music, round for an artist or a station; a plain sleeve with a note where there is none. */
@Composable
fun Art(name: String, url: String?, size: Dp, round: Boolean = false, radius: Dp = Sleeve, modifier: Modifier = Modifier) {
    if (url != null) return Poster(Title(name, url, "music", url), size, size, modifier, url, if (round) size / 2 else radius)
    Box(modifier.size(size).background(if (Ink.light) Ink.line else Ink.raised, if (round) CircleShape else RoundedCornerShape(radius)), Alignment.Center) {
        Icon(if (round) MusicIcons.person else MusicIcons.note, size * .3f, Ink.mute.copy(alpha = .7f))
    }
}

/** A cover's own colour: its most vivid part, kept dark enough to read white on (light enough to read ink on, in a light room). */
@Composable
fun rememberCoverColour(art: String?): State<Color> {
    val context = coil3.compose.LocalPlatformContext.current
    var found by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(art) {
        if (art == null) { found = null; return@LaunchedEffect }
        val image = (coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(art).size(24, 24).software().memoryCacheKey("colour:$art").build()) as? coil3.request.SuccessResult)?.image ?: return@LaunchedEffect
        found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coverColour(image.asSoftwareBitmap()) }
    }
    val dark = !Ink.light
    return androidx.compose.animation.animateColorAsState(found?.let { c -> toneFor(c, dark) } ?: Ink.base, androidx.compose.animation.core.tween(600))
}

/** The hue most of the picture leans to, weighted to what is vivid and neither near black nor near white. */
internal fun coverColour(b: androidx.compose.ui.graphics.ImageBitmap): Color? {
    val px = IntArray(b.width * b.height); b.readPixels(px)
    var x = 0.0; var y = 0.0; var weight = 0.0; var sat = 0.0
    for (p in px) {
        val r = (p shr 16 and 255) / 255f; val g = (p shr 8 and 255) / 255f; val bl = (p and 255) / 255f
        val max = maxOf(r, g, bl); val min = minOf(r, g, bl); val l = (max + min) / 2; val d = max - min
        if (d < .08f || l < .08f || l > .94f) continue
        val sv = d / (1 - kotlin.math.abs(2 * l - 1)).coerceAtLeast(.01f)
        val h = when (max) { r -> ((g - bl) / d).mod(6f); g -> (bl - r) / d + 2; else -> (r - g) / d + 4 } * 60
        val w = sv * (1 - kotlin.math.abs(l - .5f))
        x += kotlin.math.cos((h * kotlin.math.PI / 180)) * w; y += kotlin.math.sin((h * kotlin.math.PI / 180)) * w; weight += w; sat += sv * w
    }
    if (weight < .5) return null
    val hue = (((kotlin.math.atan2(y, x) * 180 / kotlin.math.PI) + 360) % 360).toFloat()
    return Color.hsl(hue, (sat / weight).toFloat().coerceIn(0f, 1f), .5f)
}

/** [c] as a ground to write on. */
private fun toneFor(c: Color, dark: Boolean): Color {
    val r = c.red; val g = c.green; val b = c.blue; val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
    val h = if (d == 0f) 0f else when (max) { r -> ((g - b) / d).mod(6f); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60
    val s = if (d == 0f) 0f else d / (1 - kotlin.math.abs(max + min - 1)).coerceAtLeast(.01f)
    return Color.hsl(h, (s * .75f).coerceIn(.18f, .62f), if (dark) .27f else .82f)
}

/** Behind a page or the player: the colour of its cover at the top, into the ground below. */
@Composable
fun Modifier.coverLight(name: String, art: String?, deep: Float = .62f): Modifier {
    val c by rememberCoverColour(art)
    return this.background(Ink.base).drawBehind { drawRect(Brush.verticalGradient(0f to c, deep to Ink.base, endY = size.height)) }
}

/** A round button that plays: the one thing on a page in the accent. */
@Composable
private fun PlayDisc(size: Dp = 56.dp, enabled: Boolean = true, playing: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.pressable(size / 2) { if (enabled) onClick() }.size(size).background(if (enabled) Ink.pandan else Ink.line, CircleShape), Alignment.Center) {
        Icon(if (playing) Icons.pause else Icons.play, size * .42f, Ink.on)
    }

/** A sign that does something, with nothing behind it. */
@Composable
private fun Tap(icon: ImageVector, on: Boolean = false, size: Dp = 22.dp, tint: Color? = null, said: String? = null, onClick: () -> Unit) =
    Box(Modifier.pressable(22.dp, onClick = onClick).size(44.dp).then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier), Alignment.Center) { Icon(icon, size, tint ?: if (on) Ink.pandan else Ink.ivory) }

private fun length(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}" else "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

/** What can be done with a song: play next, queue, like, a playlist, its artist and album. */
fun songSheet(store: Store, nav: Nav, s: Song, inList: Pair<String, Int>? = null) {
    val m = store.music
    nav.sheet = Sheet(s.title, s.artist, listOfNotNull(
        tr("Play next") to { m.player.playNext(listOf(s)); store.notice = tr("Plays next") },
        tr("Add to queue") to { m.player.add(listOf(s)); store.notice = tr("Added to the queue") },
        (if (m.saved.likes(s)) tr("Remove from Liked songs") else tr("Add to Liked songs")) to { m.like(s) },
        tr("Add to a playlist") to { addToSheet(store, nav, listOf(s)) },
        if (s.keepable && store.downloads.song(s) == null) tr("Download") to { store.downloads.addSongs(listOf(s)) } else null,
        inList?.let { (id, i) -> tr("Remove from this playlist") to { m.removeFrom(id, i) } },
        s.artistId?.let { a -> tr("Go to the artist") to { nav.push(Screen.MusicOf(MusicItem(MusicKind.Artist, a, s.artist ?: s.title, s.source))) } },
        s.albumId?.let { a -> tr("Go to the album") to { nav.push(Screen.MusicOf(MusicItem(MusicKind.Album, a, s.album ?: s.title, s.source, s.artist, s.art))) } },
    ))
}

/** One of the person's playlists to put [songs] in, or a new one. */
fun addToSheet(store: Store, nav: Nav, songs: List<Song>) {
    val m = store.music
    nav.sheet = Sheet(tr("Add to a playlist"), null, listOf(tr("New playlist") to { val id = m.newList(tr("My playlist {1}", m.saved.lists.size + 1), songs); nav.push(Screen.OwnMusic(id)); store.notice = tr("Added") }) +
        m.saved.lists.map { l -> l.name to { m.addTo(l.id, songs); store.notice = tr("Added to {1}", l.name) } })
}

/** A song as a line of a list: its picture or number, name, artist, length, and what can be done with it. */
@Composable
fun SongLine(s: Song, number: Int?, modifier: Modifier = Modifier, onMore: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val now = store.music.player.now?.key == s.key
    Row(modifier.fillMaxWidth().pressable(8.dp, onLong = onMore, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (number != null) Box(Modifier.width(24.dp), Alignment.Center) { if (now) Icon(MusicIcons.note, 15.dp, Ink.pandan) else Txt("$number", type.small.copy(textAlign = TextAlign.Center, color = Ink.mute.copy(alpha = .8f))) }
        else Art(s.title, s.art, 46.dp, round = s.live, radius = 4.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.title, type.label.copy(color = if (now) Ink.pandan else Ink.ivory))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (store.music.saved.likes(s)) Icon(MusicIcons.heart, 12.dp, Ink.pandan)
                if (store.downloads.song(s)?.state == Saved2.Done) Icon(Icons.download, 12.dp, Ink.pandan)
                Txt(listOfNotNull(s.artist, s.album.takeIf { number == null }).joinToString(" · ").ifEmpty { if (s.live) tr("Live") else "" }, type.small)
            }
        }
        if (s.ms > 0) Txt(length(s.ms), type.small.copy(color = Ink.mute.copy(alpha = .8f)))
        Box(Modifier.pressable(18.dp, onClick = onMore).size(36.dp), Alignment.Center) { Icon(MusicIcons.dots, 18.dp, Ink.mute) }
    }
}

/** A card of a row: a song, album, artist, playlist, genre or station. */
@Composable
fun MusicCard(name: String, sub: String?, art: String?, w: Dp, round: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    val center = if (round) TextAlign.Center else TextAlign.Start
    Column(Modifier.width(w).pressable(10.dp, onLong = onLong, onClick = onClick), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        Art(name, art, w, round)
        Txt(name, type.label.copy(textAlign = center), Modifier.padding(top = 10.dp), maxLines = 1)
        if (sub != null) Txt(sub, type.small.copy(textAlign = center, color = Ink.mute))
    }
}

/** Deep, quiet colours for genres, one each by its name. */
private val tileColours = listOf(0xFF3B2A5C, 0xFF1F4E5F, 0xFF5C2E2E, 0xFF2E4A2E, 0xFF4A3B1F, 0xFF1F2E5C, 0xFF5C1F4A, 0xFF2E5C55, 0xFF4F4F2A, 0xFF3D2B47, 0xFF294236, 0xFF55361F).map { Color(it) }

/** A genre or kind of radio: a flat tile in its own colour, its name at the top. */
@Composable
private fun GenreTile(name: String, i: Int, onClick: () -> Unit) {
    val wide = LocalWide.current
    Box(Modifier.width(if (wide) 176.dp else 148.dp).height(if (wide) 100.dp else 86.dp).pressable(8.dp, onClick = onClick).background(tileColours[(name.hashCode() and 0x7fffffff) % tileColours.size], RoundedCornerShape(8.dp)).padding(14.dp)) {
        Txt(name, LocalType.current.label.copy(color = Color.White, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 2)
    }
}

/** What was played lately, as tiles two (or four) to a line: one touch plays it. */
@Composable
private fun QuickPicks(songs: List<Song>, edge: Dp) {
    val p = LocalStore.current.music.player; val type = LocalType.current
    val across = if (LocalWide.current) 4 else 2
    Column(Modifier.padding(horizontal = edge).padding(top = 4.dp, bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (line in songs.take(across * 2).chunked(across)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (s in line) {
                val now = p.now?.key == s.key
                Row(Modifier.weight(1f).height(56.dp).pressable(6.dp) { p.play(songs, songs.indexOf(s)) }.background(if (Ink.light) Ink.line else Ink.raised, RoundedCornerShape(6.dp)), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Art(s.title, s.art, 56.dp, radius = 6.dp)
                    Txt(s.title, type.label.copy(fontSize = 13.sp, color = if (now) Ink.pandan else Ink.ivory), Modifier.weight(1f).padding(end = 8.dp), maxLines = 2)
                }
            }
            repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** A row of Music's home, as BitChord lays each kind out: songs four to a column, moods as coloured tiles, videos wide, the rest as square cards. */
@Composable
fun MusicRow(shelf: MusicShelf, edge: Dp, nav: Nav, big: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val w = if (wide) 176.dp else 156.dp
    val roundW = if (wide) 150.dp else 132.dp
    val songsOnly = shelf.items.isEmpty() && shelf.tracks.isNotEmpty()
    val videos = songsOnly && shelf.tracks.count { it.genre == "video" } > shelf.tracks.size / 2
    val moods = shelf.items.isNotEmpty() && shelf.items.all { it.kind == MusicKind.Genre }
    Column(Modifier.padding(bottom = 26.dp)) {
        Txt(shelf.name, type.row.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold), Modifier.padding(start = edge, end = edge, top = 10.dp, bottom = 12.dp), maxLines = 2)
        when {
            // Quick picks, Recently played: four songs to a column, columns side by side.
            songsOnly && !videos -> BoxWithConstraints {
                val colW = if (wide) 380.dp else maxWidth - edge * 2 - 28.dp
                LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(shelf.tracks.chunked(4), key = { i, _ -> "c$i" }) { c, col ->
                        Column(Modifier.width(colW)) { col.forEachIndexed { j, s -> CompactSong(s, { songSheet(store, nav, s) }) { store.music.player.play(shelf.tracks, c * 4 + j) } } }
                    }
                }
            }
            moods -> LazyHorizontalGrid(GridCells.Fixed(2), Modifier.height(if (wide) 136.dp else 124.dp), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shelf.items, key = { it.key }) { m -> MoodTile(m) { nav.push(Screen.MusicOf(m)) } }
            }
            else -> LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (shelf.tracks.isNotEmpty()) itemsIndexed(shelf.tracks, key = { i, s -> "$i" + s.key }) { i, s ->
                    if (s.genre == "video") VideoCard(s, { songSheet(store, nav, s) }) { store.music.player.play(shelf.tracks, i) }
                    else MusicCard(s.title, s.artist, s.art, if (s.live) roundW else w, s.live, { songSheet(store, nav, s) }) { store.music.player.play(shelf.tracks, i) }
                }
                itemsIndexed(shelf.items, key = { _, it -> it.key }) { i, it ->
                    if (big) TopPick(it) { nav.push(Screen.MusicOf(it)) }
                    else if (it.kind == MusicKind.Genre || it.kind == MusicKind.Stations && it.art == null) GenreTile(it.name, i) { nav.push(Screen.MusicOf(it)) }
                    else MusicCard(it.name, it.sub ?: it.kind.label, it.art, if (it.kind == MusicKind.Artist) roundW else w, it.kind == MusicKind.Artist) { nav.push(Screen.MusicOf(it)) }
                }
            }
        }
    }
}

/** A song in a column of four: its cover, name and artist, and more at its end. */
@Composable
private fun CompactSong(s: Song, more: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val p = LocalStore.current.music.player
    val now = p.now?.key == s.key
    Row(Modifier.fillMaxWidth().pressable(8.dp, onLong = more, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (s.genre == "video") Box(Modifier.width(85.dp).height(48.dp)) { Poster(Title(s.title, s.art ?: "", "music", s.art), 85.dp, 48.dp, Modifier, s.art, 7.dp) }
        else Art(s.title, s.art, 48.dp, radius = 7.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.title, type.label.copy(fontSize = 16.sp, color = if (now) Ink.pandan else Ink.ivory), maxLines = 1)
            Txt(s.artist.orEmpty(), type.small.copy(color = Ink.mute, fontSize = 14.sp), maxLines = 1)
        }
        Box(Modifier.size(36.dp).pressable(18.dp, onClick = more), Alignment.Center) { Icon(MusicIcons.dots, 18.dp, Ink.mute) }
    }
}

/** A music video: its frame at 16:9, its name and artist under it. */
@Composable
private fun VideoCard(s: Song, more: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.width(248.dp).pressable(12.dp, onLong = more, onClick = onClick)) {
        Poster(Title(s.title, s.art ?: "", "music", s.art), 248.dp, 140.dp, Modifier, s.art, 12.dp)
        Txt(s.title, type.label.copy(fontSize = 15.sp), Modifier.padding(top = 10.dp), maxLines = 1)
        Txt(s.artist.orEmpty(), type.small.copy(color = Ink.mute), maxLines = 1)
    }
}

/** A mood or genre: a tile in YouTube Music's own colour for it. */
@Composable
private fun MoodTile(m: MusicItem, onClick: () -> Unit) {
    val c = m.sub?.removePrefix("#")?.toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: tileColours[(m.name.hashCode() and 0x7fffffff) % tileColours.size]
    Box(Modifier.width(if (LocalWide.current) 190.dp else 160.dp).fillMaxHeight().pressable(10.dp, onClick = onClick)
        .background(Brush.linearGradient(listOf(lerp(c, Color.Black, .25f), lerp(c, Color.Black, .6f))), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp), Alignment.CenterStart) {
        Box(Modifier.align(Alignment.CenterStart).width(4.dp).height(26.dp).background(c, RoundedCornerShape(2.dp)))
        Txt(m.name, LocalType.current.label.copy(color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold), Modifier.padding(start = 14.dp), maxLines = 2)
    }
}

/** Top picks: a big card, its picture filling it, its name over the foot of it. */
@Composable
private fun TopPick(it: MusicItem, onClick: () -> Unit) {
    val type = LocalType.current
    val w = if (LocalWide.current) 260.dp else 230.dp; val h = w * 1.25f
    val colour = rememberCoverColour(it.art).value
    Box(Modifier.size(w, h).pressable(16.dp, onClick = onClick).background(colour, RoundedCornerShape(16.dp))) {
        if (it.art != null) Poster(Title(it.name, it.art, "music", it.art), w, w, Modifier, it.art, 16.dp)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .5f to Color.Transparent, .8f to colour, 1f to colour), RoundedCornerShape(16.dp)))
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Txt(it.kind.label.uppercase(), type.small.copy(color = Color.White.copy(alpha = .7f), fontSize = 11.sp, fontWeight = FontWeight.Bold))
            Txt(it.name, type.title.copy(color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold), maxLines = 2)
            it.sub?.let { s -> Txt(s, type.small.copy(color = Color.White.copy(alpha = .75f)), maxLines = 2) }
        }
    }
}

/** YouTube Music, not signed in: what signing in with Google brings, and the way to it. */
@Composable
private fun SignInBanner(edge: Dp, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.padding(horizontal = edge, vertical = 8.dp).fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFFB3123A), Color(0xFF5B21B6), Color(0xFF1E3A8A))), RoundedCornerShape(18.dp)).padding(18.dp)) {
        Txt(tr("Sign in with Google"), type.title.copy(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold))
        Txt(tr("Your mixes, likes, playlists and what you played, from YouTube Music."), type.body.copy(color = Color.White.copy(alpha = .85f)), Modifier.padding(top = 4.dp), maxLines = 3)
        Box(Modifier.padding(top = 14.dp).background(Color.White, RoundedCornerShape(20.dp)).pressable(20.dp, onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp)) {
            Txt(tr("Sign in"), type.label.copy(color = Color.Black, fontWeight = FontWeight.Bold))
        }
    }
}

/** The Music tab: its sources, a search across them, and the person's own music. */
@Composable
fun MusicScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val edge = if (LocalWide.current) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<MusicSource>>(emptyList()) }
    LaunchedEffect(store.saved.servers) { sources = m.sources.all() }
    var refreshing by remember(m.shown, store.saved.profile, m.sources.youtube.sessionRevision) { mutableStateOf(false) }
    suspend fun refreshMusic(force: Boolean) {
        if (refreshing || m.searching) return
        refreshing = true
        try {
            if (force && m.found != null) m.search()
            else m.home(again = force)
        } finally {
            refreshing = false
        }
    }
    LaunchedEffect(m.shown, store.saved.profile, m.sources.youtube.sessionRevision) { refreshMusic(false) }
    val (pulls, pullMark) = rememberPull(refreshing || m.searching) {
        scope.launch { refreshMusic(true) }
    }
    val list = rememberLazyListState()
    // Near the end of home, the next part of it.
    LaunchedEffect(list, m.shown) {
        snapshotFlow {
            val layout = list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            m.nextPage?.takeIf { m.shown == m.sources.youtube.id && !m.searching && m.found == null &&
                last >= 0 && last >= layout.totalItemsCount - 3 }
        }.collect { if (it != null) m.more() }
    }
    LaunchedEffect(Unit) { runCatching { m.sources.youtube.loadAccount() } }
    val focus = LocalFocusManager.current
    val suggestionCache = remember(m.sources.youtube.sessionRevision, store.saved.profile) { SuggestionCache() }
    fun submit(value: String) {
        val term = value.trim()
        if (term.isBlank()) return
        m.query.edit { replace(0, length, term) }
        focus.clearFocus()
        scope.launch { m.search() }
    }
    val requester = remember { FocusRequester() }
    var focusSearch by remember { mutableStateOf(false) }
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.roundToPx() }
    val scrolled by remember(list, threshold) { derivedStateOf {
        list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset >= threshold
    } }
    Box(Modifier.fillMaxSize()) {
        val refreshable = m.shown != MusicStore.LIBRARY || m.found != null
        LazyColumn(Modifier.fillMaxSize().ground().then(if (refreshable) pulls else Modifier).scrollBar(list),
            list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item {
                val yt = m.sources.youtube
                Row(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 22.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Txt(tr("Music"), type.hero.copy(fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Black), Modifier.weight(1f))
                    if (m.player.now != null) Tap(MusicIcons.note, on = true) { m.player.open = true }
                    val who = yt.account
                    if (yt.signedIn) Box(Modifier.size(38.dp).pressable(19.dp) {
                        nav.sheet = Sheet(who?.first ?: tr("Google account"), null, listOf(tr("Stay signed in") to {}, tr("Sign out") to { scope.launch { yt.signOut() }; Unit }))
                    }, Alignment.Center) { if (who?.second != null) Art(who.first, who.second, 38.dp, round = true) else Icon(MusicIcons.person, 22.dp, Ink.ivory) }
                    else Box(Modifier.background(Ink.raised, RoundedCornerShape(18.dp)).pressable(18.dp) { scope.launch { yt.signIn() } }.padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(tr("Sign in"), type.label.copy(fontSize = 14.sp)) }
                }
            }
            item {
                var typing by remember { mutableStateOf(false) }
                Column(Modifier.onFocusChanged { typing = it.hasFocus }.focusGroup()) {
                    Field(m.query, tr("Songs, artists, albums, radio"),
                        Modifier.padding(horizontal = edge).fillMaxWidth().focusRequester(requester),
                        icon = Icons.search, onClear = { m.query.edit { replace(0, length, "") }; m.clearSearch() }) {
                        submit(m.query.text.toString())
                    }
                    LaunchedEffect(focusSearch) {
                        if (focusSearch) { requester.requestFocus(); focusSearch = false }
                    }
                    if (typing && m.shown == m.sources.youtube.id) {
                        val recent = m.saved.recent
                        val shelves = m.rows[m.shown]
                        val local = remember(recent, shelves) {
                            buildList<String> {
                                fun track(song: Song) {
                                    add(song.title)
                                    song.artist?.let { add(it) }
                                    song.album?.let { add(it) }
                                }
                                recent.filter { it.source == m.sources.youtube.id }.forEach { track(it) }
                                shelves.orEmpty().take(10).forEach { shelf ->
                                    shelf.tracks.forEach { track(it) }
                                    shelf.items.forEach { add(it.name) }
                                }
                            }
                        }
                        SearchSuggestions(m.query.text.toString().trim(), local, suggestionCache, edge) { submit(it) }
                    }
                }
            }
            val searched = m.found
            if (m.searching && (!refreshing || searched == null)) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
            else if (searched != null) found(searched, edge, nav, store)
            else {
                item {
                    // The sources as words, the one shown in full ink and underlined in the accent.
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).padding(top = 18.dp, bottom = 18.dp), Arrangement.spacedBy(22.dp)) {
                        SourceTab(tr("Your music"), m.shown == MusicStore.LIBRARY) { m.shown = MusicStore.LIBRARY }
                        for (s in sources) SourceTab(s.name, m.shown == s.id) {
                            if (m.shown == s.id && s.id == m.sources.youtube.id) scope.launch { refreshMusic(true) }
                            else m.shown = s.id
                        }
                    }
                }
                val recent = m.saved.recent
                if (m.shown == MusicStore.LIBRARY) yours(edge, nav, store)
                else {
                    val rows = m.rows[m.shown]; val error = m.errors[m.shown]
                    val picksFirst = m.shown == m.sources.youtube.id && !rows.isNullOrEmpty()
                    val hasHistory = rows.orEmpty().any { it.name == tr("Recently played") }
                    if (recent.isNotEmpty() && !picksFirst) item(key = "recent") { QuickPicks(recent, edge) }
                    if (rows == null && error == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
                    if (error != null) item {
                        Column(Modifier.padding(horizontal = edge, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Txt(error, type.body, maxLines = 4); Button(tr("Try again")) { scope.launch { refreshMusic(true) } }
                        }
                    }
                    if (m.shown == m.sources.youtube.id && !m.sources.youtube.signedIn) item(key = "signin") { SignInBanner(edge) { scope.launch { m.sources.youtube.signIn() } } }
                    // The first row of cards (YouTube Music's mixes for you) as big Top picks.
                    val top = rows?.indexOfFirst { it.items.isNotEmpty() && it.items.none { i -> i.kind == MusicKind.Genre } } ?: -1
                    rows?.forEachIndexed { i, r ->
                        item(key = m.shown + i + r.name) {
                            LaunchedEffect(r) { m.displayed(r) }
                            MusicRow(r, edge, nav, big = i == top && m.shown == m.sources.youtube.id)
                        }
                        if (i == 0 && picksFirst && !hasHistory && recent.isNotEmpty()) item(key = "recent") {
                            Txt(tr("Recently played"), type.row, Modifier.padding(horizontal = edge))
                            QuickPicks(recent, edge)
                        }
                    }
                    if (m.loadingMore) item { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Busy() } }
                }
            }
        }
        if (refreshable) pullMark()
        if (scrolled) FeedCapsule(
            home = {
                focus.clearFocus()
                focusSearch = false
                m.query.edit { replace(0, length, "") }
                m.clearSearch()
                scope.launch {
                    list.scrollToItem(0)
                    if (m.shown == m.sources.youtube.id) refreshMusic(true)
                }
            },
            search = {
                scope.launch {
                    list.scrollToItem(0)
                    focusSearch = true
                }
            }
        )
    }
}

private fun LazyListScope.heading(text: String, edge: Dp) = item(key = "h:$text") { Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(start = edge, end = edge, top = 24.dp, bottom = 8.dp)) }

/** One of Music's sources, as a word to touch. */
@Composable
private fun SourceTab(name: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.pressable(6.dp, onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(name, LocalType.current.label.copy(fontSize = 15.sp, color = if (on) Ink.ivory else Ink.mute))
        Box(Modifier.padding(top = 6.dp).width(18.dp).height(3.dp).background(if (on) Ink.pandan else Color.Transparent, RoundedCornerShape(2.dp)))
    }
}

/** A search's answers, by kind. */
private fun LazyListScope.found(f: MusicFound, edge: Dp, nav: Nav, store: Store) {
    if (f.empty) { item { Txt(tr("Nothing found"), LocalType.current.body, Modifier.padding(edge)) }; return }
    if (f.tracks.isNotEmpty()) {
        heading(tr("Songs"), edge)
        itemsIndexed(f.tracks.take(12), key = { i, s -> "fs$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { store.music.player.play(f.tracks, i) } }
    }
    if (f.artists.isNotEmpty()) item(key = "fa") { Spacer(Modifier.height(16.dp)); MusicRow(MusicShelf(tr("Artists"), items = f.artists), edge, nav) }
    if (f.albums.isNotEmpty()) item(key = "fal") { MusicRow(MusicShelf(tr("Albums"), items = f.albums), edge, nav) }
    if (f.playlists.isNotEmpty()) item(key = "fp") { MusicRow(MusicShelf(tr("Playlists"), items = f.playlists), edge, nav) }
    if (f.stations.isNotEmpty()) {
        heading(tr("Radio"), edge)
        itemsIndexed(f.stations.take(15), key = { i, s -> "fr$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { store.music.player.play(listOf(s), 0) } }
    }
}

/** The person's own music: liked songs, playlists, artists, albums saved, played lately. */
private fun LazyListScope.yours(edge: Dp, nav: Nav, store: Store) {
    val m = store.music; val saved = m.saved
    item(key = "liked") {
        Row(Modifier.padding(horizontal = edge, vertical = 6.dp).fillMaxWidth().pressable(8.dp) { nav.push(Screen.OwnMusic(LIKED)) }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).background(Ink.pandan, RoundedCornerShape(Sleeve)), Alignment.Center) { Icon(MusicIcons.heart, 24.dp, Ink.on) }
            Column(Modifier.weight(1f)) { Txt(tr("Liked songs"), LocalType.current.label); Txt(counted(saved.liked.size, "track"), LocalType.current.small) }
        }
    }
    heading(tr("Your playlists"), edge)
    item(key = "new list") {
        val name = rememberTextFieldState()
        Row(Modifier.padding(horizontal = edge).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New playlist"), Modifier.weight(1f), icon = Icons.plus) { if (name.text.isNotBlank()) { m.newList(name.text.toString()); name.edit { replace(0, length, "") } } }
            Button(tr("Make"), look = Look.Plain) { m.newList(name.text.toString().ifBlank { tr("My playlist {1}", saved.lists.size + 1) }); name.edit { replace(0, length, "") } }
        }
    }
    itemsIndexed(saved.lists, key = { _, l -> "pl" + l.id }) { _, l ->
        Row(Modifier.padding(horizontal = edge, vertical = 4.dp).fillMaxWidth().pressable(10.dp) { nav.push(Screen.OwnMusic(l.id)) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(l.name, l.songs.firstOrNull { it.art != null }?.art, 52.dp)
            Column(Modifier.weight(1f)) { Txt(l.name, LocalType.current.label); Txt(counted(l.songs.size, "track"), LocalType.current.small) }
        }
    }
    if (saved.following.isNotEmpty()) item(key = "artists") { Spacer(Modifier.height(18.dp)); MusicRow(MusicShelf(tr("Artists you follow"), items = saved.following), edge, nav) }
    if (saved.kept.isNotEmpty()) item(key = "kept") { Spacer(Modifier.height(18.dp)); MusicRow(MusicShelf(tr("Albums and playlists you saved"), items = saved.kept), edge, nav) }
    val kept = store.downloads.all.filter { it.state == Saved2.Done }.mapNotNull { it.song }
    if (kept.isNotEmpty()) {
        heading(tr("Downloaded"), edge)
        itemsIndexed(kept, key = { i, s -> "d$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(kept, i) } }
    }
    if (saved.recent.isNotEmpty()) {
        heading(tr("Played lately"), edge)
        itemsIndexed(saved.recent, key = { i, s -> "r$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(saved.recent, i) } }
    }
}

/** Liked songs, as a playlist of the person's own. */
const val LIKED = "liked"

/**
 * The top of an album's, artist's or playlist's page: its cover, and beside it on a computer (below it on a phone) what
 * it is, its name, a line about it and its own actions, with the play button at the end of them.
 */
@Composable
private fun PageHead(cover: @Composable (Dp) -> Unit, kind: String, name: String, sub: String, about: String?, edge: Dp, play: () -> Unit, canPlay: Boolean, editing: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit) {
    val type = LocalType.current; val wide = LocalWide.current
    val words = @Composable { big: Boolean ->
        Txt(kind, type.small.copy(color = Ink.ivory.copy(alpha = .75f)))
        if (editing != null) Box(Modifier.padding(top = 6.dp)) { editing() }
        else Txt(name, type.hero.copy(fontSize = if (big) 44.sp else 28.sp, lineHeight = if (big) 48.sp else 32.sp), Modifier.padding(top = 4.dp), maxLines = 3)
        if (sub.isNotEmpty()) Txt(sub, type.small.copy(color = Ink.ivory.copy(alpha = .75f)), Modifier.padding(top = 6.dp), maxLines = 2)
        about?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body, Modifier.padding(top = 10.dp).widthIn(max = 620.dp), maxLines = 3) }
    }
    val bar = @Composable {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            actions(); Spacer(Modifier.weight(1f)); PlayDisc(enabled = canPlay, onClick = play)
        }
    }
    Column(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 64.dp)) {
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Bottom) {
            cover(220.dp)
            Column(Modifier.weight(1f)) { words(true) }
        } else {
            Box(Modifier.fillMaxWidth(), Alignment.Center) { cover(232.dp) }
            Column(Modifier.padding(top = 22.dp)) { words(false) }
        }
        bar()
    }
}

/** An album, artist, playlist, genre or list of stations: its picture, play and shuffle, and its songs. */
@Composable
fun MusicPageScreen(screen: Screen.MusicOf, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val item = screen.item; val edge = if (LocalWide.current) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    LaunchedEffect(item.key) {
        if (screen.page != null) return@LaunchedEffect
        screen.error = null
        try { screen.page = m.source(item.source).page(item) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { screen.error = e.message ?: tr("The source failed") }
    }
    val page = screen.page; val shown = page?.item ?: item
    val songs = page?.tracks.orEmpty()
    val artist = item.kind == MusicKind.Artist
    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().coverLight(shown.name, shown.art ?: page?.banner, .5f)) {
        LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item {
                val kind = item.kind
                val cover: @Composable (Dp) -> Unit = { size ->
                    if (kind == MusicKind.Genre || kind == MusicKind.Stations) Box(Modifier.size(size).background(tileColours[(item.name.hashCode() and 0x7fffffff) % tileColours.size], RoundedCornerShape(Sleeve)), Alignment.Center) { Icon(if (kind == MusicKind.Stations) MusicIcons.radio else MusicIcons.note, size * .3f, Color.White.copy(alpha = .8f)) }
                    else Art(shown.name, page?.banner?.takeIf { !artist } ?: shown.art, size, round = artist)
                }
                val on = m.saved.follows(shown.copy(kind = kind))
                // An artist on a phone: their picture across the top, their name on it, and big round buttons, as BitChord has it.
                if (artist && !LocalWide.current) { ArtistHero(shown.name, page?.banner ?: shown.art, page?.about, songs.isNotEmpty(), on,
                    play = { m.player.play(songs, 0, from = shown) }, shuffle = { m.player.play(songs, 0, shuffle = true, from = shown) }, follow = { m.follow(shown.copy(kind = kind, id = item.id)) }); return@item }
                PageHead(cover, kind.label, shown.name, listOfNotNull(shown.sub, page?.year?.toString(), counted(songs.size, "track").takeIf { page != null && !artist }).joinToString(" · "), page?.about, edge,
                    play = { m.player.play(songs, 0, from = shown) }, canPlay = songs.isNotEmpty()) {
                    if (artist) Box(Modifier.pressable(18.dp) { m.follow(shown.copy(kind = kind, id = item.id)) }.border(1.dp, Ink.ivory.copy(alpha = if (on) .25f else .6f), RoundedCornerShape(18.dp)).height(34.dp).padding(horizontal = 16.dp), Alignment.Center) { Txt(if (on) tr("Following") else tr("Follow"), type.small.copy(color = Ink.ivory)) }
                    else if (kind != MusicKind.Genre && kind != MusicKind.Stations) Tap(if (on) MusicIcons.heart else MusicIcons.heartLine, on) { m.follow(shown.copy(kind = kind, id = item.id)) }
                    if (songs.any { it.keepable }) Tap(Icons.download) { store.downloads.addSongs(songs) }
                    if (songs.isNotEmpty()) Tap(MusicIcons.queue) { m.player.add(songs); store.notice = tr("Added to the queue") }
                    if (kind != MusicKind.Stations && songs.size > 1) Tap(MusicIcons.shuffle) { m.player.play(songs, 0, shuffle = true, from = shown) }
                }
            }
            if (page == null && screen.error == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
            screen.error?.let { e -> item { Column(Modifier.padding(edge), verticalArrangement = Arrangement.spacedBy(12.dp)) { Txt(e, type.body, maxLines = 4); Button(tr("Try again")) { screen.page = null; screen.error = null; scope.launch { try { screen.page = m.source(item.source).page(item) } catch (x: Throwable) { screen.error = x.message } } } } } }
            if (artist && songs.isNotEmpty()) heading(tr("Popular"), edge)
            val numbered = item.kind == MusicKind.Album
            itemsIndexed(if (artist && !screen.all) songs.take(5) else songs, key = { i, s -> "s$i" + s.key }) { i, s -> SongLine(s, if (numbered) i + 1 else null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(songs, i, from = shown) } }
            if (artist && songs.size > 5) item { Txt(if (screen.all) tr("Show less") else tr("Show all"), type.label.copy(color = Ink.mute), Modifier.padding(horizontal = edge, vertical = 10.dp).pressable(10.dp) { screen.all = !screen.all }.padding(8.dp)) }
            if (page != null && page.albums.isNotEmpty()) item { Box(Modifier.padding(top = 16.dp)) { MusicRow(MusicShelf(tr("Albums"), items = page.albums), edge, nav) } }
            if (page != null && page.playlists.isNotEmpty()) item { MusicRow(MusicShelf(tr("Playlists"), items = page.playlists), edge, nav) }
        }
        BackBar(nav, list)
    }
}

/** An artist's page on a phone: their picture edge to edge, their name over its foot, shuffle, play and follow. */
@Composable
private fun ArtistHero(name: String, art: String?, about: String?, canPlay: Boolean, following: Boolean, play: () -> Unit, shuffle: () -> Unit, follow: () -> Unit) {
    val type = LocalType.current
    val colour = rememberCoverColour(art).value.let { if (it == Ink.base) Color(0xFF1C1C22) else it }
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth
            Box(Modifier.size(w, w)) {
                if (art != null) Poster(Title(name, art, "music", art), w, w, Modifier, art, 0.dp) else Box(Modifier.fillMaxSize().background(Ink.raised))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .3f), .25f to Color.Transparent, .6f to Color.Transparent, 1f to colour)))
                Txt(name, type.hero.copy(fontSize = 46.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, color = Color.White), Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 14.dp), maxLines = 2)
            }
        }
        Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(colour, Color.Transparent))).padding(vertical = 14.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).background(Color.White.copy(alpha = .12f), CircleShape).pressable(27.dp, onClick = shuffle), Alignment.Center) { Icon(MusicIcons.shuffle, 22.dp, Color.White) }
            Box(Modifier.size(84.dp).background(if (canPlay) Color.White else Color.White.copy(alpha = .4f), CircleShape).pressable(42.dp) { if (canPlay) play() }, Alignment.Center) { Icon(Icons.play, 36.dp, Color.Black) }
            Box(Modifier.size(54.dp).background(Color.White.copy(alpha = .12f), CircleShape).pressable(27.dp, onClick = follow), Alignment.Center) { Icon(if (following) MusicIcons.heart else MusicIcons.heartLine, 22.dp, Color.White) }
        }
        about?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .75f)), Modifier.padding(horizontal = 20.dp, vertical = 6.dp), maxLines = 3) }
    }
}

/** One of the person's own playlists, or Liked songs. */
@Composable
fun OwnMusicScreen(screen: Screen.OwnMusic, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val edge = if (LocalWide.current) 28.dp else 20.dp
    val liked = screen.id == LIKED
    val own = m.saved.lists.firstOrNull { it.id == screen.id }
    if (!liked && own == null) { LaunchedEffect(Unit) { nav.leave(screen) }; return }
    val name = if (liked) tr("Liked songs") else own!!.name
    val songs = if (liked) m.saved.liked else own!!.songs
    val list = rememberLazyListState()
    val renaming = rememberTextFieldState(name)
    var editing by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().coverLight(name, songs.firstOrNull { it.art != null }?.art, .5f)) {
        LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item {
                val cover: @Composable (Dp) -> Unit = { size ->
                    if (liked) Box(Modifier.size(size).background(Ink.pandan, RoundedCornerShape(Sleeve)), Alignment.Center) { Icon(MusicIcons.heart, size * .32f, Ink.on) }
                    else Art(name, songs.firstOrNull { it.art != null }?.art, size)
                }
                PageHead(cover, if (liked) tr("Liked songs") else tr("Playlist"), name, counted(songs.size, "track"), null, edge, play = { m.player.play(songs, 0) }, canPlay = songs.isNotEmpty(),
                    editing = if (editing) ({ Field(renaming, tr("Name"), Modifier.widthIn(max = 420.dp).fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done) { m.rename(screen.id, renaming.text.toString()); editing = false } }) else null) {
                    if (songs.any { it.keepable }) Tap(Icons.download) { store.downloads.addSongs(songs) }
                    if (songs.size > 1) Tap(MusicIcons.shuffle) { m.player.play(songs, 0, shuffle = true) }
                    if (!liked) Tap(Icons.edit, editing) { if (editing) m.rename(screen.id, renaming.text.toString()); editing = !editing }
                    if (!liked) Tap(Icons.bin) { nav.sheet = Sheet(tr("Delete {1}?", name), null, listOf(tr("Keep it") to {}, tr("Delete") to { m.deleteList(screen.id); nav.pop() })) }
                }
            }
            if (songs.isEmpty()) item { Txt(if (liked) tr("Songs you like show here. Hold a song, or press its heart, to like it.") else tr("Hold a song anywhere in Music and add it to this playlist."), type.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(edge), maxLines = 4) }
            itemsIndexed(songs, key = { i, s -> "$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s, if (liked) null else screen.id to i) }) { m.player.play(songs, i) } }
        }
        BackBar(nav, list)
    }
}

/**
 * Above the tabs while music plays: what it is, play and pause, a cross that stops it and puts it away; a touch opens Now
 * Playing. Drawn down, it follows the finger: let go past a third of itself and it slides off and stops, short of that back.
 */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current
    val s = p.now ?: return
    val shape = RoundedCornerShape(10.dp)
    val drop = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    var tall by remember { mutableFloatStateOf(1f) }
    val gone = with(LocalDensity.current) { 160.dp.toPx() }
    fun away() = scope.launch { drop.animateTo(tall + gone, tween(220)); p.stop() }
    Box(modifier.widthIn(max = 640.dp).fillMaxWidth()
        .onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }
        .graphicsLayer { translationY = drop.value; alpha = (1f - drop.value / (tall + gone)).coerceIn(0f, 1f) }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = { if (drop.value > tall / 3) away() else scope.launch { drop.animateTo(0f, spring()) } },
                onDragCancel = { scope.launch { drop.animateTo(0f, spring()) } },
            ) { change, dy -> change.consume(); scope.launch { drop.snapTo((drop.value + dy).coerceAtLeast(0f)) } }
        }
        .pressable(10.dp) { p.open = true }.clip(shape).background(rememberCoverColour(s.art).value.let { if (it == Ink.base) Ink.raised else it })) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(s.title, s.art, 42.dp, round = s.live, radius = 4.dp)
            Column(Modifier.weight(1f)) {
                Txt(s.title, type.label)
                Txt(s.artist ?: if (s.live) tr("Live") else "", type.small.copy(color = Ink.ivory.copy(alpha = .7f)))
            }
            val liked = store.music.saved.likes(s)
            if (!s.live) Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 20.dp) { store.music.like(s) }
            Box(Modifier.pressable(20.dp) { p.toggle() }.size(44.dp), Alignment.Center) { if (p.buffering && p.playing) Busy(Modifier.width(30.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 24.dp) }
            Tap(Icons.close, size = 18.dp, said = tr("Stop")) { away() }
        }
        // How far in, a hairline along its foot from edge to edge.
        val part = if (s.live || p.durationMs <= 0) 0f else (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f)
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(Ink.ivory.copy(alpha = .15f))) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.ivory)) }
    }
}

/** Where in the song, to drag along. */
@Composable
private fun SeekBar(position: Long, duration: Long, live: Boolean, onSeek: (Long) -> Unit) {
    val type = LocalType.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    val part = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    // Time goes to the right, whatever is read, as in the player.
    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(28.dp).pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectTapGestures { o -> onSeek((o.x / size.width * duration).toLong()) }
        }.pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectDragGestures(onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) }, onDragEnd = { dragging?.let { onSeek((it * duration).toLong()) }; dragging = null }, onDragCancel = { dragging = null }) { c, _ -> dragging = (c.position.x / size.width).coerceIn(0f, 1f) }
        }) {
            val y = size.height / 2; val h = (if (dragging != null) 5 else 3).dp.toPx()
            drawRoundRect(Ink.ivory.copy(alpha = .2f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
            if (!live) {
                drawRoundRect(Ink.ivory, Offset(0f, y - h / 2), Size(size.width * part, h), CornerRadius(h / 2))
                drawCircle(Ink.ivory, if (dragging != null) 8.dp.toPx() else 5.dp.toPx(), Offset(size.width * part, y))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Txt(if (live) tr("Live") else length(dragging?.let { (it * duration).toLong() } ?: position), type.small.copy(color = if (live) Ink.pandan else Ink.ivory.copy(alpha = .6f), fontSize = 11.sp), Modifier.weight(1f))
            if (!live && duration > 0) Txt(length(duration), type.small.copy(color = Ink.ivory.copy(alpha = .6f), fontSize = 11.sp))
        }
    } }
}

/** What Now Playing shows below the picture, or in its place on a phone. */
enum class NowPart { Cover, Queue, Lyrics }

/** The whole screen of what plays: its picture, where it is, the buttons, the queue and its words. */
@Composable
fun NowPlayingScreen(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current; val m = store.music
    val s = p.now ?: run { LaunchedEffect(Unit) { p.open = false }; return }
    val wide = LocalWide.current
    var part by remember { mutableStateOf(NowPart.Cover) }
    store.platform.BackHandler(true) { if (part != NowPart.Cover && !wide) part = NowPart.Cover else p.open = false }
    val nav = remember { NavHolder.nav }
    // On a phone the cover fills the top of the screen, edge to edge, as BitChord (and Apple Music) show it.
    if (!wide && part == NowPart.Cover) return NowFull(s, modifier, nav) { part = it }
    Box(modifier.fillMaxSize().coverLight(s.title, s.art, .95f)) {
        Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = if (wide) 40.dp else 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp) { p.open = false }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(p.queue.from?.let { tr("Playing from {1}", it.kind.label) } ?: tr("Now playing"), type.small.copy(textAlign = TextAlign.Center, color = Ink.ivory.copy(alpha = .7f)))
                    p.queue.from?.let { Txt(it.name, type.label.copy(textAlign = TextAlign.Center)) }
                }
                Tap(MusicIcons.dots) { nav?.let { n -> songSheet(store, n, s) } }
            }
            val controls: @Composable ColumnScope.() -> Unit = {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(s.title, type.title.copy(fontSize = 24.sp, lineHeight = 28.sp), maxLines = 2)
                        Txt(s.artist ?: "", type.body.copy(color = Ink.ivory.copy(alpha = .7f), fontSize = 16.sp), Modifier.then(if (s.artistId != null) Modifier.pressable(8.dp) { p.open = false; nav?.push(Screen.MusicOf(MusicItem(MusicKind.Artist, s.artistId, s.artist ?: s.title, s.source))) } else Modifier))
                    }
                    val liked = m.saved.likes(s)
                    Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 26.dp) { m.like(s) }
                }
                Box(Modifier.padding(top = 12.dp)) { SeekBar(p.positionMs, p.durationMs, s.live) { p.seek(it) } }
                // Its buttons lie left to right, whatever is read, as the player's do.
                CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Tap(MusicIcons.shuffle, p.queue.shuffled) { p.shuffle() }
                    Tap(Icons.previous, size = 30.dp) { p.previous() }
                    // In ink, not the accent: the accent marks what is switched on.
                    Box(Modifier.pressable(34.dp) { p.toggle() }.size(68.dp).background(Ink.ivory, CircleShape), Alignment.Center) {
                        if (p.buffering && p.playing) Busy(Modifier.width(38.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 30.dp, Ink.base)
                    }
                    Tap(Icons.next, size = 30.dp) { p.next() }
                    Tap(if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off) { p.repeat() }
                } }
                // The words at one side, the queue at the other.
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), Arrangement.SpaceBetween) {
                    Tap(MusicIcons.words, part == NowPart.Lyrics, 20.dp, said = tr("Words")) { part = if (part == NowPart.Lyrics) NowPart.Cover else NowPart.Lyrics }
                    Tap(MusicIcons.queue, part == NowPart.Queue || wide && part != NowPart.Lyrics, 20.dp, said = tr("Queue")) { part = if (part == NowPart.Queue) NowPart.Cover else NowPart.Queue }
                }
            }
            if (wide) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(40.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val size = minOf(maxWidth, maxHeight, 460.dp)
                        if (store.prefs.hologram) { val style = HoloStyle.of(store.prefs.hologramStyle); HologramStage(style, p.playing, s.title, s.art, onNext = { val all = HoloStyle.entries; store.setPrefs { it.copy(hologramStyle = all[(all.indexOf(style) + 1) % all.size].key) } }, modifier = Modifier.size(size)) }
                        else Art(s.title, s.art, size, round = s.live, radius = 10.dp)
                    }
                    controls()
                }
                Box(Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp)) { if (part == NowPart.Lyrics) LyricsPart(s) else QueuePart(nav) }
            } else Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    when (part) {
                        NowPart.Cover -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Art(s.title, s.art, minOf(maxWidth, maxHeight), round = s.live, radius = 10.dp) }
                        NowPart.Queue -> QueuePart(nav)
                        NowPart.Lyrics -> LyricsPart(s)
                    }
                }
                controls()
            }
        }
    }
}

/**
 * Now Playing on a phone, after BitChord's (github.com/kushagrasinghx/BitChord, GPL-3.0): the cover from edge to edge,
 * fading into its own colour; the song's name with a star and more beside it; the line being sung; a hairline of where it
 * is; and big bare buttons.
 */
@Composable
private fun NowFull(s: Song, modifier: Modifier, nav: Nav?, show: (NowPart) -> Unit) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current; val m = store.music
    if (store.prefs.hologram) return NowHolo(s, modifier, nav, show)
    val colour = rememberCoverColour(s.art).value.let { if (it == Ink.base) Color(0xFF1C1C22) else it }
    var lyrics by remember(s.key) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(s.key) { lyrics = runCatching { m.lyrics.of(s) }.getOrNull() }
    val line = lyrics?.takeIf { it.timed }?.let { l -> l.lineAt(p.positionMs + 300).takeIf { it >= 0 }?.let { l.lines[it].second } }
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colour, colour, lerp(colour, Color.Black, .55f))))) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth
            Box(Modifier.size(w, w * 1.08f)) {
                if (s.art != null) Poster(Title(s.title, s.art, "music", s.art), w, w * 1.08f, Modifier, s.art, 0.dp)
                else Box(Modifier.fillMaxSize().background(Ink.raised), Alignment.Center) { Icon(MusicIcons.note, 64.dp, Ink.mute) }
                // Dark at the top, for the words over it; its colour below, so the cover runs into the page.
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .35f), .22f to Color.Transparent, .55f to Color.Transparent, 1f to colour)))
            }
        }
        // Keep the artwork edge to edge while softening detail behind the status icons.
        val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        if (status > 0.dp) Box(Modifier.fillMaxWidth().height(status + 58.dp).background(
            Brush.verticalGradient(0f to Color.Black.copy(alpha = .48f),
                .36f to Color.Black.copy(alpha = .34f), 1f to Color.Transparent)))
        Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp) { p.open = false }
                Txt(p.queue.from?.let { tr("Playing from {1}", it.name) } ?: tr("Now playing"), type.small.copy(textAlign = TextAlign.Center, color = Color.White.copy(alpha = .9f), fontWeight = FontWeight.SemiBold), Modifier.weight(1f), maxLines = 1)
                Tap(MusicIcons.sparkle, false, 22.dp, Color.White, said = tr("Hologram")) { store.setPrefs { it.copy(hologram = true) } }
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(s.title, type.title.copy(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = Color.White), maxLines = 2)
                    Txt(s.artist ?: if (s.live) tr("Live") else "", type.body.copy(color = Color.White.copy(alpha = .62f), fontSize = 19.sp),
                        Modifier.then(if (s.artistId != null) Modifier.pressable(8.dp) { p.open = false; nav?.push(Screen.MusicOf(MusicItem(MusicKind.Artist, s.artistId, s.artist ?: s.title, s.source))) } else Modifier), maxLines = 1)
                }
                val liked = m.saved.likes(s)
                Box(Modifier.size(44.dp).background(Color.White.copy(alpha = .14f), CircleShape).pressable(22.dp) { m.like(s) }, Alignment.Center) { Icon(if (liked) MusicIcons.heart else MusicIcons.heartLine, 21.dp, Color.White) }
                Box(Modifier.size(44.dp).background(Color.White.copy(alpha = .14f), CircleShape).pressable(22.dp) { nav?.let { n -> songSheet(store, n, s) } }, Alignment.Center) { Icon(MusicIcons.dots, 21.dp, Color.White) }
            }
            // The line being sung, as a way into the words.
            if (line != null) Row(Modifier.fillMaxWidth().padding(top = 18.dp).pressable(8.dp) { show(NowPart.Lyrics) }, verticalAlignment = Alignment.CenterVertically) {
                Txt(line.ifEmpty { "♪" }, type.body.copy(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold), Modifier.weight(1f, fill = false), maxLines = 1)
                Txt("  ›", type.body.copy(color = Color.White.copy(alpha = .7f), fontSize = 17.sp))
            }
            Box(Modifier.padding(top = if (line != null) 10.dp else 22.dp)) { ThinBar(p.positionMs, p.durationMs, s.live) { p.seek(it) } }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp).pressable(32.dp) { p.previous() }, Alignment.Center) { Icon(Icons.previous, 40.dp, Color.White) }
                    Box(Modifier.size(80.dp).pressable(40.dp) { p.toggle() }, Alignment.Center) {
                        if (p.buffering && p.playing) Busy(Modifier.width(40.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 52.dp, Color.White)
                    }
                    Box(Modifier.size(64.dp).pressable(32.dp) { p.next() }, Alignment.Center) { Icon(Icons.next, 40.dp, Color.White) }
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Tap(MusicIcons.shuffle, p.queue.shuffled, 20.dp) { p.shuffle() }
                    Tap(MusicIcons.words, false, 20.dp, said = tr("Words")) { show(NowPart.Lyrics) }
                    Tap(MusicIcons.queue, false, 20.dp, said = tr("Queue")) { show(NowPart.Queue) }
                    Tap(if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off, 20.dp) { p.repeat() }
                }
            }
        }
    }
}

/** CineXDR's violet: the play button and how far the song is, under the hologram. */
private val HoloViolet = Color(0xFFA48BFF)

/**
 * Now Playing on a phone with the hologram on, as CineXDR (Mkvplex X) has it: a dark violet page, the cover in the middle
 * of light that moves with the music (a touch changes its style), the song's name beneath, where it is, and the buttons
 * with play and pause in a violet disc. The sparkles at the top turn the hologram off, back to the cover edge to edge.
 */
@Composable
private fun NowHolo(s: Song, modifier: Modifier, nav: Nav?, show: (NowPart) -> Unit) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current; val m = store.music
    val colour = rememberCoverColour(s.art).value.let { if (it == Ink.base) Color(0xFF2B2150) else it }
    var lyrics by remember(s.key) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(s.key) { lyrics = runCatching { m.lyrics.of(s) }.getOrNull() }
    val line = lyrics?.takeIf { it.timed }?.let { l -> l.lineAt(p.positionMs + 300).takeIf { it >= 0 }?.let { l.lines[it].second } }
    val style = HoloStyle.of(store.prefs.hologramStyle)
    val top = lerp(Color(0xFF2B2150), colour, .3f)
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(0f to top, .55f to Color(0xFF0B0812), 1f to Color.Black))) {
        Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp) { p.open = false }
                Txt(p.queue.from?.let { tr("Playing from {1}", it.name) } ?: tr("Now playing"), type.title.copy(fontSize = 20.sp, textAlign = TextAlign.Center, color = Color.White), Modifier.weight(1f), maxLines = 1)
                Tap(MusicIcons.sparkle, true, 24.dp, HoloViolet, said = tr("Hologram")) { store.setPrefs { it.copy(hologram = false) } }
                Tap(MusicIcons.queue, false, 22.dp, Color.White, said = tr("Queue")) { show(NowPart.Queue) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight, 400.dp)
                HologramStage(style, p.playing, s.title, s.art, onNext = {
                    val all = HoloStyle.entries
                    store.setPrefs { it.copy(hologramStyle = all[(all.indexOf(style) + 1) % all.size].key) }
                }, modifier = Modifier.size(side))
            }
            Txt(s.title, type.title.copy(fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center), Modifier.fillMaxWidth(), maxLines = 2)
            Txt(listOfNotNull(s.artist ?: if (s.live) tr("Live") else null, s.album).filter { it.isNotBlank() }.joinToString(" · "),
                type.body.copy(color = Color.White.copy(alpha = .62f), fontSize = 17.sp, textAlign = TextAlign.Center),
                Modifier.fillMaxWidth().padding(top = 4.dp).then(if (s.artistId != null) Modifier.pressable(8.dp) { p.open = false; nav?.push(Screen.MusicOf(MusicItem(MusicKind.Artist, s.artistId, s.artist ?: s.title, s.source))) } else Modifier), maxLines = 1)
            // The line being sung, as a way into the words.
            if (line != null) Txt(line.ifEmpty { "♪" }, type.body.copy(color = HoloViolet, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                Modifier.fillMaxWidth().padding(top = 10.dp).pressable(8.dp) { show(NowPart.Lyrics) }, maxLines = 1)
            Box(Modifier.padding(top = if (line != null) 10.dp else 20.dp)) { ThinBar(p.positionMs, p.durationMs, s.live, HoloViolet) { p.seek(it) } }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    Tap(MusicIcons.shuffle, p.queue.shuffled, 22.dp, if (p.queue.shuffled) HoloViolet else Color.White.copy(alpha = .8f)) { p.shuffle() }
                    Box(Modifier.size(56.dp).pressable(28.dp) { p.previous() }, Alignment.Center) { Icon(Icons.previous, 30.dp, Color.White) }
                    Box(Modifier.size(80.dp).background(HoloViolet, CircleShape).pressable(40.dp) { p.toggle() }, Alignment.Center) {
                        if (p.buffering && p.playing) Busy(Modifier.width(40.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 36.dp, Color(0xFF120D1F))
                    }
                    Box(Modifier.size(56.dp).pressable(28.dp) { p.next() }, Alignment.Center) { Icon(Icons.next, 30.dp, Color.White) }
                    Tap(if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off, 22.dp,
                        if (p.queue.repeat != Repeat.Off) HoloViolet else Color.White.copy(alpha = .8f)) { p.repeat() }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    Tap(MusicIcons.words, false, 20.dp, Color.White.copy(alpha = .8f), said = tr("Words")) { show(NowPart.Lyrics) }
                    val liked = m.saved.likes(s)
                    if (!s.live) Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 21.dp, if (liked) HoloViolet else Color.White.copy(alpha = .8f)) { m.like(s) }
                    Tap(MusicIcons.dots, false, 21.dp, Color.White.copy(alpha = .8f)) { nav?.let { n -> songSheet(store, n, s) } }
                }
            }
        }
    }
}

/** A hairline of where in the song, its time gone at one end and its time left at the other. */
@Composable
private fun ThinBar(position: Long, duration: Long, live: Boolean, fill: Color = Color.White, onSeek: (Long) -> Unit) {
    val type = LocalType.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    val part = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(22.dp).pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectTapGestures { o -> onSeek((o.x / size.width * duration).toLong()) }
        }.pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectDragGestures(onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) }, onDragEnd = { dragging?.let { onSeek((it * duration).toLong()) }; dragging = null }, onDragCancel = { dragging = null }) { c, _ -> dragging = (c.position.x / size.width).coerceIn(0f, 1f) }
        }) {
            val y = size.height / 2; val h = (if (dragging != null) 9 else 6).dp.toPx()
            drawRoundRect(Color.White.copy(alpha = .25f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
            if (!live) drawRoundRect(fill, Offset(0f, y - h / 2), Size(size.width * part, h), CornerRadius(h / 2))
        }
        Row(Modifier.fillMaxWidth()) {
            val at = dragging?.let { (it * duration).toLong() } ?: position
            Txt(if (live) tr("Live") else length(at), type.small.copy(color = Color.White.copy(alpha = .6f), fontSize = 12.sp), Modifier.weight(1f))
            if (!live && duration > 0) Txt("-" + length((duration - at).coerceAtLeast(0)), type.small.copy(color = Color.White.copy(alpha = .6f), fontSize = 12.sp))
        }
    } }
}

/** Where Now Playing finds the app's Nav (it lies over every page). */
object NavHolder { var nav: Nav? = null }

/** What plays now and what comes next: a touch plays it, held it moves or goes. */
@Composable
private fun QueuePart(nav: Nav?) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current
    val q = p.queue
    val list = rememberLazyListState(initialFirstVisibleItemIndex = q.at.coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize().scrollBar(list), list) {
        item { Txt(tr("Queue"), type.row.copy(fontSize = 19.sp), Modifier.padding(vertical = 10.dp)) }
        itemsIndexed(q.songs, key = { i, s -> "q$i" + s.key }) { i, s ->
            Box(Modifier.background(if (i == q.at) Ink.ivory.copy(alpha = .08f) else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp)) {
                SongLine(s, null, Modifier, {
                    nav?.sheet = Sheet(s.title, s.artist, listOfNotNull(
                        tr("Play it") to { p.playAt(i) },
                        if (i > 0) tr("Move up") to { p.move(i, i - 1) } else null,
                        if (i < q.songs.size - 1) tr("Move down") to { p.move(i, i + 1) } else null,
                        if (i != q.at && i != q.at + 1) tr("Play next") to { p.move(i, if (i < q.at) q.at else q.at + 1) } else null,
                        tr("Take out of the queue") to { p.remove(i) },
                    ))
                }) { p.playAt(i) }
            }
        }
    }
}

/** The song's words. */
@Composable
private fun LyricsPart(s: Song) = LyricsView(s)
