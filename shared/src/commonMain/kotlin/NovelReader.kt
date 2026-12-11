package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** How far into a chapter, as Keep watching keeps it: of a thousand. */
private const val WHOLE = 1000L

/**
 * A novel's chapter: its words in a column of their own width, on the paper and in the letters chosen. A tap shows and
 * hides what is over it. Where it is (how far down) goes to Keep watching; the end of the chapter leads to the next.
 */
@Composable
fun NovelReaderScreen(r: Screen.Novel, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val chapter = r.chapters[r.index]
    // From Keep watching only the chapter is known: the rest come with the title.
    LaunchedEffect(r) {
        if (!r.partial) return@LaunchedEffect
        val d = try { store.details(r.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@LaunchedEffect
        val at = d.episodes.indexOfFirst { it.data == chapter.data }.takeIf { it >= 0 } ?: d.episodes.indexOfFirst { it.number != null && it.number == chapter.number }
        if (at >= 0) { r.chapters = d.episodes; r.index = at }
    }
    var text by remember(chapter.data) { mutableStateOf<List<Passage>?>(null) }
    var error by remember(chapter.data) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val next = r.chapters.getOrNull(r.index + 1); val before = r.chapters.getOrNull(r.index - 1)
    LaunchedEffect(chapter.data, attempt) {
        error = null
        try { text = store.novelChapter(r.title, chapter); store.opened(r.title, chapter) }
        catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("This chapter could not be opened") }
        // The next one ready by the time this one ends.
        if (text != null && next != null) runCatching { store.novelChapter(r.title, next) }
    }
    var shown by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(false) }
    // Read aloud: the passage and sentence being said, and the word where the voice tells it. A chapter gone to is read from its top.
    val voice = store.voice
    var aloud by remember { mutableStateOf(false) }
    var fromTop by remember { mutableStateOf(false) }
    var restart by remember { mutableIntStateOf(0) }
    fun go(to: Int) { if (to in r.chapters.indices) { r.index = to; shown = false; panel = false; fromTop = true } }
    var spot by remember(chapter.data) { mutableStateOf<Pair<Int, Int>?>(null) }
    var word by remember(chapter.data) { mutableStateOf<IntRange?>(null) }
    val opening = remember(r) { r.chapters[r.index].data }
    val startWithin = if (chapter.data == opening) r.startWithin.coerceIn(0f, 1f) else 0f
    val list = rememberLazyListState()
    val count = text?.size ?: 0
    // Back to where it was left, by the passage that far down.
    LaunchedEffect(chapter.data, count) { if (count > 0) list.scrollToItem(if (startWithin > 0f) 1 + (startWithin * count).toInt().coerceIn(0, count - 1) else 0) }
    // How far down: the passage at the top of the screen, of all of them; the end shown is the whole of it.
    fun place(): Float {
        val l = list.layoutInfo
        if (count == 0 || l.totalItemsCount == 0) return 0f
        if (l.visibleItemsInfo.any { it.index == l.totalItemsCount - 1 }) return 1f
        val first = l.visibleItemsInfo.firstOrNull() ?: return 0f
        val part = if (first.size > 0) (-first.offset).toFloat() / first.size else 0f
        return ((first.index - 1 + part.coerceIn(0f, 1f)) / count).coerceIn(0f, 1f)
    }
    // The sentence being said kept in sight: its paragraph brought up to near the top where it isn't.
    suspend fun follow(i: Int) {
        val l = list.layoutInfo; val h = (l.viewportEndOffset - l.viewportStartOffset).toFloat()
        val item = l.visibleItemsInfo.firstOrNull { it.index == i + 1 }
        if (item != null && item.offset >= h * .08f && item.offset <= h * .7f) return
        if (item != null && item.offset < h * .08f && item.offset + item.size > h * .45f) return
        list.animateScrollToItem(i + 1); list.animateScrollBy(-h * .2f)
    }
    val lang = store.source(r.title.source)?.lang
    LaunchedEffect(aloud, chapter.data, count, restart) {
        val v = voice ?: return@LaunchedEffect
        val all = text ?: return@LaunchedEffect
        if (!aloud) { word = null; return@LaunchedEffect }
        // One voice at a time: music that plays waits.
        if (store.music.player.playing) store.music.player.pause()
        val start = spot ?: if (fromTop) 0 to 0 else (list.firstVisibleItemIndex - 1).coerceIn(0, all.lastIndex) to 0
        fromTop = false
        for (i in start.first until all.size) {
            val x = all[i] as? Passage.Text ?: continue
            val parts = sentences(x.text)
            for ((k, s) in parts.withIndex()) {
                if (i == start.first && k < start.second) continue
                spot = i to k; word = null
                follow(i)
                // The next sentence asked for while this one is said: an online voice takes a moment to answer.
                val after = parts.getOrNull(k + 1)?.let { x.text.substring(it.first, it.last + 1) }
                    ?: all.drop(i + 1).firstNotNullOfOrNull { (it as? Passage.Text)?.text?.let { t -> sentences(t).firstOrNull()?.let { r -> t.substring(r.first, r.last + 1) } } }
                if (after != null) launch { runCatching { v.prepare(after, lang, store.prefs.bookRate, lang?.let { store.prefs.bookVoices[it] }) } }
                // Only onward: a word told late, or counted again from somewhere else, never lights one behind.
                var last = -1
                v.say(x.text.substring(s.first, s.last + 1), lang, store.prefs.bookRate, lang?.let { store.prefs.bookVoices[it] }) { a, b -> if (a > last) { last = a; word = (s.first + a) until (s.first + b) } }
            }
        }
        // The chapter said: on to the next, still aloud.
        word = null
        if (next != null) go(r.index + 1) else { aloud = false; spot = null }
    }
    DisposableEffect(Unit) { onDispose { voice?.stop() } }
    val voices by produceState(emptyList<VoiceChoice>(), voice, store.prefs.onlineVoices) { value = runCatching { voice?.voices() }.getOrNull().orEmpty() }
    var within by remember(chapter.data) { mutableFloatStateOf(startWithin) }
    LaunchedEffect(chapter.data, count) { if (count > 0) snapshotFlow { place() }.collectLatest { w -> within = w; delay(800); store.watched(r.title, chapter, (w * WHOLE).toLong().coerceIn(1, WHOLE), WHOLE, w) } }
    DisposableEffect(chapter.data, count) { onDispose { if (count > 0) store.watched(r.title, chapter, (within * WHOLE).toLong().coerceIn(1, WHOLE), WHOLE, within) } }
    // What is read hides what is over it.
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it && !panel) shown = false } }
    if (store.platform.tellsDiscord) {
        val since = remember { store.platform.now() }
        DisposableEffect(chapter.data, store.prefs.discord) {
            store.platform.showing(if (store.prefs.discord) reading(r.title, chapter, since) else null)
            onDispose { store.platform.showing(null) }
        }
    }
    DisposableEffect(Unit) { store.platform.fullScreen(true); onDispose { store.platform.fullScreen(false) } }
    // The screen kept on while reading, where the person wants it.
    DisposableEffect(store.prefs.bookAwake) { store.platform.keepAwake(store.prefs.bookAwake); onDispose { store.platform.keepAwake(false) } }
    // Scrolling by itself, for now (not kept): a little each frame, faster with the speed; it stops at the chapter's end.
    var auto by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(auto, store.prefs.bookSpeed, chapter.data, count) {
        if (!auto || count == 0) return@LaunchedEffect
        val perSecond = with(density) { (6 * store.prefs.bookSpeed).dp.toPx() }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val step = perSecond * (now - last) / 1e9f; last = now
            try { list.scrollBy(step) } catch (e: CancellationException) { if (!isActive) throw e }
            if (!list.canScrollForward) { auto = false; break }
        }
    }

    val p = store.prefs
    val paper = Color(p.paper.ground); val ink = Color(p.paper.ink)
    val letters = if (p.bookSerif) FontFamily.Serif else type.body.fontFamily
    val words = TextStyle(color = ink, fontSize = p.bookSize.sp, lineHeight = (p.bookSize * p.bookLines).sp, fontFamily = letters)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.take() }
    val scope = rememberCoroutineScope()
    fun by(screens: Float) = scope.launch { list.animateScrollBy(screens * (list.layoutInfo.viewportEndOffset - list.layoutInfo.viewportStartOffset) * .85f) }
    Box(Modifier.fillMaxSize().background(paper).focusRequester(focus).focusable().onPreviewKeyEvent { k ->
        // Volume keys scroll a screen where the person asked: down onward, up back (or the other way round).
        if ((k.key == Key.VolumeUp || k.key == Key.VolumeDown) && p.bookVolumeKeys && store.platform.volumeKeys) {
            if (k.type == KeyEventType.KeyDown) by(if ((k.key == Key.VolumeDown) != p.bookVolumeInverted) 1f else -1f)
            return@onPreviewKeyEvent true
        }
        if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            k.isOk -> { shown = !shown; if (!shown) panel = false; true }
            panel || shown -> false
            k.key == Key.DirectionDown || k.key == Key.PageDown || k.key == Key.Spacebar -> { by(1f); true }
            k.key == Key.DirectionUp || k.key == Key.PageUp -> { by(-1f); true }
            k.key == Key.DirectionRight -> { if (next != null) go(r.index + 1); true }
            k.key == Key.DirectionLeft -> { if (before != null) go(r.index - 1); true }
            else -> false
        }
    }) {
        val got = text
        when {
            error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Txt(error!!, type.body.copy(color = ink), maxLines = 4)
                Button(tr("Try again"), null, Look.Primary) { attempt++ }
            }
            got == null -> Busy(Modifier.align(Alignment.Center))
            got.isEmpty() -> Txt(tr("This chapter has no words"), type.body.copy(color = ink), Modifier.align(Alignment.Center))
            else -> LazyColumn(
                // A colour over the page, as a night light, as chosen.
                Modifier.fillMaxSize().drawWithContent { drawContent(); if (p.bookTint != PageTint.None) drawRect(Color(p.bookTint.colour), alpha = p.bookTintStrength / 100f, blendMode = BlendMode.Multiply) }.pointerInput(Unit) { detectTapGestures { shown = !shown; if (!shown) panel = false } }
                .scrollBar(list), list, PaddingValues(horizontal = if (wide) 40.dp else 22.dp, vertical = 0.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item(key = "top") {
                    Column(Modifier.widthIn(max = p.bookWide.dp).fillMaxWidth().clearOfTop().padding(top = 72.dp, bottom = 26.dp)) {
                        Txt(r.title.name, type.small.copy(color = ink.copy(alpha = .6f)), maxLines = 2)
                        // Where the site begins with the chapter's name itself, it isn't said twice.
                        val said = (got.firstOrNull() as? Passage.Text)?.text?.contains(chapter.label, ignoreCase = true) == true
                        if (!said) Txt(chapter.label, words.copy(fontSize = (p.bookSize * 1.35f).sp, lineHeight = (p.bookSize * 1.8f).sp, fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp), 3)
                    }
                }
                itemsIndexed(got, key = { i, _ -> i }) { i, x ->
                    // While it is read aloud, a paragraph tapped is read from.
                    val m = Modifier.widthIn(max = p.bookWide.dp).fillMaxWidth().padding(bottom = (p.bookSize * .9f).dp)
                        .then(if (spot != null) Modifier.pointerInput(i) { detectTapGestures { spot = i to 0; aloud = true; restart++ } } else Modifier)
                    when (x) {
                        is Passage.Text -> {
                            val here = spot?.takeIf { it.first == i }
                            val said = if (here == null) AnnotatedString(x.text) else buildAnnotatedString {
                                append(x.text)
                                sentences(x.text).getOrNull(here.second)?.let { addStyle(SpanStyle(background = Ink.pandan.copy(alpha = .3f)), it.first, it.last + 1) }
                                word?.let { w -> val a = w.first.coerceIn(0, x.text.length); val b = (w.last + 1).coerceIn(a, x.text.length); if (b > a) addStyle(SpanStyle(background = Ink.pandan.copy(alpha = .7f)), a, b) }
                            }
                            androidx.compose.foundation.text.BasicText(said, m, if (x.heading) words.copy(fontWeight = FontWeight.Bold, fontSize = (p.bookSize * 1.15f).sp) else words)
                        }
                        is Passage.Picture -> AsyncImage(x.url, null, m, contentScale = ContentScale.FillWidth)
                    }
                }
                item(key = "end") {
                    Column(Modifier.widthIn(max = p.bookWide.dp).fillMaxWidth().padding(top = 30.dp, bottom = 140.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth(.3f).height(1.dp).background(ink.copy(alpha = .25f)))
                        if (next != null) {
                            Txt(next.label, type.label.copy(color = ink), maxLines = 2)
                            Button(tr("Next chapter"), Icons.next, Look.Primary) { go(r.index + 1) }
                        } else Txt(tr("The last chapter there is, for now"), type.body.copy(color = ink.copy(alpha = .7f)), maxLines = 2)
                    }
                }
            }
        }
        // Reading aloud: its own small bar, over the words or above the others.
        if (voice != null && (aloud || spot != null)) Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (shown) 84.dp else 22.dp)
                .background(Color(0xF0000000), RoundedCornerShape(26.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            PlayerKey(if (aloud) Icons.pause else Icons.play, if (aloud) tr("Pause") else tr("Read aloud"), 44, Color.White) { aloud = !aloud }
            val rates = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
            Box(Modifier.pressable(16.dp) { store.setPrefs { it.copy(bookRate = rates[(rates.indexOf(it.bookRate) + 1) % rates.size]) }; if (aloud) restart++ }
                .background(Color.White.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) { Txt(speedLabel(p.bookRate), type.small.copy(color = Color.White)) }
            if (lang != null) {
                val chosen = voiceFor(voices, p.bookVoices[lang], lang, store.platform.language)
                Box(Modifier.pressable(16.dp) { chooseVoice(store, nav, voice, lang, voices, reading = aloud) { if (aloud) restart++ } }
                    .background(Color.White.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                    Txt(voices.firstOrNull { it.id == chosen }?.name ?: tr("Voice"), type.small.copy(color = Color.White))
                }
            }
            PlayerKey(Icons.close, tr("Stop reading aloud"), 44, Color.White) { aloud = false; spot = null; word = null }
        }
        if (shown) {
            Row(Modifier.fillMaxWidth().background(Color(0xE6000000)).clearOfTop().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                BackKey(nav)
                // The chapter's name opens the list of them, to go to any.
                Row(Modifier.weight(1f, fill = false).pressable(10.dp) {
                    nav.sheet = Sheet(tr("Chapters"), null, r.chapters.mapIndexed { i, c -> c.label to { go(i) } }, r.index)
                }.padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Txt(r.title.name, type.label.copy(color = Color.White))
                        Txt(chapter.label, type.small.copy(color = Color.White.copy(alpha = .7f)))
                    }
                    if (r.chapters.size > 1) Icon(Icons.down, 18.dp, Color.White.copy(alpha = .7f))
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xE6000000)).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
                if (panel) Box(Modifier.fillMaxWidth(), Alignment.Center) { Box(Modifier.widthIn(max = 560.dp)) { Looks(nav, lang, auto, { auto = it; if (it) { panel = false; shown = false } }) { if (aloud) restart++ } } }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    PlayerKey(Icons.previous, tr("Chapter before"), 40, if (before != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index - 1) }
                    Txt(if (count > 0) tr("{1}% read", (within * 100).toInt()) else "", type.label.copy(color = Color.White), Modifier.weight(1f))
                    if (auto) PlayerKey(Icons.pause, tr("Stop scrolling"), 40, Color.White) { auto = false }
                    if (voice != null) PlayerKey(if (aloud) Icons.pause else Icons.sound, if (aloud) tr("Pause") else tr("Read aloud"), 40, Color.White) { aloud = !aloud }
                    Box(Modifier.pressable(18.dp) { panel = !panel }.background(Color.White.copy(alpha = if (panel) .3f else .14f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Txt(tr("Text"), type.small.copy(color = Color.White))
                    }
                    PlayerKey(Icons.next, tr("Next chapter"), 40, if (next != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index + 1) }
                }
            }
        }
    }
}

