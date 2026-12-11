package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToLong

/** Where the card is seen from: a phone in the hand, a computer's window, a television across the room. */
enum class Seen(val width: Dp, val pad: Dp, val gap: Dp, val scale: Float) { Phone(248.dp, 12.dp, 10.dp, 1f), Desk(280.dp, 14.dp, 12.dp, 1.05f), Tv(360.dp, 18.dp, 14.dp, 1.3f) }

private fun decimals(x: Double, places: Int): String {
    val f = if (places == 2) 100 else 10
    val n = (x * f).roundToLong()
    return "${n / f}.${(n % f).toString().padStart(places, '0')}"
}
fun speedText(bytes: Long): String = if (bytes >= 1_000_000) tr("{1} MB/s", decimals(bytes / 1e6, 2)) else tr("{1} KB/s", (bytes / 1000).toString())
fun amountText(got: Long, size: Long): String =
    if (size >= 10_000_000_000) tr("{1} / {2} GB", decimals(got / 1e9, 2), decimals(size / 1e9, 2)) else tr("{1} / {2} MB", decimals(got / 1e6, 1), decimals(size / 1e6, 1))

/** Not keeping ahead of the player, or not playing yet: the whole card is wanted. */
fun TorrentStats?.trouble(waiting: Boolean): Boolean = this == null || health(waiting) != Color(0xFF5BD47A)

/** Green while it keeps ahead, amber while it is getting there, red when nothing comes. */
private fun TorrentStats.health(waiting: Boolean): Color = when {
    stage == TorrentStage.Waiting || stage == TorrentStage.Stopped -> Color(0xFFFF6A4D)
    waiting || stage == TorrentStage.Details || stage == TorrentStage.Starting || buffer in 0..39 -> Color(0xFFF2BE3E)
    else -> Color(0xFF5BD47A)
}

/**
 * The torrent that plays, over the video. [small]: all is well and the controls are away, so a line of the speed, seeds and
 * peers, and buffer is enough; the whole card comes back with the controls, or by itself when there is trouble.
 */
@Composable
fun TorrentCard(stats: TorrentStats?, waiting: Boolean, seen: Seen, small: Boolean, modifier: Modifier = Modifier) {
    androidx.compose.animation.AnimatedContent(
        small, modifier,
        transitionSpec = { (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200))).using(androidx.compose.animation.SizeTransform(clip = false)) },
        contentAlignment = if (seen == Seen.Tv) Alignment.TopEnd else Alignment.TopStart,
    ) { little -> if (little) TorrentLine(stats, waiting, seen) else TorrentWhole(stats, waiting, seen) }
}

/** The card made small: dimmer, in one line. */
@Composable
private fun TorrentLine(stats: TorrentStats?, waiting: Boolean, seen: Seen) {
    val type = LocalType.current; val s = seen.scale
    Row(
        Modifier.graphicsLayer { alpha = .8f }.background(Color(0xA60E1014), RoundedCornerShape(50)).padding(horizontal = (12 * s).dp, vertical = (7 * s).dp),
        Arrangement.spacedBy((8 * s).dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size((7 * s).dp).background(stats?.health(waiting) ?: Color(0xFFF2BE3E), CircleShape))
        val parts = listOfNotNull(stats?.let { speedText(it.speed) }, stats?.let { "${it.seeds}/${it.peers}" }, stats?.buffer?.takeIf { it >= 0 }?.let { tr("{1}%", it) })
        Txt(parts.joinToString("  ·  ").ifEmpty { "–" }, type.small.copy(color = Color.White, fontSize = type.small.fontSize * s))
    }
}

/**
 * The torrent that plays, over the video: its state, how fast it comes, from how many, how much of the file is in, and how
 * much of what is read ahead of the player. [waiting]: the player is waiting for more. Null [stats]: not heard yet.
 */
@Composable
private fun TorrentWhole(stats: TorrentStats?, waiting: Boolean, seen: Seen, modifier: Modifier = Modifier) {
    val type = LocalType.current
    val s = seen.scale
    val caption = type.small.copy(color = Color(0xB3FFFFFF), fontSize = type.small.fontSize * s)
    val value = type.label.copy(color = Color.White, fontSize = type.label.fontSize * s * 1.08f, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    Column(
        modifier.width(seen.width).background(Color(0xD90E1014), RoundedCornerShape(16.dp)).border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(16.dp)).padding(seen.pad),
        Arrangement.spacedBy(seen.gap),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size((8 * s).dp).background(stats?.health(waiting) ?: Color(0xFFF2BE3E), CircleShape))
            Txt(stats?.stage?.label ?: tr("Finding peers"), type.label.copy(color = Color.White, fontSize = type.label.fontSize * s), Modifier.padding(start = 8.dp).weight(1f))
            Txt(tr("Torrent"), caption)
        }
        @Composable fun Cell(name: String, text: String, m: Modifier) = Column(m) {
            Txt(name, caption, maxLines = 2)
            Txt(text, value, Modifier.padding(top = 2.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cell(tr("Download speed"), stats?.let { speedText(it.speed) } ?: "–", Modifier.weight(1f))
            Cell(tr("Seeds / peers"), stats?.let { "${it.seeds} / ${it.peers}" } ?: "–", Modifier.weight(1f))
        }
        // How much of the file is in, and of what is read ahead of the player: each a line of its own, its bar under it.
        @Composable fun Line(name: String, text: String, part: Float, tint: Color) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Txt(name, caption, Modifier.weight(1f).padding(end = 8.dp))
                Txt(text, value)
            }
            Box(Modifier.fillMaxWidth().height((4 * s).dp).drawBehind {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color(0x33FFFFFF), cornerRadius = r)
                if (part > 0f) drawRoundRect(tint, size = Size(maxOf(size.height, size.width * part.coerceIn(0f, 1f)), size.height), cornerRadius = r)
            })
        }
        Line(tr("Downloaded"), stats?.let { amountText(it.got, it.size) } ?: "–", stats?.part ?: 0f, Color(0xFF5BD47A))
        Line(tr("Buffer"), stats?.buffer?.takeIf { it >= 0 }?.let { tr("{1}%", it) } ?: "–", (stats?.buffer ?: 0).coerceAtLeast(0) / 100f, Color(0xFF7AB8FF))
    }
}
