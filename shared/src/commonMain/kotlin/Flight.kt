package com.cinexdr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** The picture of the one who watches: at its corner, or on its line in Settings, and on its way between the two. */
class Flight {
    var corner by mutableStateOf<Rect?>(null)
    var line by mutableStateOf<Rect?>(null)
    var cornerHere by mutableStateOf(false)
    var lineHere by mutableStateOf(false)
    /** 0 at the corner, 1 on the line. */
    val at = Animatable(0f)
    val away get() = at.value > 0f && at.value < 1f
}

/** One of its two places: there when it has landed. */
@Composable
fun Modifier.avatarSpot(f: Flight, line: Boolean): Modifier {
    DisposableEffect(f) { if (line) f.lineHere = true else f.cornerHere = true; onDispose { if (line) f.lineHere = false else f.cornerHere = false } }
    return onGloballyPositioned { c -> val r = c.boundsInRoot(); if (line) f.line = r else f.corner = r }.graphicsLayer { alpha = if (f.at.value == (if (line) 1f else 0f)) 1f else 0f }
}

/** Over the page, only while it flies. */
@Composable
fun FlyingAvatar(nav: Nav) {
    val store = LocalStore.current; val f = nav.flight
    val there = nav.tab == Tab.Settings
    val fresh = remember { booleanArrayOf(true) }
    LaunchedEffect(there) {
        val to = if (there) 1f else 0f
        val first = fresh[0]; fresh[0] = false
        if (f.at.value == to) return@LaunchedEffect
        // Scrolled off its page, there is nothing to fly from or to.
        val seen = nav.settings.firstVisibleItemIndex <= 2
        if (first || store.light || !seen) { f.at.snapTo(to); return@LaunchedEffect }
        for (i in 0..5) { withFrameNanos { }; if ((if (there) f.lineHere else f.cornerHere) && f.line != null && f.corner != null) break }
        if (!(if (there) f.lineHere else f.cornerHere) || f.line == null || f.corner == null || f.line!!.isEmpty || f.corner!!.isEmpty) { f.at.snapTo(to); return@LaunchedEffect }
        f.at.animateTo(to, tween(440, easing = FastOutSlowInEasing))
    }
    // There all along, unseen: its picture is ready when it sets off.
    if (!store.light) Box(Modifier.offset {
        val a = f.corner ?: return@offset IntOffset.Zero; val b = f.line ?: return@offset IntOffset.Zero
        // A little bow in its way, rather than a straight line.
        val p = f.at.value; val q = p * p * (3 - 2 * p)
        IntOffset((a.left + (b.left - a.left) * p).roundToInt(), (a.top + (b.top - a.top) * q).roundToInt())
    }.graphicsLayer {
        val a = f.corner?.width ?: 1f; val b = f.line?.width ?: 1f
        val s = (a + (b - a) * f.at.value) / 44.dp.toPx()
        // Also where the spot it rests on has just gone, until it sets off: the line by leaving Settings with it in sight,
        // not by scrolling it out of the list, which leaves its last place behind.
        val leaving = !there && nav.settings.firstVisibleItemIndex <= 2
        alpha = if (f.away || f.at.value == 1f && !f.lineHere && leaving && f.line != null && f.corner != null ||f.at.value == 0f && !f.cornerHere && there && f.corner != null && f.line != null) 1f else 0f
        transformOrigin = TransformOrigin(0f, 0f); scaleX = s; scaleY = s
    }) { Avatar(store.profile, 44.dp) }
}
