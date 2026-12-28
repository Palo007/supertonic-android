package com.brahmadeo.supertonic.tts.a11y

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings

/**
 * Invisible "Read screen" trigger for places that cannot host a Quick Settings tile: app shortcut
 * (long-press the app icon), third-party shades, KeyMapper, launchers. Same behaviour as the tile.
 * Also "Read to end" and "Summarize to end" in the menu of selected text.
 */
class ReadScreenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svc = ScreenReaderService.instance
        val summarize = intent?.component?.className?.endsWith("SummarizeToEndAlias") == true
        // "Read to end" in the text selection menu. Any app can start this, so the extra may be unreadable.
        val selected = if (intent?.action != Intent.ACTION_PROCESS_TEXT) null else {
            runCatching { intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        when {
            svc != null -> if (selected != null) svc.readToEnd(selected, summarize) else svc.onTileClick()
            A11yEnabler.enable(this) -> {
                ScreenReaderService.requestedSelection = selected
                ScreenReaderService.requestedSummary = summarize
                ScreenReaderService.startRequestedAt = SystemClock.elapsedRealtime()
            }
            else -> try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) { }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
