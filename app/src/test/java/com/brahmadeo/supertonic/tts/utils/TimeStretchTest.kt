package com.brahmadeo.supertonic.tts.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TimeStretchTest {
    private val sr = 44100

    private fun tone(hz: Double, seconds: Double) =
        FloatArray((sr * seconds).toInt()) { i -> (0.5 * sin(2 * PI * hz * i / sr)).toFloat() }

    private fun zeroCrossHz(x: FloatArray): Double {
        var c = 0
        val from = x.size / 4; val to = x.size * 3 / 4
        for (i in from + 1 until to) if ((x[i - 1] < 0f) != (x[i] < 0f)) c++
        return c / 2.0 / ((to - from).toDouble() / sr)
    }

    @Test
    fun fasterKeepsPitchAndShortensByRate() {
        val x = tone(220.0, 2.0)
        for (rate in listOf(1.5f, 2.0f, 2.65f)) {
            val y = TimeStretch.stretch(x, rate)
            assertEquals("length at $rate", x.size / rate.toDouble(), y.size.toDouble(), x.size * 0.03)
            assertEquals("pitch at $rate", 220.0, zeroCrossHz(y), 6.0)
        }
    }

    @Test
    fun slowerKeepsPitch() {
        val x = tone(300.0, 1.0)
        val y = TimeStretch.stretch(x, 0.75f)
        assertEquals(x.size / 0.75, y.size.toDouble(), x.size * 0.04)
        assertEquals(300.0, zeroCrossHz(y), 8.0)
    }

    @Test
    fun unityAndTinyInputAreUntouched() {
        val x = tone(200.0, 0.5)
        assertTrue(TimeStretch.stretch(x, 1.0f) === x)
        val tiny = FloatArray(100)
        assertTrue(TimeStretch.stretch(tiny, 2f) === tiny)
    }

    @Test
    fun pcmRoundTripLength() {
        val x = tone(250.0, 1.0)
        val pcm = ByteArray(x.size * 2)
        for (i in x.indices) { val v = (x[i] * 32767).toInt(); pcm[2 * i] = v.toByte(); pcm[2 * i + 1] = (v shr 8).toByte() }
        val out = TimeStretch.stretchPcm16(pcm, 2f)
        assertEquals(pcm.size / 2.0, out.size.toDouble(), pcm.size * 0.03)
    }
}
