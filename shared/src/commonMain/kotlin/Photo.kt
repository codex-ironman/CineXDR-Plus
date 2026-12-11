package com.cinexdr

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

/** A photo's square, as JPEG: [px] across at most, the middle of the picture, held the way it was taken. Null where it can't be read. */
expect fun squarePhoto(bytes: ByteArray, px: Int, quality: Int): ByteArray?
/** A GIF's pictures, each [px] across at most (its middle square), and how long each shows; null where it has one picture or none. */
expect fun gifFrames(bytes: ByteArray, px: Int): Frames?
class Frames(val pictures: List<ImageBitmap>, val ms: List<Int>)

fun isGif(b: ByteArray) = b.size > 6 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()
/** A GIF goes to the other devices as it is: no bigger than a playlist file does ([FILE_MOST] in text). */
const val GIF_MOST = FILE_MOST / 4 * 3
/** The most pictures of a GIF kept to show; those of a longer one are left out between. */
const val GIF_FRAMES = 60
private const val PHOTO_PX = 256
/** A photo fits in one piece of sync. */
private const val PHOTO_MOST = 24_000

/** A picture chosen, as a profile keeps it: a GIF that moves, as it is (where it isn't too big); anything else a small square. */
class Chosen(val text: String, val stillGif: Boolean)
fun choosePhoto(bytes: ByteArray): Chosen? {
    if (isGif(bytes) && bytes.size <= GIF_MOST && gifFrames(bytes, 8) != null) return Chosen(Base64.encode(bytes), false)
    for (px in listOf(PHOTO_PX, 192, 128)) for (q in listOf(85, 75, 60, 45)) {
        val text = Base64.encode(squarePhoto(bytes, px, q) ?: return null)
        if (text.length <= PHOTO_MOST) return Chosen(text, isGif(bytes) && bytes.size > GIF_MOST)
    }
    return null
}

/** What was read of each picture, by its name: they are few, and seen again and again. */
private val photoBytes = HashMap<String, ByteArray>()
private val photoFrames = HashMap<String, Frames>()
private const val FRAME_PX = 192

/** A profile's own picture, filling [modifier]: a GIF moves. */
@Composable
fun PhotoFace(id: String, size: Dp, shape: Shape, modifier: Modifier) {
    val platform = LocalStore.current.platform
    val bytes by produceState(photoBytes[id], id) {
        if (value == null) value = withContext(Dispatchers.Default) { platform.read(photoFile(id))?.takeIf { it.isNotEmpty() }?.let { runCatching { Base64.decode(it) }.getOrNull() } }?.also { photoBytes[id] = it }
    }
    val frames by produceState(photoFrames[id], id, bytes) {
        val b = bytes
        if (value == null && b != null && isGif(b)) value = withContext(Dispatchers.Default) { gifFrames(b, FRAME_PX) }?.also { photoFrames[id] = it }
    }
    val px = with(LocalDensity.current) { size.roundToPx() }
    val context = LocalPlatformContext.current
    val f = frames; val b = bytes
    when {
        f != null -> {
            var i by remember(f) { mutableIntStateOf(0) }
            LaunchedEffect(f) { while (true) { delay(f.ms[i].coerceAtLeast(20).toLong()); i = (i + 1) % f.pictures.size } }
            Image(f.pictures[i], null, modifier, contentScale = ContentScale.Crop)
        }
        b != null -> {
            val request = remember(id, px) { ImageRequest.Builder(context).data(b).size(px, px).memoryCacheKey("photo$id@$px").build() }
            AsyncImage(request, null, modifier, contentScale = ContentScale.Crop)
        }
        else -> Box(modifier.background(Ink.raised, shape))
    }
}