/** The words' size, the room between lines, the paper, the letters and how wide the column is: for every novel. */
@Composable
private fun Looks(nav: Nav, lang: String?, auto: Boolean, onAuto: (Boolean) -> Unit, onVoice: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    @Composable
    fun Step(name: String, value: String, less: () -> Unit, more: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Txt(name, type.label.copy(color = Color.White), Modifier.weight(1f))
        PlayerKey(Icons.less, tr("Decrease"), 36, Color.White, less)
        Txt(value, type.label.copy(color = Color.White), Modifier.widthIn(min = 44.dp))
        PlayerKey(Icons.plus, tr("Increase"), 36, Color.White, more)
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
        Step(tr("Text size"), "${p.bookSize}", { store.setPrefs { it.copy(bookSize = (it.bookSize - 1).coerceAtLeast(12)) } }) { store.setPrefs { it.copy(bookSize = (it.bookSize + 1).coerceAtMost(34)) } }
        Step(tr("Line spacing"), MangaParts.number((p.bookLines * 10 + .5f).toInt() / 10.0), { store.setPrefs { it.copy(bookLines = ((it.bookLines - .1f) * 10).toInt().div(10f).coerceAtLeast(1.2f)) } }) { store.setPrefs { it.copy(bookLines = ((it.bookLines + .1f) * 10 + .5f).toInt().div(10f).coerceAtMost(2.4f)) } }
        if (wide) Step(tr("Column width"), "${p.bookWide}", { store.setPrefs { it.copy(bookWide = (it.bookWide - 60).coerceAtLeast(440)) } }) { store.setPrefs { it.copy(bookWide = (it.bookWide + 60).coerceAtMost(1200)) } }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            for (x in Paper.entries) Box(Modifier.pressable(16.dp) { store.setPrefs { it.copy(paper = x) } }.background(Color(x.ground), RoundedCornerShape(16.dp)).border(1.dp, Color.White.copy(alpha = if (p.paper == x) .8f else .25f), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp)) {
                Txt(x.label + if (p.paper == x) " ✓" else "", type.small.copy(color = Color(x.ink)))
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Chip(Letters.Serif.label, p.bookSerif) { store.setPrefs { it.copy(bookSerif = true) } }
            Chip(Letters.Plain.label, !p.bookSerif) { store.setPrefs { it.copy(bookSerif = false) } }
        }
        // A colour over the page, as a night light, and how strong.
        Txt(tr("Tint"), type.small.copy(color = Color.White.copy(alpha = .7f)), Modifier.padding(top = 4.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            for (x in PageTint.entries) Chip(x.label, p.bookTint == x) { store.setPrefs { it.copy(bookTint = x) } }
        }
        if (p.bookTint != PageTint.None) Step(tr("Tint strength"), "${p.bookTintStrength}%", { store.setPrefs { it.copy(bookTintStrength = (it.bookTintStrength - 10).coerceAtLeast(10)) } }) { store.setPrefs { it.copy(bookTintStrength = (it.bookTintStrength + 10).coerceAtMost(80)) } }
        // Scrolling by itself (for now), and how fast; the screen kept on; the volume keys.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Chip(tr("Scroll by itself"), auto) { onAuto(!auto) }
            Chip(tr("Keep the screen on"), p.bookAwake) { store.setPrefs { it.copy(bookAwake = !it.bookAwake) } }
            if (store.platform.volumeKeys) Chip(tr("Volume keys turn pages"), p.bookVolumeKeys) { store.setPrefs { it.copy(bookVolumeKeys = !it.bookVolumeKeys) } }
        }
        Step(tr("Speed of scrolling by itself"), "${p.bookSpeed}", { store.setPrefs { it.copy(bookSpeed = (it.bookSpeed - 1).coerceAtLeast(1)) } }) { store.setPrefs { it.copy(bookSpeed = (it.bookSpeed + 1).coerceAtMost(10)) } }
        // Who reads it aloud: the system's voices for the novel's language, the best first.
        val voice = store.voice
        if (voice != null && lang != null) {
            val all by produceState(emptyList<VoiceChoice>(), voice, store.prefs.onlineVoices) { value = runCatching { voice.voices() }.getOrDefault(emptyList()) }
            val mine = voicesFor(all, lang, store.platform.language)
            if (mine.isNotEmpty()) {
                val chosen = voiceFor(all, p.bookVoices[lang], lang, store.platform.language)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp).pressable(12.dp) { chooseVoice(store, nav, voice, lang, all, reading = false, onVoice) }.padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(tr("Voice"), type.label.copy(color = Color.White), Modifier.weight(1f))
                    Txt(mine.firstOrNull { it.id == chosen }?.let(::voiceLabel) ?: tr("The system's"), type.small.copy(color = Color.White.copy(alpha = .8f)))
                    Icon(Icons.down, 16.dp, Color.White.copy(alpha = .7f))
                }
            }
        }
    }
}

