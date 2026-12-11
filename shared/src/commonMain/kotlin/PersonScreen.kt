package com.cinexdr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Cards across [room] as wide as they can be: as many of at least [least] as fit with [gap] between them,
 * three at the least on a phone, each then widened to fill the row (no gap left at its end).
 */
fun filling(room: Dp, least: Dp, gap: Dp, few: Int = 1): Pair<Int, Dp> {
    val n = maxOf(few, ((room + gap) / (least + gap)).toInt(), 1)
    return n to (room - gap * (n - 1)) / n
}

/**
 * One of a title's cast, in the light of what they are best known for (its picture across a phone's top): their picture beside their name, born when (and their age) and where, their pages on IMDb and TMDB;
 * their story (a few lines, More for the rest); then the films they were in and the shows, a row each, best known first.
 */
@Composable
fun PersonScreen(s: Screen.PersonOf, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val about by produceState<About?>(null, s) { value = runCatching { s.about() }.getOrNull() ?: About(null, null, null, null, null, null) }
    // All they were in comes at once: asked for as the page opens.
    LaunchedEffect(s.works) { if (s.works.items.isEmpty() && s.works.more && s.works.failed == null) s.works.next() }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    val works = s.works.items
    val films = remember(works) { works.filter { it.isFilm } }; val shows = remember(works) { works.filterNot { it.isFilm } }
    val cardW = cardWidth(row = true)
    val note = { t: Title -> listOfNotNull(t.year?.toString(), t.score?.let { "★ " + (kotlin.math.round(it * 10) / 10).toString() }).joinToString("  ").ifEmpty { null } }
    val me = remember(s) { Title(s.person.actor, "", "") }
    val art = about?.backdrop
    // The room lit by what they are best known for (wide, as a title's page is: the picture itself at the side), else by their face.
    val glow = rememberAmbient { (art ?: about?.picture ?: s.person.picture)?.let { Light(me, it, wide && art != null) } }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().ambient(glow).scrollBar(list), list, PaddingValues(bottom = 60.dp)) {
        item(key = "who") {
            val a = about
            val photo = if (wide) 190.dp else 132.dp
            BoxWithConstraints {
                // A phone's: the picture across the top, under the bar, fading into the page; their photo comes up over its lower part.
                val w = maxWidth; val top = if (!wide && art != null) w * 9f / 16f + barHeight() else 0.dp
                if (top > 0.dp) Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.4f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
                    Poster(me, w, top, url = art, radius = 0.dp)
                    Box(Modifier.size(w, top).background(Ink.base.copy(alpha = .25f)))
                }
                Column(Modifier.clearOfTop().padding(top = 20.dp)) {
                    BackKey(nav, Modifier.padding(start = edge, bottom = 20.dp))
                    if (top > 0.dp) Spacer(Modifier.height(maxOf(0.dp, top - barHeight() - 84.dp - photo * .55f)))
                    Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(if (wide) 28.dp else 18.dp), Alignment.Bottom) {
                        Poster(me, photo, photo * 1.42f, Modifier.shadow(18.dp, RoundedCornerShape(16.dp)), url = a?.picture ?: s.person.picture, radius = 16.dp)
                        Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                            Txt(s.person.actor, if (wide) type.hero else type.title, maxLines = 3)
                            if (a == null) { Bone(Modifier.size(150.dp, 14.dp), 4.dp); Bone(Modifier.size(110.dp, 14.dp), 4.dp) }
                            else {
                                lifeOf(a.born, a.died, store.platform.now(), born = true)?.let { Fact(Icons.baby, it) }
                                a.died?.let { lifeOf(a.born, it, store.platform.now(), born = false) }?.let { Fact(Icons.clock, it) }
                                a.place?.let { Fact(Icons.pin, it) }
                                if (a.imdb != null || a.tmdb != null) Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp)) {
                                    a.imdb?.let { u -> Chip("IMDb", false) { store.platform.openPage(u) } }
                                    a.tmdb?.let { u -> Chip("TMDB", false) { store.platform.openPage(u) } }
                                }
                            }
                        }
                    }
                }
            }
        }
        val story = about?.story
        if (story != null) item(key = "story") {
            Column(Modifier.padding(start = edge, end = edge, top = 28.dp).widthIn(max = 760.dp)) {
                Txt(tr("Biography"), type.row, Modifier.padding(bottom = 10.dp))
                val lines = 6
                Txt(story, type.body.copy(color = Ink.ivory.copy(alpha = .86f), fontSize = 15.sp, lineHeight = 23.sp), maxLines = if (s.open) Int.MAX_VALUE else lines)
                // Short enough to be whole: no More.
                if (s.open || story.length > lines * (if (wide) 110 else 46)) Txt(if (s.open) tr("Show less") else tr("More"), type.label.copy(color = Ink.pandan),
                    Modifier.padding(top = 4.dp).pressable(10.dp) { s.open = !s.open }.padding(vertical = 6.dp, horizontal = 2.dp))
            }
        }
        item(key = "gap") { Spacer(Modifier.height(28.dp)) }
        when {
            works.isEmpty() && s.works.more && s.works.failed == null -> item(key = "bones") {
                Column(Modifier.padding(start = edge)) {
                    Bone(Modifier.size(90.dp, 18.dp), 4.dp); Spacer(Modifier.height(14.dp))
                    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState(), false), Arrangement.spacedBy(14.dp)) { repeat(4) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } }
                }
            }
            works.isEmpty() -> item(key = "none") { Txt(s.works.failed ?: tr("Nothing found"), type.small, Modifier.padding(horizontal = edge)) }
            else -> {
                if (films.isNotEmpty()) item(key = "films") { TitleRow(tr("Movies"), films, cardW, edge, {}, first, back = s.opened to back, note = note) { t -> s.opened = tr("Movies") + t.key; nav.push(Screen.DetailsOf(t)) } }
                if (shows.isNotEmpty()) item(key = "shows") { TitleRow(tr("Shows"), shows, cardW, edge, {}, if (films.isEmpty()) first else null, back = s.opened to back, note = note) { t -> s.opened = tr("Shows") + t.key; nav.push(Screen.DetailsOf(t)) } }
            }
        }
    }
}

