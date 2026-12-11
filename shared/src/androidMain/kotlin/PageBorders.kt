package com.cinexdr

/** A page's plain margins ([bordersOf]), read off a copy of its picture at most 480 wide. */
internal actual fun bordersOfImage(image: coil3.Image): Crop {
    val b = (image as? coil3.BitmapImage)?.bitmap ?: return Crop.None
    if (b.width <= 0 || b.height <= 0) return Crop.None
    // A picture kept by the graphics chip can't be read: copied out first.
    val soft = if (android.os.Build.VERSION.SDK_INT >= 26 && b.config == android.graphics.Bitmap.Config.HARDWARE) b.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return Crop.None else b
    val w = minOf(soft.width, 480); val h = maxOf(1, (soft.height.toLong() * w / soft.width).toInt())
    val small = if (w == soft.width) soft else android.graphics.Bitmap.createScaledBitmap(soft, w, h, true)
    val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    if (small !== soft && small !== b) small.recycle()
    if (soft !== b) soft.recycle()
    return bordersOf(w, h) { x, y -> px[y * w + x] }
}
