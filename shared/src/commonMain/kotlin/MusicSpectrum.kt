package com.cinexdr

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.TimeSource

/**
 * The live frequency spectrum of the music that plays, for Now Playing's hologram (after CineXDR's, Mkvplex X).
 *
 * Where the player can hand over the sound it decodes (Android's, through a tee in its audio sink: no microphone and no
 * permission), it is fed here as mono samples. A 1024-point FFT gives [BANDS] log-spaced levels (0..1), a bass and an
 * overall level. Elsewhere nothing feeds it, and the hologram moves by itself, gently.
 */
object AudioSpectrum {
    const val BANDS = 48
    private const val N = 1024
    private const val HOP = 512

    private val clock = TimeSource.Monotonic.markNow()
    fun nowNs(): Long = clock.elapsedNow().inWholeNanoseconds

    /** Latest band levels, 0..1: replaced whole, never changed in place. */
    @Volatile var bands: FloatArray = FloatArray(BANDS); private set
    @Volatile var bass = 0f; private set
    @Volatile var level = 0f; private set
    /** When the last sound was heard ([nowNs]); the hologram falls quiet a moment after. */
    @Volatile var updatedAt = -1_000_000_000_000L; private set

    /** Something here feeds it real sound. */
    val hears get() = nowNs() - updatedAt < 400_000_000L

    private val ring = FloatArray(N)
    private var filled = 0
    private var sinceLast = 0
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2.0 * PI * it / (N - 1))).toFloat() }
    private var peak = 0.05f
    private var edges = bandEdges(44100)

    /** The stream changed (a new song, a seek): its rate, and nothing old kept. */
    fun reset(sampleRate: Int) {
        filled = 0; sinceLast = 0
        edges = bandEdges(sampleRate.coerceAtLeast(8000))
    }

    /** [count] mono samples (-1..1). Called on the player's audio thread. */
    fun feed(samples: FloatArray, count: Int) {
        for (i in 0 until count) {
            ring[filled % N] = samples[i]
            filled++; sinceLast++
            if (filled >= N && sinceLast >= HOP) { sinceLast = 0; analyse() }
        }
    }

    private fun bandEdges(rate: Int): IntArray {
        val lo = 40.0
        val hi = min(16000.0, rate / 2.0 - 1)
        val binHz = rate.toDouble() / N
        return IntArray(BANDS + 1) { i -> (lo * (hi / lo).pow(i.toDouble() / BANDS) / binHz).toInt().coerceIn(1, N / 2 - 1) }
    }

    private fun analyse() {
        val start = filled % N
        for (i in 0 until N) { re[i] = ring[(start + i) % N] * window[i]; im[i] = 0f }
        fft(re, im)
        val out = FloatArray(BANDS)
        var top = 0f
        for (band in 0 until BANDS) {
            val a = edges[band]; val z = max(a + 1, edges[band + 1])
            var m = 0f
            for (k in a until z) m = max(m, sqrt(re[k] * re[k] + im[k] * im[k]))
            // The highs lifted a little: music has much less in them.
            out[band] = m * (1f + band / BANDS.toFloat() * 1.6f)
            top = max(top, out[band])
        }
        // A slow gain of its own, so a quiet song fills the picture as a loud one does.
        peak = if (top > peak) top else peak * 0.995f + top * 0.005f
        peak = max(peak, 0.5f)
        var sum = 0f
        for (i in 0 until BANDS) {
            val db = 20f * log10(out[i] / peak + 1e-4f)
            out[i] = ((db + 42f) / 42f).coerceIn(0f, 1f)
            sum += out[i]
        }
        bands = out
        bass = (out[0] + out[1] + out[2] + out[3] + out[4] + out[5]) / 6f
        level = sum / BANDS
        updatedAt = nowNs()
    }

    /** In place, iterative radix-2. */
    private fun fft(x: FloatArray, y: FloatArray) {
        val n = x.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = x[i]; x[i] = x[j]; x[j] = t; t = y[i]; y[i] = y[j]; y[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val h = i + k + len / 2
                    val ur = x[i + k]; val ui = y[i + k]
                    val vr = x[h] * cr - y[h] * ci; val vi = x[h] * ci + y[h] * cr
                    x[i + k] = ur + vr; y[i + k] = ui + vi
                    x[h] = ur - vr; y[h] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
