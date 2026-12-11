package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Trakt and the like: what is watched here is told there, for the profile in use. */
@Composable
fun TrackersPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val t = store.trackers
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    var pressed by remember { mutableStateOf<Tracker?>(null) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    var invite by remember { mutableStateOf<Invite?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val edge = if (wide) 28.dp else 20.dp
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; back.take() } } }
    fun stop() { job?.cancel(); job = null; invite = null; nav.closedSheet++ }
    fun enter(x: Tracker) {
        said = null; job?.cancel()
        job = scope.launch {
            val wrong = if (x.page) { if (store.platform.canSignIn) t.byPage(x) else tr("{1} can't be signed in to on this device yet", x.label) } else t.byCode(x) { invite = it }
            said = wrong?.let(::bad) ?: good(tr("{1} is on. What you watch from now on is told there", x.label))
            invite = null; job = null; nav.closedSheet++
        }
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped {
            item { SettingHead(Part.Trackers, nav, tr("What {1} watches here is marked there. Each profile has its own logins, and they stay on this device.", store.profile.label), Modifier.padding(bottom = 10.dp)) }
            said?.let { s -> item { Said(s) } }
            // One with its own choices under it stands apart from the group.
            items(Tracker.entries.size, contentType = { i -> if (Tracker.entries[i] in t.logins && Tracker.entries[i].choices) null else SettingRow }) { i ->
                val x = Tracker.entries[i]; val on = x in t.logins
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Apart from the group, still a line of it to look at: round, with its pill.
                CompositionLocalProvider(LocalEnd provides (LocalEnd.current ?: End.Only)) { Pick(
                    x.label, on, value = if (on) tr("On") else if (pressed == x && job != null) tr("One moment") else tr("Off"), note = x.note, icon = Icons.forward,
                    modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier).then(if (pressed == x) Modifier.focusRequester(back) else Modifier),
                ) {
                    pressed = x
                    if (x.client.isEmpty()) said = bad(tr("This build has no {1}", x.label))
                    else if (on) nav.sheet = Sheet(x.label, tr("What is marked there stays."), listOf(tr("Stay signed in") to {}, tr("Sign out") to { t.signOut(x); Unit }))
                    else enter(x)
                } }
                // What it hears of.
                if (on && x.choices) Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(tr("Send"), type.small)
                    for (k in Kindof.entries) Chip(k.label, k !in t.logins.getValue(x).not) { t.choose(x, k) }
                }
                }
            }
            aside(tr("An episode or film counts as watched at nine tenths. Titles that can't be told apart for certain are left alone."), top = 8.dp)
            aside(tr("Your lists there show in Library, and what you are partway through comes to Keep watching."))
        } } }
        invite?.let { v -> InvitePanel(pressed?.label.orEmpty(), v, ::stop) }
    }
}

@Composable
private fun BoxScope.InvitePanel(name: String, v: Invite, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Row(Modifier.align(Alignment.Center).padding(16.dp).widthIn(max = 640.dp).background(Ink.panel, RoundedCornerShape(26.dp)).padding(28.dp).keepsFocus(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        if (wide) QrPicture(v.page, 184.dp)
        Column(Modifier.weight(1f, fill = false), Arrangement.spacedBy(10.dp)) {
            Txt(tr("Sign in to {1}", name), type.title)
            Txt(tr("Scan this with a phone, or open {1}, and enter", v.page.removePrefix("https://").removePrefix("www.")), type.small, maxLines = 3)
            Txt(v.code, type.hero.copy(color = Ink.pandan, textAlign = TextAlign.Start))
            Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Button(tr("Close"), look = Look.Primary, modifier = Modifier.focusRequester(first), onClick = onClose)
                if (!store.platform.isTv) Button(tr("Open the page")) { store.platform.openPage(v.page) }
                Txt(tr("Waiting for you"), type.small)
            }
        }
    }
}
