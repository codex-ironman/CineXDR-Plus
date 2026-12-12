package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Keep the tap targets larger than the visible pill. */
@Composable
internal fun FeedCapsule(home: () -> Unit, search: () -> Unit) {
    val homeLabel = tr("Home")
    val searchLabel = tr("Search")
    Box(Modifier.clearOfTop().padding(start = 10.dp, top = 4.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.size(90.dp, 36.dp).shadow(6.dp, CircleShape)
            .background(Ink.raised, CircleShape).border(1.dp, Ink.line, CircleShape),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Spacer(Modifier.width(1.dp).height(14.dp).background(Ink.mute.copy(alpha = .35f)))
        }
        Row {
            Box(Modifier.size(48.dp).semantics { contentDescription = homeLabel }.pressable(24.dp, onClick = home), Alignment.Center) {
                Icon(Icons.home, 18.dp, Ink.ivory)
            }
            Box(Modifier.size(48.dp).semantics { contentDescription = searchLabel }.pressable(24.dp, onClick = search), Alignment.Center) {
                Icon(Icons.search, 19.dp, Ink.pandan)
            }
        }
    }
}
