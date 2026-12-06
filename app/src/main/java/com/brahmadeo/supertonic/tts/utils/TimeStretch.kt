package com.brahmadeo.supertonic.tts.utils

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * WSOLA time-stretch at a constant rate: faster or slower speech with the pitch unchanged.
 * Port of supertonic-reader's stretch.py (the same technique as ffmpeg's atempo): overlapping
 * Hann frames, each slid by up to [SEARCH] samples to where it best continues the previous one
 * (normalised cross-correlation), then overlap-added. Pacing follows an exact "ideal" read
 * cursor so search nudges never accumulate into a wrong length.
 *
 * Used where nothing downstream can speed audio up (the system TTS service hands raw PCM to
 * the framework): the model is asked for a safe speed and the rest is done here.
 */
object TimeStretch {
    private const val FRAME = 1024
    private const val HOP_SYN = FRAME / 2
    private const val SEARCH = 192

    private val WINDOW = FloatArray(FRAME) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / (FRAME - 1))).toFloat() }

    /** 16-bit little-endian mono PCM in, same format out. rate > 1 is faster. */
    fun stretchPcm16(pcm: ByteArray, rate: Float): ByteArray {
        if (rate in 0.99f..1.01f || pcm.size < 4) return pcm
        val n = pcm.size / 2
        val x = FloatArray(n)
        for (i in 0 until n) {
            val s = (pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)
            x[i] = s.toShort() / 32768f
        }
        val y = stretch(x, rate)
        val out = ByteArray(y.size * 2)
        for (i in y.indices) {
            val v = (y[i] * 32767f).roundToInt().coerceIn(-32768, 32767)
            out[2 * i] = (v and 0xFF).toByte()
            out[2 * i + 1] = (v shr 8).toByte()
        }
        return out
    }

    fun stretch(input: FloatArray, rate: Float): FloatArray {
        if (rate in 0.99f..1.01f || input.size < FRAME) return input
        val nIn = input.size
        // Zero padding lets the loop reach the true end; the output is cut back afterwards,
        // so the soft end of the last word is kept (the reader measured it going missing).
        val x = input.copyOf(nIn + FRAME + SEARCH + HOP_SYN * 4)
        var out = FloatArray((nIn / rate).toInt() + 2 * FRAME)
        var norm = FloatArray(out.size)

        val sumsq = DoubleArray(x.size + 1)
        for (i in x.indices) sumsq[i + 1] = sumsq[i] + x[i].toDouble() * x[i]

        var ana = 0
        var ideal = 0.0
        var syn = 0
        var cut = -1
        while (ana + FRAME + SEARCH < x.size) {
            if (ideal >= nIn && cut < 0) { cut = syn; break }
            if (syn + FRAME > out.size) {
                out = out.copyOf(max(syn + FRAME, out.size * 2))
                norm = norm.copyOf(out.size)
            }
            for (k in 0 until FRAME) {
                out[syn + k] += x[ana + k] * WINDOW[k]
                norm[syn + k] += WINDOW[k]
            }
            syn += HOP_SYN
            ideal += HOP_SYN * rate.toDouble()

            val wantStart = ana + HOP_SYN
            val target = ideal.roundToInt()
            val lo = max(0, target - SEARCH)
            val hi = min(x.size - FRAME, target + SEARCH)
            if (hi <= lo || wantStart + FRAME > x.size) { ana = target; continue }
            var best = lo
            var bestScore = Double.NEGATIVE_INFINITY
            for (c in lo..hi) {
                var dot = 0.0
                for (k in 0 until FRAME step 2) dot += x[c + k] * x[wantStart + k] // every 2nd sample: half the cost, same pick in practice
                val energy = sqrt(max(sumsq[c + FRAME] - sumsq[c], 0.0)) + 1e-9
                val score = dot / energy
                if (score > bestScore) { bestScore = score; best = c }
            }
            ana = best
        }
        val end = if (cut >= 0) cut else syn
        val y = FloatArray(min(end, out.size))
        for (i in y.indices) y[i] = if (norm[i] > 1e-6f) out[i] / norm[i] else 0f
        return y
    }
}
