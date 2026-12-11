package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

/** What opens over the video from its own button. */
enum class Quick { Volume, Speed }

val speeds = listOf(.5f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)
/** What a video may start at (Settings, Player). */
val startSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)

/** A speed chosen in the player: it plays at it now, and the next videos start at it (Settings' "Speed videos start at"); a watch party's isn't kept. */
fun Store.chooseSpeed(player: Player, v: Float) {
    player.changeSpeed(v)
    if (!party.active && prefs.speed != v) setPrefs { it.copy(speed = v) }
}
fun speedLabel(v: Float) = (if (v == v.toInt().toFloat()) v.toInt().toString() else ((v * 100).roundToInt() / 100f).toString()) + "x"

/** A round button over the video; a mouse resting on it is told what it does. */
@Composable
fun PlayerKey(icon: ImageVector, tip: String, size: Int = 40, tint: Color = Color.White, onClick: () -> Unit) {
    val desk = LocalStore.current.platform.hasWindow
    var over by remember { mutableStateOf(false) }
    Box(
        Modifier.then(if (!desk) Modifier else Modifier.pointerInput(Unit) {
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); when (e.type) { PointerEventType.Enter -> over = true; PointerEventType.Exit, PointerEventType.Press -> over = false } } }
        }).pressable((size / 2).dp) { over = false; onClick() }.semantics { contentDescription = tip }.size(size.dp),
        Alignment.Center,
    ) {
        Icon(icon, (size * .5f).dp, tint)
        if (over) Tip(tip)
    }
}

/** A word above what it is about, or below where there is no room above. */
@Composable
private fun Tip(text: String) {
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.roundToPx() }
    val place = remember(gap) { object : PopupPositionProvider {
        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
            val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(4, (windowSize.width - popupContentSize.width - 4).coerceAtLeast(4))
            val above = anchorBounds.top - popupContentSize.height - gap
            return IntOffset(x, if (above >= 0) above else anchorBounds.bottom + gap)
        }
    } }
    Popup(popupPositionProvider = place, properties = PopupProperties(focusable = false)) {
        Txt(text, LocalType.current.small.copy(color = Color.White), Modifier.background(Color(0xF0181A1F), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

/** Buttons that belong together, on one dark ground. */
@Composable
fun KeyPill(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.background(Color(0x8C101216), RoundedCornerShape(24.dp)).padding(horizontal = 4.dp, vertical = 2.dp), Arrangement.spacedBy(0.dp), Alignment.CenterVertically, content = content)

/** Volume or speed, in a card that rises from the bar: one wide line to drag, and the usual ones a tap away. */
@Composable
fun QuickPanel(what: Quick, player: Player, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    // Up to 100 is the device's or the app's own level; above it, the boost.
    var level by remember { mutableIntStateOf(if (store.prefs.volume > 100) store.prefs.volume else (store.platform.nudgeVolume(0f) * 100).roundToInt()) }
    var before by remember { mutableIntStateOf(100) }
    fun loud(v: Int) {
        val to = v.coerceIn(0, 200); level = to
        val now = store.platform.nudgeVolume(0f)
        store.platform.nudgeVolume((minOf(to, 100) / 100f) - now)
        val boost = maxOf(100, to); if (store.prefs.volume != boost) store.setPrefs { it.copy(volume = boost) }
    }
    fun fast(v: Float) = store.chooseSpeed(player, (v.coerceIn(.25f, 4f) * 4).roundToInt() / 4f)
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } }.safeDrawingPadding()) {
        Column(
            (if (wide) Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 64.dp).width(360.dp) else Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 76.dp).fillMaxWidth())
                .pointerInput(Unit) { detectTapGestures { } }
                .background(Color(0xFF101216), RoundedCornerShape(22.dp)).border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(22.dp)).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(if (what == Quick.Speed) tr("Speed") else tr("Volume"), type.label.copy(color = Color.White), Modifier.weight(1f))
                Txt(if (what == Quick.Speed) speedLabel(player.speed) else "$level%", type.row.copy(color = if (what == Quick.Volume && level > 100) Ink.pandan else Color.White), Modifier.padding(end = 4.dp))
                PlayerKey(Icons.close, tr("Close"), 36, Color(0xB3FFFFFF), onClick = onClose)
            }
            Column(Modifier.padding(end = 8.dp, top = 12.dp)) {
                when (what) {
                    Quick.Volume -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.background(Color(0x1AFFFFFF), RoundedCornerShape(20.dp))) {
                                PlayerKey(if (level == 0) Icons.mute else Icons.sound, if (level == 0) tr("Unmute") else tr("Mute"), 40) { if (level == 0) loud(before.coerceAtLeast(10)) else { before = level; loud(0) } }
                            }
                            Bar(level / 200f, Modifier.weight(1f), mark = .5f) { loud((it * 200 / 5).roundToInt() * 5) }
                        }
                        Txt(tr("Above 100% is a boost"), type.small.copy(color = if (level > 100) Ink.pandan else Color(0x80FFFFFF)), Modifier.padding(start = 52.dp, top = 8.dp))
                    }
                    Quick.Speed -> {
                        Row(Modifier.fillMaxWidth().background(Color(0x1AFFFFFF), RoundedCornerShape(14.dp)).padding(3.dp)) {
                            speeds.forEach { v ->
                                val on = v == player.speed
                                Box(Modifier.weight(1f).pressable(11.dp) { fast(v) }.background(if (on) Ink.pandan else Color.Transparent, RoundedCornerShape(11.dp)).height(38.dp), Alignment.Center) {
                                    Txt(speedLabel(v), type.small.copy(color = if (on) Ink.on else Color.White))
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Box(Modifier.background(Color(0x1AFFFFFF), RoundedCornerShape(20.dp))) { PlayerKey(Icons.less, tr("Slower"), 40) { fast(player.speed - .25f) } }
                            Bar((player.speed - .25f) / 3.75f, Modifier.weight(1f), mark = .75f / 3.75f) { fast(.25f + it * 3.75f) }
                            Box(Modifier.background(Color(0x1AFFFFFF), RoundedCornerShape(20.dp))) { PlayerKey(Icons.plus, tr("Faster"), 40) { fast(player.speed + .25f) } }
                        }
                    }
                }
            }
        }
    }
}

/** A thick line, filled as far as it is set; past [mark] it is in the accent. */
@Composable
private fun Bar(at: Float, modifier: Modifier, mark: Float, set: (Float) -> Unit) {
    val fill = Ink.pandan
    Box(modifier.height(40.dp).pointerInput(Unit) { detectTapGestures { set((it.x / size.width).coerceIn(0f, 1f)) } }.pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> c.consume(); set((c.position.x / size.width).coerceIn(0f, 1f)) } }.drawBehind {
        val h = 12.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val w = size.width; val on = w * at.coerceIn(0f, 1f); val m = w * mark
        drawRoundRect(Color(0x26FFFFFF), Offset(0f, y), Size(w, h), r)
        drawRoundRect(Color.White, Offset(0f, y), Size(minOf(on, m).coerceAtLeast(h), h), r)
        if (on > m) drawRoundRect(fill, Offset(m - h / 2, y), Size(on - m + h / 2, h), r)
        drawRect(Color(0x66101216), Offset(m - 1.dp.toPx(), y), Size(2.dp.toPx(), h))
        drawCircle(Color.White, 10.dp.toPx(), Offset(on.coerceIn(h / 2, w - h / 2), size.height / 2))
    })
}
