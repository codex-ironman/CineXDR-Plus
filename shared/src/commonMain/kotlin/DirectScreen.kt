package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** Open a file, or Play a link: above the downloads, as what plays without a source. */
@Composable
fun DirectRow(nav: Nav, edge: androidx.compose.ui.unit.Dp) {
    val store = LocalStore.current
    FlowRow(Modifier.padding(start = edge, end = edge, bottom = 12.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
        Chip(tr("Open a file"), false) {
            if (!store.platform.pickVideo { name, url -> nav.push(playDirect(store, url, name)) }) store.notice = tr("This device can't choose files")
        }
        Chip(tr("Play a link"), false) { nav.push(Screen.PlayLink) }
        Chip(tr("Open a torrent file"), false) {
            if (!store.platform.pickTorrent { name, bytes -> playTorrentFile(store, bytes, name)?.let(nav::push) }) store.notice = tr("This device can't choose files")
        }
    }
}

/** An address to play, with the page it came from where its server wants that. */
@Composable
fun PlayLinkPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val address = remember { TextFieldState() }; val from = remember { TextFieldState() }
    val first = remember { FocusRequester() }
    var said by remember { mutableStateOf<Outcome?>(null) }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun play() {
        val u = address.text.toString().trim()
        if (!Regex("^((https?|file|content)://|magnet:\\?).+", RegexOption.IGNORE_CASE).matches(u)) { said = bad(tr("That isn't an address. It begins with http:// or https://")); return }
        nav.pop(); nav.push(playDirect(store, u, null, from.text.toString().trim().ifEmpty { null }))
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column { PageName(tr("Play a link"), nav); Txt(tr("The address of a video: a file on your NAS or computer shared over the web, or a stream (.m3u8, .mp4, .mkv)."), type.body, Modifier.padding(top = 8.dp), 3) } }
        said?.let { s -> item { Said(s) } }
        item { Field(address, tr("Address"), Modifier.fillMaxWidth().focusRequester(first), ImeAction.Go) { play() } }
        item { Field(from, tr("The page it is on (if its server asks)"), Modifier.fillMaxWidth(), ImeAction.Go) { play() } }
        item { Box(Modifier.padding(top = 4.dp)) { Button(tr("Play"), Icons.play, Look.Primary) { play() } } }
    } } }
}
