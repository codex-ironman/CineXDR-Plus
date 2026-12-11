package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest

private enum class Group(val word: String) { Playing("Playing"), Quality("Quality"), Sound("Sound"), Subtitles("Subtitles"), Skipping("Skipping"), Touch("Touch"); val label get() = tr(word) }

internal fun playerGroups() = Group.entries.map { it.word }

/** For every video. The tabs stay; a line shows what it is set to, and opens its choices or turns with left and right. */
@Composable
fun PlayerSettings(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs; val tv = store.platform.keys
    val edge = if (wide) 28.dp else 20.dp
    var group by remember { mutableStateOf(Group.Playing) }
    var opened by remember { mutableStateOf<String?>(null) }
    val head = remember { FocusRequester() }; val back = remember { FocusRequester() }
    val others by produceState(emptyList<Pair<String, String>>()) { value = store.platform.players() }
    if (tv) LaunchedEffect(Unit) { head.take() }
    // Back on the line whose choices were open.
    if (tv) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (!back.take()) head.take() } } }
    fun set(f: (Prefs) -> Prefs) { store.setPrefs(f) }
    fun mark(name: String) = if (opened == name) Modifier.focusRequester(back) else Modifier
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, f: (Prefs) -> Prefs) = item(name, SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note) { set(f) } }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, about: String? = null, f: (T) -> Unit) = item(name, SettingRow) {
        Pick(name, false, value = label(now), note = note, modifier = mark(name)) { opened = name; nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }
    }
    // Words typed: kept once typing rests, or at Done.
    fun LazyListScope.words(name: String, example: String, now: (Prefs) -> String, f: (Prefs, String) -> Prefs) = item(name, SettingRow) {
        val text = remember { androidx.compose.foundation.text.input.TextFieldState(now(store.prefs)) }
        fun keep() { val x = text.text.toString().trim(); if (x != now(store.prefs)) set { f(it, x) } }
        LaunchedEffect(text) { snapshotFlow { text.text.toString() }.collectLatest { kotlinx.coroutines.delay(700); keep() } }
        Column(Modifier.fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(name, type.label, Modifier.fillMaxWidth(), 2)
            Field(text, example, Modifier.fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done) { keep() }
        }
    }
    val sizes = listOf(0, 2160, 1080, 720, 480, 360)
    fun size(q: Int) = when (q) { -1 -> tr("As on Wi-Fi"); 0 -> tr("What suits this device"); 2160 -> tr("Best there is"); else -> tr("Up to {1}p", q) }
    Column(Modifier.fillMaxSize().ground().clearOfTop(), horizontalAlignment = Alignment.CenterHorizontally) {
        // Its head and its groups in the middle; the list as wide as the window, its rows in the middle, so its scroll bar is at the edge.
        Column(Modifier.fillMaxWidth()) { Column(Modifier.widthIn(max = 780.dp).fillMaxWidth().align(Alignment.CenterHorizontally)) {
            SettingHead(Part.Player, nav, modifier = Modifier.padding(start = edge, end = edge, top = 24.dp))
            Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 10.dp).focusProperties { onEnter = { head.requestFocus() } }.focusGroup(), contentPadding = PaddingValues(edge, 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(Group.entries.filter { it != Group.Touch || store.platform.hasTouch }) { g ->
                    Chip(g.label, g == group, (if (g == group) Modifier.focusRequester(head) else Modifier).onFocusChanged { if (it.isFocused && tv) group = g }) { group = g }
                }
            } }
            if (group == Group.Subtitles) TextPreview(p, Modifier.padding(start = edge, end = edge, top = 10.dp))
            }
            key(group) { Margins(20.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().then(middle.modifier).scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 12.dp, middle.side, 80.dp)) { grouped {
                when (group) {
                    Group.Playing -> {
                        heading(tr("When it starts"))
                        switch(tr("Play the next episode by itself"), p.autoNext) { it.copy(autoNext = !it.autoNext) }
                        choice(tr("Speed videos start at"), startSpeeds, p.speed, { if (it == 1f) tr("Normal") else speedLabel(it) }, about = tr("A watch party always plays at normal speed.")) { x -> set { it.copy(speed = x) } }
                        choice(tr("Left and right move by"), listOf(5, 10, 15, 20, 30, 60, 120), p.step, { if (it < 60) tr("{1} seconds", it) else if (it == 60) tr("1 minute") else tr("{1} minutes", it / 60) }) { x -> set { it.copy(step = x) } }
                        choice(tr("Picture"), Fit.entries, p.fit, { it.label }) { x -> set { it.copy(fit = x) } }
                        if (others.isNotEmpty() || p.player != null) choice(tr("Play videos in"), listOf(null, "ask") + others.map { it.first }, p.player, { id -> when (id) { null -> "CineXDR+"; "ask" -> tr("Ask each time"); else -> others.firstOrNull { it.first == id }?.second ?: id } },
                            about = tr("In another app there are no skips, and the next episode isn't played by itself.")) { x -> set { it.copy(player = x) } }
                        heading(tr("Streams"))
                        switch(tr("Ask for streams early"), p.early, tr("While you are on a title's page, and near the end for the next episode. Starts sooner")) { it.copy(early = !it.early) }
                        switch(tr("Look in other sources"), p.elsewhere, tr("When none of a source's own streams plays")) { it.copy(elsewhere = !it.elsewhere) }
                        choice(tr("Wait for each stream"), (0..10).toList(), p.streamWait, { if (it == 0) tr("Automatic") else if (it == 1) tr("1 second") else tr("{1} seconds", it) },
                            about = tr("How long a stream that sends nothing is given before the next one is tried. Automatic waits longer for slow servers.")) { x -> set { it.copy(streamWait = x) } }
                        switch(tr("Play the last link again"), p.reuseLinks, tr("An episode you played before starts at once with the stream it played with. New ones are found if it no longer plays")) { it.copy(reuseLinks = !it.reuseLinks) }
                        if (p.reuseLinks) choice(tr("Keep the last link for"), listOf(6, 24, 72, 168), p.reuseHours, { if (it < 24) tr("{1} hours", it) else if (it == 24) tr("1 day") else tr("{1} days", it / 24) }, about = tr("A source's links stop working after a while. One that no longer plays only costs a moment.")) { x -> set { it.copy(reuseHours = x) } }
                        heading(tr("Playback"))
                        switch(tr("Hardware decoding"), !p.software, tr("Best left on. Off is for boxes whose picture breaks up; large videos may stutter")) { it.copy(software = !it.software) }
                        if (store.platform.buffers.size > 1) choice(tr("Read ahead"), listOf(0) + store.platform.buffers, p.buffer, { if (it == 0) tr("What suits this device") else "$it MB" }, about = tr("More rides out a bad connection, and takes memory. From the next video.")) { x -> set { it.copy(buffer = x) } }
                        heading(tr("On screen"))
                        switch(tr("Previous and next buttons"), p.turnButtons) { it.copy(turnButtons = !it.turnButtons) }
                        // A television has no Touch tab: its mouse holds for speed too.
                        if (store.platform.isTv) switch(tr("Hold for twice the speed"), p.holdFast, tr("Holding the mouse button on the video")) { it.copy(holdFast = !it.holdFast) }
                        switch(tr("Show the picture's size"), p.sizeMark, tr("Such as 1080p, above the timeline")) { it.copy(sizeMark = !it.sizeMark) }
                        if (previewsHere) switch(tr("Previews on the timeline"), p.previews, tr("A picture of the moment under the mouse or finger. Not over mobile data")) { it.copy(previews = !it.previews) }
                        switch(tr("Streams while it opens"), p.openingStreams, tr("Which stream is being tried, over the picture. Off, only the picture until it plays")) { it.copy(openingStreams = !it.openingStreams) }
                        switch(tr("Details while paused"), p.pauseDetails, tr("After 5 seconds paused: the title, the episode and what happens in it")) { it.copy(pauseDetails = !it.pauseDetails) }
                        switch(tr("Age rating as it starts"), p.startRating, tr("For a few seconds at the top, where the title has one")) { it.copy(startRating = !it.startRating) }
                    }
                    Group.Quality -> {
                        choice(tr("Start videos with"), sizes, p.quality, ::size) { x -> set { it.copy(quality = x) } }
                        if (store.platform.hasMobile) choice(tr("On mobile data"), listOf(-1) + sizes, p.mobileQuality, ::size) { x -> set { it.copy(mobileQuality = x) } }
                        choice(tr("Streams to hide"), Hide.entries, p.hide, { it.label }, if (p.quality == 0 && p.mobileQuality <= 0) tr("Once a quality is chosen above") else p.hide.note) { x -> set { it.copy(hide = x) } }
                        words(tr("Play first: streams that say"), tr("Such as RD+, 1080p, Vidcloud"), { it.playFirst }) { q, x -> q.copy(playFirst = x) }
                        words(tr("Play last: streams that say"), tr("Such as CAM, HEVC"), { it.playLast }) { q, x -> q.copy(playLast = x) }
                        aside(tr("Words in a stream's name, separated by commas: those with the first come before those with the next. Between slashes, a pattern (regex)."), top = 4.dp)
                    }
                    Group.Sound -> {
                        item("volume", SettingRow) { NumberDial(tr("Volume"), p.volume, 100..200, 10, { if (it == 100) tr("Normal") else "$it%" }) { v -> set { it.copy(volume = v) } } }
                        switch(tr("Volume levelling"), p.boost, tr("Quiet speech louder, loud scenes softer")) { it.copy(boost = !it.boost) }
                        choice(tr("Language"), listOf(null) + languagesOf.keys, p.audio?.let { a -> languagesOf.keys.firstOrNull { it == a } ?: a }, { it?.let { l -> tr(l) } ?: tr("As the video has it") }) { x -> set { it.copy(audio = x, audioToo = it.audioToo?.takeIf { t -> x != null && t != x }) } }
                        // A second, for when the first isn't there: streams with either play before those in another language.
                        if (p.audio != null) {
                            val first = languageOf(p.audio)
                            choice(tr("Second language"), listOf(null) + languagesOf.keys.filter { it != first }, p.audioToo, { it?.let { l -> tr(l) } ?: tr("None") }) { x -> set { it.copy(audioToo = x) } }
                            aside(tr("Streams with the sound in these play first. One that turns out to be in another language gives way to the next, while there is one."), top = 4.dp)
                        }
                    }
                    Group.Subtitles -> {
                        switch(tr("Show them when a video has some"), p.showSubtitles, tr("Turning them off while watching lasts until the app closes")) { it.copy(showSubtitles = !it.showSubtitles) }
                        choice(tr("Language"), languagesOf.keys.toList(), p.subtitleLang, { tr(it) }) { x -> set { it.copy(subtitleLang = x) } }
                        textLook(p, store)
                        choice(tr("Text encoding"), listOf(null) + encodings.values, p.encoding, { e -> encodings.entries.firstOrNull { it.value == e }?.key?.let { k -> tr(k) } ?: tr("Found out") }, about = tr("Only when subtitles show as strange letters. From the next video.")) { x -> set { it.copy(encoding = x) } }
                        item("reset", SettingRow) { Pick(tr("Back to how they were"), false, note = tr("The look of the text, not the language")) { set { it.plainText() } } }
                    }
                    Group.Skipping -> {
                        switch(tr("Offer to skip intro, recap and credits"), p.skips, tr("Also marks them on the timeline")) { it.copy(skips = !it.skips) }
                        if (p.skips) {
                            switch("AniSkip", p.aniSkip, tr("Times for anime. Told the title and episode you play")) { it.copy(aniSkip = !it.aniSkip) }
                            switch("IntroDB", p.introDb, tr("Times for series. Told the title and episode you play")) { it.copy(introDb = !it.introDb) }
                            switch(tr("Look titles up by name"), p.matchNames, tr("Asks Cinemeta, and IMDb for names not in English, where a source doesn't say which title it is")) { it.copy(matchNames = !it.matchNames) }
                            heading(tr("Skip without asking"))
                            for ((kind, name, note) in listOf(Triple(SkipKind.Intro, tr("Intro and openings"), tr("Skips intros and anime openings as they start")), Triple(SkipKind.Recap, tr("Recap"), tr("Skips what happened before as it starts")),
                                Triple(SkipKind.Credits, tr("Credits and endings"), tr("Skips credits and anime endings as they start; to the next episode where it plays by itself"))))
                                switch(name, kind in p.autoSkip, note) { it.copy(autoSkip = if (kind in it.autoSkip) it.autoSkip - kind else it.autoSkip + kind) }
                        }
                        switch(tr("Send skip times"), p.sendSkips, tr("In the player, under More: mark an intro, recap or credits and send it to AniSkip or IntroDB for everyone. They are told the title, the episode and the times")) { it.copy(sendSkips = !it.sendSkips) }
                    }
                    Group.Touch -> {
                        if (store.platform.canFloat) switch(tr("Small window when I leave"), p.floatAway, tr("The video goes on over other apps")) { it.copy(floatAway = !it.floatAway) }
                        switch(tr("Turn the phone with the video"), p.turn) { it.copy(turn = !it.turn) }
                        choice(tr("Swipe on the left"), Swipe.entries, p.leftSwipe, { it.label }) { x -> set { it.copy(leftSwipe = x) } }
                        choice(tr("Swipe on the right"), Swipe.entries, p.rightSwipe, { it.label }) { x -> set { it.copy(rightSwipe = x) } }
                        switch(tr("Double tap to move"), p.doubleTap) { it.copy(doubleTap = !it.doubleTap) }
                        switch(tr("Swipe sideways to seek"), p.swipeSeek) { it.copy(swipeSeek = !it.swipeSeek) }
                        switch(tr("Hold for twice the speed"), p.holdFast) { it.copy(holdFast = !it.holdFast) }
                    }
                }
            } } } }
        }
    }
}

