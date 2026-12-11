package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private class Place(val name: String, val icon: ImageVector, val colour: Color, val url: String)
private val places = listOf(
    Place("Telegram", Icons.telegram, Color(0xFF26A5E4), "https://t.me/m4Aarkz"),
    Place("Discord", Icons.discord, Color(0xFF5865F2), "https://discord.gg/8nm4Y8nuhu"),
    Place("GitHub", Icons.github, Color(0xFF24292F), "https://github.com/Latrixz"),
)

/** In the browser, or as a code for a phone where there is none. */
fun Nav.open(store: Store, name: String, url: String) { if (!store.platform.openPage(url)) link = name to url }

@Composable
fun BoxScope.DeveloperPanel(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val all = remember { List(places.size) { FocusRequester() } }
    var last by remember { mutableIntStateOf(0) }
    fun close() { nav.developer = false; nav.closedSheet++ }
    LaunchedEffect(nav.link == null) { if (nav.link == null) all[last].take() }
    store.platform.BackHandler(nav.link == null) { close() }
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null) { close() }.focusProperties { canFocus = false })
    Column(Modifier.align(Alignment.Center).width(360.dp).background(Ink.panel, RoundedCornerShape(26.dp)).padding(26.dp).keepsFocus(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Txt("Latrixz", type.title)
        Txt(tr("Developer of CineXDR+"), type.small)
        Row(Modifier.padding(top = 18.dp, bottom = 14.dp), Arrangement.spacedBy(22.dp)) {
            places.forEachIndexed { i, p ->
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.focusRequester(all[i]).pressable(32.dp) { last = i; nav.open(store, p.name, p.url) }.size(64.dp).background(p.colour, CircleShape), Alignment.Center) { Icon(p.icon, 28.dp, Color.White) }
                    Txt(p.name, type.label.copy(textAlign = TextAlign.Center), Modifier.padding(top = 10.dp))
                }
            }
        }
        Button(tr("Close")) { close() }
    }
}
