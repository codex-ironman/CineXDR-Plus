package com.cinexdr

/** A page's plain margins ([bordersOf]), read off its picture as if it were at most 480 wide. */
internal actual fun bordersOfImage(image: coil3.Image): Crop {
    val b = (image as? coil3.BitmapImage)?.bitmap ?: return Crop.None
    if (b.width <= 0 || b.height <= 0) return Crop.None
    val w = minOf(b.width, 480); val h = maxOf(1, (b.height.toLong() * w / b.width).toInt())
    return bordersOf(w, h) { x, y -> b.getColor((x.toLong() * b.width / w).toInt(), (y.toLong() * b.height / h).toInt()) }
}
