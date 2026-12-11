package com.cinexdr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.asImageBitmap

/** Read small (a phone's photo is large), turned as the file says it was held (from Android 7: before, as it is). */
actual fun squarePhoto(bytes: ByteArray, px: Int, quality: Int): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
    val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val turn = if (android.os.Build.VERSION.SDK_INT >= 24) runCatching { android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1) else 1
    val side = minOf(b.width, b.height); val out = minOf(px, side).coerceAtLeast(1)
    val square = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
    val c = Canvas(square)
    // Turned about the middle: the middle square stays the middle square.
    c.translate(out / 2f, out / 2f)
    when (turn) { 2 -> c.scale(-1f, 1f); 3 -> c.rotate(180f); 4 -> c.scale(1f, -1f); 5 -> { c.scale(-1f, 1f); c.rotate(90f) }; 6 -> c.rotate(90f); 7 -> { c.scale(-1f, 1f); c.rotate(270f) }; 8 -> c.rotate(270f) }
    c.translate(-out / 2f, -out / 2f)
    val from = android.graphics.Rect((b.width - side) / 2, (b.height - side) / 2, (b.width + side) / 2, (b.height + side) / 2)
    c.drawBitmap(b, from, RectF(0f, 0f, out.toFloat(), out.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    b.recycle()
    val o = java.io.ByteArrayOutputStream()
    square.compress(Bitmap.CompressFormat.JPEG, quality, o); square.recycle()
    o.toByteArray()
}.getOrNull()

/** Through Movie, which every Android since the first reads GIFs with: a picture every so often along its time. */
@Suppress("DEPRECATION")
actual fun gifFrames(bytes: ByteArray, px: Int): Frames? = runCatching {
    if (!isGif(bytes)) return null
    val m = android.graphics.Movie.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val d = m.duration(); val w = m.width(); val h = m.height()
    if (d <= 0 || w <= 0 || h <= 0) return null
    val step = maxOf(60, d / GIF_FRAMES)
    val side = minOf(w, h); val out = minOf(px, side).coerceAtLeast(1); val scale = out / side.toFloat()
    val pictures = ArrayList<androidx.compose.ui.graphics.ImageBitmap>(); val ms = ArrayList<Int>()
    var t = 0
    while (t < d) {
        m.setTime(t)
        val b = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(scale, scale); m.draw(c, -(w - side) / 2f, -(h - side) / 2f)
        pictures += b.asImageBitmap(); ms += minOf(step, d - t)
        t += step
    }
    if (pictures.size < 2) null else Frames(pictures, ms)
}.getOrNull()