/** How subtitles look: the same lines here and beside a playing video. */
fun LazyListScope.textLook(p: Prefs, store: Store) {
    fun set(f: (Prefs) -> Prefs) { store.setPrefs(f) }
    item("look size", SettingRow) { NumberDial(tr("Size"), p.size, 60..220, 10) { v -> set { it.copy(size = v) } } }
    item("look raise", SettingRow) { NumberDial(tr("Height"), p.raise, 0..40, 2) { v -> set { it.copy(raise = v) } } }
    item("look tint", SettingRow) { Dial(tr("Colour"), Tint.entries, p.text, { it.label }) { v -> set { it.copy(text = v) } } }
    item("look solid", SettingRow) { NumberDial(tr("Opacity"), p.textSolid, 20..100, 10) { v -> set { it.copy(textSolid = v) } } }
    item("look edge", SettingRow) { Dial(tr("Edge"), Edge.entries, p.edge, { it.label }) { v -> set { it.copy(edge = v) } } }
    if (p.edge == Edge.Outline) item("look outline", SettingRow) { NumberDial(tr("Outline thickness"), p.outline, 50..400, 25) { v -> set { it.copy(outline = v) } } }
    item("look box", SettingRow) { NumberDial(tr("Background"), p.boxSolid, 0..100, 10, { if (it == 0) tr("None") else "$it%" }) { v -> set { it.copy(box = v) } } }
    if (p.boxSolid > 0) item("look box tint", SettingRow) { Dial(tr("Background colour"), listOf(Tint.Black, Tint.Grey, Tint.White), p.boxTint, { it.label }) { v -> set { it.copy(boxTint = v) } } }
    item("look font", SettingRow) { Dial(tr("Letters"), Letters.entries, p.font, { it.label }) { v -> set { it.copy(font = v) } } }
    item("look bold", SettingRow) { Pick(tr("Bold"), p.bold, value = if (p.bold) tr("On") else tr("Off")) { set { it.copy(bold = !it.bold) } } }
}