/** One thing known of them, after its sign. */
@Composable
private fun Fact(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(icon, 16.dp, Ink.mute); Txt(text, LocalType.current.body, maxLines = 2) }

/**
 * When one was born (or, not [born], died), as TMDB writes it ("1977-10-11"), in the app's words: the month by name, and their age
 * (now, or when they died). A year alone, where that is all TMDB knows.
 */
fun lifeOf(birth: String?, death: String?, now: Long, born: Boolean): String? {
    fun parts(d: String?) = d?.split('-')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.isNotEmpty() }
    val b = parts(birth); val d = parts(death)
    val day = (if (born) b else d) ?: return null
    if (day.size < 3 || day[1] !in 1..12) return if (born) tr("Born {1}", day[0]) else tr("Died {1}", day[0])
    val end = d ?: today(now)
    val age = if (b != null && b.size >= 3 && end.size >= 3) (end[0] - b[0] - if (end[1] < b[1] || end[1] == b[1] && end[2] < b[2]) 1 else 0).takeIf { it in 0..130 } else null
    val month = monthName(day[1])
    return when {
        born && death != null || age == null -> if (born) tr("Born {1} {2}, {3}", month, day[2], day[0]) else tr("Died {1} {2}, {3}", month, day[2], day[0])
        born -> tr("Born {1} {2}, {3} (age {4})", month, day[2], day[0], age)
        else -> tr("Died {1} {2}, {3} (age {4})", month, day[2], day[0], age)
    }
}

/** Today's year, month and day (UTC) from [ms] since 1970. */
private fun today(ms: Long): List<Int> {
    // Howard Hinnant's days-to-civil.
    val z = ms.floorDiv(86_400_000L) + 719_468; val era = z.floorDiv(146_097L); val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365; val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153; val d = doy - (153 * mp + 2) / 5 + 1; val m = if (mp < 10) mp + 3 else mp - 9
    return listOf((yoe + era * 400 + if (m <= 2) 1 else 0).toInt(), m.toInt(), d.toInt())
}

private fun monthName(m: Int): String = when (m) {
    1 -> tr("January"); 2 -> tr("February"); 3 -> tr("March"); 4 -> tr("April"); 5 -> tr("May"); 6 -> tr("June")
    7 -> tr("July"); 8 -> tr("August"); 9 -> tr("September"); 10 -> tr("October"); 11 -> tr("November"); else -> tr("December")
}
