package com.brahmadeo.supertonic.tts.utils

import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSpeedTest {

    @Test
    fun testPlaybackSpeedClamping() {
        assertEquals(0.5f, PlaybackSpeedUtils.clampPlaybackSpeed(0.2f), 0.001f)
        assertEquals(0.5f, PlaybackSpeedUtils.clampPlaybackSpeed(PlaybackSpeedUtils.MIN_PLAYBACK_SPEED), 0.001f)
        assertEquals(1.5f, PlaybackSpeedUtils.clampPlaybackSpeed(1.5f), 0.001f)
        assertEquals(3.0f, PlaybackSpeedUtils.clampPlaybackSpeed(4.5f), 0.001f)
    }

    @Test
    fun testSpeedCategoryBoundary() {
        assertFalse(PlaybackSpeedUtils.isHighSpeed(PlaybackSpeedUtils.HIGH_SPEED_THRESHOLD))
        assertTrue(PlaybackSpeedUtils.isHighSpeed(PlaybackSpeedUtils.HIGH_SPEED_THRESHOLD + 0.01f))
    }

    @Test
    fun testSliderStepSize() {
        val range = PlaybackSpeedUtils.SLIDER_MAX_SPEED - PlaybackSpeedUtils.SLIDER_MIN_SPEED
        assertEquals(0.05f, range / (PlaybackSpeedUtils.SLIDER_STEPS + 1), 0.0001f)
    }

    @Test
    fun testDefaultSpeedResetAndPresets() {
        // Assert against production default speed and presets list
        val defaultSpeed = MainViewModel.DEFAULT_SPEED
        val presets = PlaybackSpeedUtils.SPEED_PRESETS

        assertTrue(presets.contains(defaultSpeed))
        assertEquals(1.10f, defaultSpeed, 0.0001f)
    }

    @Test
    fun testPlaybackSpeedClampingWithNaN() {
        // Assert that Float.NaN returns the default finite fallback before coerceIn
        assertEquals(PlaybackSpeedUtils.DEFAULT_PLAYBACK_SPEED, PlaybackSpeedUtils.clampPlaybackSpeed(Float.NaN), 0.001f)
        // Assert that Float.NaN returns an explicit fallback before coerceIn
        assertEquals(1.5f, PlaybackSpeedUtils.clampPlaybackSpeed(Float.NaN, 1.5f), 0.001f)
        assertEquals(1.0f, PlaybackSpeedUtils.clampPlaybackSpeed(Float.NaN, 1.0f), 0.001f)
    }
}
