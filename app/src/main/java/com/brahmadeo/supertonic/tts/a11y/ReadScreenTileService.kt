package com.brahmadeo.supertonic.tts.a11y

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.brahmadeo.supertonic.tts.R

/**
 * "Read screen" Quick Settings tile. Tap: collapse the shade and pick text to read; tap again
 * while reading to stop. Turns the accessibility service on by itself when it may
 * (see [A11yEnabler]), otherwise opens Accessibility settings.
 */
class ReadScreenTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { handleClick() } else handleClick()
    }

    private fun handleClick() {
        val svc = ScreenReaderService.instance
        when {
            svc != null -> svc.onTileClick()
            A11yEnabler.enable(this) -> {
                // The service connects in a moment and starts the selection itself.
                ScreenReaderService.startRequestedAt = SystemClock.elapsedRealtime()
                collapseShade()
            }
            else -> openAccessibilitySettings()
        }
        updateTile()
    }

    /** Before API 31 a broadcast closes the shade; later the service dismisses it itself. */
    private fun collapseShade() {
        if (Build.VERSION.SDK_INT < 31) {
            try {
                @Suppress("DEPRECATION")
                sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
            } catch (_: Exception) { }
        }
        // On 31+ the freshly connected service dismisses the shade before showing the selection.
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "open settings failed", e)
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val svc = ScreenReaderService.instance
        val reading = svc?.isReading == true
        tile.state = if (reading) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.screen_reader_tile_label)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                reading -> getString(R.string.screen_reader_tile_reading)
                svc == null && !A11yEnabler.canEnable(this) -> getString(R.string.screen_reader_tile_off)
                else -> null
            }
        }
        tile.updateTile()
    }

    companion object {
        private const val TAG = "ReadScreenTile"

        /** Asks the system to rebind the tile so it redraws its state (no-op if not added). */
        fun refresh(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, ReadScreenTileService::class.java))
            } catch (_: Exception) { }
        }
    }
}
