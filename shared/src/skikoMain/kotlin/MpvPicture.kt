package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged

/**
 * Only what draws reads the picture: nothing is composed for a new one. [fill]: the picture covers the whole of it,
 * made in the video's own shape and trimmed at the edges where the two differ (the small window over the others,
 * while it is made larger or smaller), never with black above and below.
 */
@Composable
fun MpvPicture(p: MpvVideo, modifier: Modifier, fill: Boolean = false) {
    var room by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val ratio = p.ratio
    androidx.compose.runtime.LaunchedEffect(room, ratio, fill) {
        val (w, h) = room.width to room.height
        if (w <= 0 || h <= 0) return@LaunchedEffect
        // While the small window is being made larger or smaller, the picture is stretched as it is, and made anew at
        // the new size once the window rests: making one for every step held the window back behind the mouse.
        if (fill) kotlinx.coroutines.delay(150)
        if (!fill || ratio <= 0f) p.size(w, h)
        else if (w.toFloat() / h > ratio) p.size(w, (w / ratio).toInt()) else p.size((h * ratio).toInt(), h)
    }
    androidx.compose.foundation.Canvas(modifier.background(Color.Black).onSizeChanged { room = it }) {
        val f = p.frame ?: return@Canvas
        val iw = f.width.toFloat(); val ih = f.height.toFloat()
        val to = if (!fill) org.jetbrains.skia.Rect.makeWH(size.width, size.height) else {
            val k = maxOf(size.width / iw, size.height / ih); val dw = iw * k; val dh = ih * k
            org.jetbrains.skia.Rect.makeXYWH((size.width - dw) / 2, (size.height - dh) / 2, dw, dh)
        }
        clipRect { drawIntoCanvas { c -> c.nativeCanvas.drawImageRect(f, org.jetbrains.skia.Rect.makeWH(iw, ih), to, org.jetbrains.skia.SamplingMode.LINEAR, null, true) } }
    }
}