/** The lower part of a picture, at two thirds of its size on a television. */
@Composable
private fun TextPreview(p: Prefs, modifier: Modifier) {
    val tall = 360
    val style = TextStyle(
        Color(p.text.at(p.textSolid)), (tall * .0533f * p.size / 100).sp, if (p.bold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = when (p.font) { Letters.Plain -> FontFamily.SansSerif; Letters.Serif -> FontFamily.Serif; Letters.Mono -> FontFamily.Monospace },
        shadow = if (p.edge == Edge.Shadow) Shadow(Color.Black, Offset(3f, 3f), 4f) else null,
    )
    Box(modifier.fillMaxWidth().height(116.dp).background(remember { Brush.linearGradient(listOf(Color(0xFF34506A), Color(0xFF9A7B58), Color(0xFF22313F))) }, RoundedCornerShape(14.dp))) {
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = (tall * p.raise / 100f).coerceAtMost(116f - 24f - tall * .06f * p.size / 100).coerceAtLeast(0f).dp).background(Color(p.boxTint.at(p.boxSolid))).padding(horizontal = 4.dp)) {
            if (p.edge == Edge.Outline) Txt(tr("This is how subtitles look"), style.copy(color = if (p.text == Tint.Black) Color.White else Color.Black, drawStyle = Stroke(5f * p.outline / 100)))
            Txt(tr("This is how subtitles look"), style)
        }
    }
}
