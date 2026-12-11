package com.cinexdr

import androidx.compose.ui.graphics.ImageBitmap

/** A player that can show other moments of what plays, for the line of time: the mouse over it, or a finger along it. */
interface Previews {
    /** The last one made; null until there is one. */
    val previewPicture: ImageBitmap?
    /** Where [previewPicture] is from; -1 for none. */
    val previewMs: Long
    /** [previewPicture] is of the moment wanted, not only the nearest one made so far. */
    val previewExact: Boolean
    /** The moment wanted now: the nearest whole picture to it is shown, as quickly as it can be had. */
    fun preview(ms: Long)
}

/** This device's player makes them. */
expect val previewsHere: Boolean
