package com.brahmadeo.supertonic.tts.a11y

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings

/**
 * Invisible "Read screen" trigger for places that cannot host a Quick Settings tile: app shortcut
 * (long-press the app icon), third-party shades, KeyMapper, launchers. Same behaviour as the tile.
 */
class ReadScreenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svc = ScreenReaderService.instance
        when {
            svc != null -> svc.onTileClick()
            A11yEnabler.enable(this) ->
                ScreenReaderService.startRequestedAt = SystemClock.elapsedRealtime()
            else -> try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) { }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
