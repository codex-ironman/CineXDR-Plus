package com.cinexdr

import kotlin.test.*

class QrTest {
    /** Read back by another's reader, at every size. */
    @Test fun read() {
        for (n in listOf(1, 14, 15, 26, 42, 60, 80, 84, 100, 122, 150, 152, 180, 200, 210)) {
            val text = ("https://t.me/csasian/" + "Ab9-".repeat(60)).take(n)
            val m = qr(text); val cell = 4; val quiet = 4; val w = (m.size + quiet * 2) * cell
            val px = IntArray(w * w) { i -> val x = i % w / cell - quiet; val y = i / w / cell - quiet; if (x in m.indices && y in m.indices && m[y][x]) 0xFF000000.toInt() else -1 }
            val got = com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(w, w, px))))
            assertEquals(text, got.text)
        }
    }
}
