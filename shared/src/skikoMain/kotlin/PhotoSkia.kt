package com.cinexdr

import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.*

/** Skia reads a photo held the way it was taken: its image is turned as the file says. */
actual fun squarePhoto(bytes: ByteArray, px: Int, quality: Int): ByteArray? = runCatching {
    val image = Image.makeFromEncoded(bytes)
    middle(image, px).encodeToData(EncodedImageFormat.JPEG, quality)?.bytes
}.getOrNull()

/** The middle square of [image], [px] across at most. */
private fun middle(image: Image, px: Int): Image {
    val side = minOf(image.width, image.height); val out = minOf(px, side).coerceAtLeast(1)
    val surface = Surface.makeRasterN32Premul(out, out)
    surface.canvas.drawImageRect(image, Rect.makeXYWH((image.width - side) / 2f, (image.height - side) / 2f, side.toFloat(), side.toFloat()),
        Rect.makeWH(out.toFloat(), out.toFloat()), SamplingMode.LINEAR, null, true)
    return surface.makeImageSnapshot()
}

actual fun gifFrames(bytes: ByteArray, px: Int): Frames? = runCatching {
    val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
    val n = codec.frameCount
    if (n < 2) return null
    val info = codec.framesInfo
    val every = (n + GIF_FRAMES - 1) / GIF_FRAMES
    val whole = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(codec.width, codec.height)) }
    val pictures = ArrayList<androidx.compose.ui.graphics.ImageBitmap>(); val ms = ArrayList<Int>()
    for (i in 0 until n step every) {
        // Each as the GIF shows it: the codec draws in the pictures it is laid over.
        whole.erase(0); codec.readPixels(whole, i)
        pictures += middle(Image.makeFromBitmap(whole), px).toComposeImageBitmap()
        ms += (i until minOf(n, i + every)).sumOf { info[it].duration.takeIf { d -> d > 10 } ?: 100 }
    }
    whole.close(); codec.close()
    Frames(pictures, ms)
}.getOrNull()