/**
 * The voices to read [lang] in, to choose from: Automatic (the best there is), each voice, the online ones on or off
 * (asked first: what is read is sent), and more from the system. One chosen is kept for every novel in the language, and
 * heard at once: where nothing is being read aloud, a sentence of its own; else [onChosen] goes on reading in it.
 */
fun chooseVoice(store: Store, nav: Nav, voice: Voice, lang: String, all: List<VoiceChoice>, reading: Boolean, onChosen: () -> Unit) {
    val mine = voicesFor(all, lang, store.platform.language)
    val chosen = voiceFor(all, store.prefs.bookVoices[lang], lang, store.platform.language)
    fun took(id: String?) {
        if (reading) return onChosen()
        store.scope.launch { runCatching { voice.say(phraseIn(lang, "This is how your novels will sound."), lang, store.prefs.bookRate, id) { _, _ -> } } }
    }
    fun again() = store.scope.launch { chooseVoice(store, nav, voice, lang, runCatching { voice.voices() }.getOrDefault(all), reading, onChosen) }
    val online = store.prefs.onlineVoices
    nav.sheet = Sheet(tr("Voice") + "  ·  " + languageName(lang), tr("Kept for every novel in this language. More natural voices can be added in your system's settings, under spoken content or text to speech"),
        listOf(tr("Automatic") to { store.setPrefs { it.copy(bookVoices = it.bookVoices - lang) }; took(null) }) +
            mine.map { v -> voiceLabel(v) to { store.setPrefs { it.copy(bookVoices = it.bookVoices + (lang to v.id)) }; took(v.id) } } +
            listOfNotNull(
                if (!voice.canGoOnline) null else if (online) tr("Turn off online voices") to { store.setPrefs { it.copy(onlineVoices = false) }; voice.online = false; again(); Unit }
                else tr("Use online voices") to {
                    nav.sheet = Sheet(tr("Use online voices?"), tr("What is read aloud is sent to Microsoft, which turns it into speech, as Edge's Read aloud does. It needs a connection; without one, this device's own voice reads."),
                        listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) }; voice.online = true; again(); Unit }))
                },
                tr("Get more voices") to { if (!voice.more()) store.notice = tr("Add voices in this device's settings, under text to speech") },
            ),
        if (store.prefs.bookVoices[lang] == null) 0 else 1 + mine.indexOfFirst { it.id == chosen })
}

/** "Ava · Female · Premium · en-US": what the system says of it. */
fun voiceLabel(v: VoiceChoice) = listOfNotNull(v.name, v.female?.let { if (it) tr("Female") else tr("Male") }, when (v.quality) { 3 -> tr("Online"); 2 -> tr("Premium"); 1 -> tr("Enhanced"); else -> null }, v.language.replace('_', '-')).joinToString("  ·  ")
