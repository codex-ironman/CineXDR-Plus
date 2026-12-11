package com.cinexdr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A poster held: it lifts out of its row to the middle, over the page gone soft, with what can be done with its title beneath. */
class Lift(val title: Title, val from: Rect, val open: () -> Unit, val keep: Boolean, val back: FocusRequester, val token: Any)

/** The poster lifted now, and how far it has come (0 in its row, 1 in the middle). */
class Lifter {
    var now by mutableStateOf<Lift?>(null)
    val k = Animatable(0f)
}

val LocalLifter = staticCompositionLocalOf<Lifter?> { null }

/** Beneath a held poster's lift, the page: soft and darker while it is up. Not on a television unless Full graphics are chosen, nor with light graphics. */
fun Modifier.underLift(l: Lifter, soft: Boolean): Modifier = if (!soft) this else graphicsLayer {
    val r = l.k.value.coerceIn(0f, 1f) * 18.dp.toPx()
    renderEffect = if (l.now != null && r > .5f) BlurEffect(r, r, TileMode.Decal) else null
}

@Composable
fun LiftLayer(l: Lifter, nav: Nav) {
    val lift = l.now ?: return
    val store = LocalStore.current; val type = LocalType.current
    val still = store.motion != Motion.Full
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var leaving by remember(lift) { mutableStateOf(false) }
    LaunchedEffect(lift) {
        l.k.snapTo(0f)
        if (store.platform.keys) first.take()
        l.k.animateTo(1f, if (still) tween(160) else spring(dampingRatio = .78f, stiffness = 340f))
    }
    fun close(then: (() -> Unit)? = null) {
        if (leaving) return; leaving = true
        scope.launch {
            // Whatever comes next is begun as it goes back, so neither waits on the other.
            then?.invoke()
            l.k.animateTo(0f, if (still) tween(140) else spring(dampingRatio = 1f, stiffness = 520f))
            if (l.now === lift) l.now = null
            if (store.platform.keys) runCatching { lift.back.requestFocus() }
        }
    }
    store.platform.BackHandler(true) { close() }
    val t = lift.title
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current
        // The page behind, darker; a touch there puts the poster back.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = l.k.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = if (still) .7f else .5f)).pointerInput(lift) { detectTapGestures { close() } })
        // Where it comes to: as wide as a phone's poster made larger, and room beneath for its words and lines.
        val ratio = (lift.from.height / lift.from.width).takeIf { it.isFinite() && it > 0f } ?: 1.5f
        val menuH = 52.dp * (if (lift.keep) 3 else 1) + 12.dp
        val tw: Dp = minOf(maxWidth * .56f, 300.dp, (maxHeight - menuH - 120.dp) / ratio).coerceAtLeast(80.dp)
        val th = tw * ratio
        val panelW = maxOf(tw + 40.dp, 260.dp).coerceAtMost(maxWidth - 32.dp)
        val total = th + 62.dp + menuH
        val top = ((maxHeight - total) / 2).coerceAtLeast(24.dp)
        val left = (maxWidth - tw) / 2
        with(d) {
            val tx = lift.from.left - left.toPx(); val ty = lift.from.top - top.toPx(); val s = lift.from.width / tw.toPx()
            val lifted = Modifier.offset(left, top).size(tw, th).graphicsLayer {
                val k = l.k.value
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = tx * (1 - k); translationY = ty * (1 - k)
                val sc = s + (1 - s) * k; scaleX = sc; scaleY = sc
                if (!still) { shadowElevation = 28.dp.toPx() * k.coerceIn(0f, 1f); shape = RoundedCornerShape(10.dp); clip = true }
            }.pointerInput(lift) { detectTapGestures { close(lift.open) } }
            Box(lifted) {
                // The row's own picture, at once; the larger one over it as it comes.
                Poster(t, with(d) { lift.from.width.toDp() }, with(d) { lift.from.height.toDp() }, Modifier.graphicsLayer { transformOrigin = TransformOrigin(0f, 0f); scaleX = 1 / s; scaleY = 1 / s })
                Poster(t, tw, th)
            }
        }
        // Its name, and what can be done: up from beneath as the poster arrives.
        Column(
            Modifier.offset(y = top + th + 14.dp).fillMaxWidth().graphicsLayer {
                val a = ((l.k.value - .45f) / .55f).coerceIn(0f, 1f); alpha = a; translationY = (1 - a) * 18.dp.toPx()
            },
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            Txt(t.name, type.label.copy(color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.widthIn(max = panelW), 2)
            t.year?.let { Txt("$it", type.small.copy(color = Color.White.copy(alpha = .7f)), Modifier.padding(top = 2.dp)) }
            Column(Modifier.padding(top = 14.dp).width(panelW).background(Ink.panel, RoundedCornerShape(18.dp)).padding(6.dp).keepsFocus(), Arrangement.spacedBy(2.dp)) {
                LiftLine(tr("Open its page"), Icons.forward, Modifier.focusRequester(first)) { close(lift.open) }
                if (lift.keep) {
                    val saved = store.isSaved(t)
                    LiftLine(if (saved) tr("In my list") else tr("My list"), if (saved) Icons.check else Icons.plus, lit = saved) { store.toggleSaved(t) }
                    LiftLine(tr("Save to"), Icons.library) { close { nav.saveTo = t } }
                }
            }
        }
    }
}

@Composable
private fun LiftLine(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, lit: Boolean = false, onClick: () -> Unit) {
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).height(48.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), androidx.compose.ui.Alignment.CenterVertically) {
        Txt(name, LocalType.current.label, Modifier.weight(1f))
        Icon(icon, 18.dp, if (lit) Ink.pandan else Ink.mute)
    }
}
