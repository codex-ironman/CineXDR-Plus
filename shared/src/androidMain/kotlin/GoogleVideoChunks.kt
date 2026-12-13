package com.cinexdr

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * YouTube's file servers (googlevideo.com) refuse one long ask for a whole file with 403: they give it in pieces of a
 * megabyte or so (half that to the VR app's addresses). So such a file is asked for piece by piece, the player reading
 * on as if it were one; every other address is passed through as it is.
 */
@UnstableApi
class GoogleVideoChunks(private val up: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var at = 0L
    private var left = 0L
    private var inPiece = 0L
    private var piece = 0L
    private var open = false
    private var through = false

    override fun addTransferListener(transferListener: TransferListener) = up.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val total = if (uri.host?.endsWith("googlevideo.com") == true) uri.getQueryParameter("clen")?.toLongOrNull() else null
        if (total == null) { through = true; open = true; return up.open(dataSpec) }
        through = false; spec = dataSpec; at = dataSpec.position
        val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) total else minOf(total, at + dataSpec.length)
        left = (end - at).coerceAtLeast(0)
        piece = if (uri.getQueryParameter("c").orEmpty().uppercase().let { it == "ANDROID_VR" || it.startsWith("TVHTML5_SIMPLY") }) 512L * 1024 else 1024L * 1024
        if (left > 0) next()
        return left
    }

    private fun next() {
        val n = minOf(piece, left)
        open = true
        up.open(spec!!.buildUpon().setPosition(at).setLength(n).build())
        inPiece = n
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (through) return up.read(buffer, offset, length)
        if (left == 0L) return C.RESULT_END_OF_INPUT
        repeat(3) {
            if (inPiece == 0L) { if (open) { up.close(); open = false }; next() }
            val got = up.read(buffer, offset, minOf(length.toLong(), inPiece).toInt())
            if (got != C.RESULT_END_OF_INPUT) { at += got; inPiece -= got; left -= got; return got }
            // The server gave less than asked: the next piece starts where it stopped.
            inPiece = 0L
        }
        // Bytes still promised by clen: let Media3 resume loading rather than ending the song or video.
        throw java.io.EOFException("Incomplete media range, $left bytes missing")
    }

    override fun getUri(): Uri? = up.uri ?: spec?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = up.responseHeaders
    override fun close() { if (open) { up.close(); open = false }; spec = null; left = 0; inPiece = 0 }

    class Factory(private val up: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = GoogleVideoChunks(up.createDataSource())
    }
}
