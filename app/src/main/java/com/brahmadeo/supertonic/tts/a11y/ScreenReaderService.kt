package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import com.brahmadeo.supertonic.tts.R

/**
 * Select-to-speak style reader, started from the "Read screen" Quick Settings tile: pick text on
 * screen, read it with the app's TTS. A pause/stop bubble is shown only while a read runs.
 */
class ScreenReaderService : AccessibilityService(), ReaderOverlay.Callbacks {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private var speaker: ScreenSpeaker? = null
    private var overlay: ReaderOverlay? = null

    /** One of our reads is running (playing or paused). */
    val isReading: Boolean get() = speaker?.isActive == true

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (overlay != null) return
        val sp = ScreenSpeaker(this)
        val ov = ReaderOverlay(this, this)
        sp.onStateChanged = { playing, active ->
            ov.setPlaybackState(playing, active)
            ReadScreenTileService.refresh(this)
        }
        speaker = sp
        overlay = ov
        instance = this
        ReadScreenTileService.refresh(this)
        publishShortcut()
        // The tile turned us on just now: go straight to the selection.
        val requested = startRequestedAt
        startRequestedAt = 0L
        if (requested != 0L && SystemClock.elapsedRealtime() - requested < START_REQUEST_TTL_MS) {
            handler.postDelayed({ startSelection() }, SHADE_DELAY_MS)
        }
    }

    /** "Read screen" in the app icon's long-press menu, also usable by launchers and KeyMapper. */
    private fun publishShortcut() {
        if (Build.VERSION.SDK_INT < 25) return
        try {
            val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
            val shortcut = android.content.pm.ShortcutInfo.Builder(this, "read_screen")
                .setShortLabel(getString(R.string.screen_reader_tile_label))
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_shortcut_read_screen))
                .setIntent(Intent(this, ReadScreenActivity::class.java).setAction(Intent.ACTION_VIEW))
                .build()
            // pushDynamicShortcut is not rate-limited for background callers like us.
            if (Build.VERSION.SDK_INT >= 30) sm.pushDynamicShortcut(shortcut)
            else sm.addDynamicShortcuts(listOf(shortcut))
        } catch (e: Exception) {
            Log.w(TAG, "publish shortcut failed", e)
        }
    }

    /** Quick Settings tile tap: stop a running read, cancel a selection, or start a new one. */
    fun onTileClick() {
        val ov = overlay ?: return
        when {
            ov.isSelecting -> ov.hideSelection()
            isReading -> speaker?.stop()
            else -> {
                dismissShade()
                handler.postDelayed({ startSelection() }, SHADE_DELAY_MS)
            }
        }
    }

    private fun dismissShade() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                @Suppress("DEPRECATION")
                sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
            }
        } catch (e: Exception) {
            Log.w(TAG, "dismiss shade failed", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* no-op */ }

    override fun onInterrupt() {
        speaker?.stop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onConfigurationChanged()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        if (instance === this) instance = null
        overlay?.removeAll()
        overlay = null
        speaker?.onStateChanged = null
        speaker?.release()
        speaker = null
        ReadScreenTileService.refresh(this)
    }

    // ----- ReaderOverlay.Callbacks

    override fun onBubbleTap() { startSelection() }

    override fun onBubbleLongPress() { readWholeScreen() }

    override fun onTogglePause() { speaker?.togglePause() }

    override fun onStop() { speaker?.stop() }

    override fun onTap(x: Int, y: Int) {
        readAfterHide { ScreenTextLayout.fromPoint(it, x, y) }
    }

    override fun onArea(box: Box) {
        readAfterHide { ScreenTextLayout.inArea(it, box) }
    }

    override fun onWholeScreen() { readWholeScreen() }

    // ----- actions

    /** Shows the selection layer once the notification shade / Control Center has closed. */
    private fun startSelection(waitedMs: Long = 0L) {
        val ov = overlay ?: return
        if (ov.isSelecting || isReading) return
        if (waitedMs < SHADE_MAX_WAIT_MS && shadeVisible()) {
            if (waitedMs == 0L) dismissShade()
            handler.postDelayed({ startSelection(waitedMs + SHADE_POLL_MS) }, SHADE_POLL_MS)
            return
        }
        primeTree()
        ov.showSelection()
    }

    /**
     * A system UI window (notification shade, HyperOS Control Center) covers most of the screen.
     * The status and navigation bars are small, so they don't count.
     */
    private fun shadeVisible(): Boolean = try {
        val screenH = resources.displayMetrics.heightPixels
        val r = android.graphics.Rect()
        windows.any { w ->
            if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
            w.getBoundsInScreen(r)
            if (r.height() < screenH / 2) return@any false
            val pkg = w.root?.packageName?.toString().orEmpty()
            pkg.isEmpty() || pkg.contains("systemui", ignoreCase = true)
        }
    } catch (e: Exception) {
        Log.w(TAG, "shade check failed", e)
        false
    }

    private fun readWholeScreen() {
        readAfterHide { it }
    }

    /** Hides the selection layer, waits for it to disappear, then reads the chosen blocks. */
    private fun readAfterHide(select: (List<TextBlock>) -> List<TextBlock>) {
        if (!busy.compareAndSet(false, true)) return
        overlay?.hideSelection()
        handler.postDelayed({
            try {
                executor.execute {
                    val text = collectWithRetry(select)
                    handler.post {
                        busy.set(false)
                        if (speaker != null) speakText(text)
                    }
                }
            } catch (e: Exception) {
                busy.set(false)
            }
        }, HIDE_DELAY_MS)
    }

    /**
     * Chromium browsers (Brave, Chrome) build their web page tree for accessibility only after it
     * is first requested and drop it again after a while, so the first answer can be nearly
     * empty. Ask again a few times when the result looks like that.
     */
    private fun collectWithRetry(select: (List<TextBlock>) -> List<TextBlock>): String {
        var text = ""
        var treeChars = 0
        for (attempt in 0 until COLLECT_ATTEMPTS) {
            if (attempt > 0) {
                try { Thread.sleep(COLLECT_RETRY_MS) } catch (_: InterruptedException) { return text }
            }
            val blocks = try {
                ScreenTextCollector.collect(this)
            } catch (e: Exception) {
                Log.w(TAG, "collect failed", e)
                emptyList()
            }
            treeChars = blocks.sumOf { it.text.length }
            text = try { ScreenTextLayout.join(select(blocks)) } catch (_: Exception) { "" }
            if (text.isNotBlank() && blocks.size >= SPARSE_BLOCKS) break
        }
        var ocrUsed = false
        if (treeChars < SPARSE_TREE_CHARS) {
            // The app draws its text without exposing it (X/Twitter): read the screenshot instead.
            // Same selection (point / area / whole screen) is applied to the OCR lines.
            try { Thread.sleep(OCR_EXTRA_DELAY_MS) } catch (_: InterruptedException) { return text }
            val ocr = ScreenOcr.recognize(this)
            val ocrText = try { ScreenTextLayout.join(select(ocr)) } catch (_: Exception) { "" }
            if (ocrText.isNotBlank()) { text = ocrText; ocrUsed = true }
            Log.i(TAG, "treeChars=$treeChars ocrRan=true ocrBlocks=${ocr.size} ocrUsed=$ocrUsed")
        } else {
            Log.i(TAG, "treeChars=$treeChars ocrRan=false")
        }
        return text
    }

    /** Wakes up the browser's accessibility tree while the user is still choosing what to read. */
    private fun primeTree() {
        try {
            executor.execute {
                try { ScreenTextCollector.collect(this) } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }

    private fun speakText(text: String) {
        if (text.isBlank()) {
            toast(R.string.screen_reader_nothing)
            return
        }
        val sp = speaker ?: return
        if (!sp.speak(text, getString(R.string.history_source_screen_reader))) toast(R.string.screen_reader_no_model)
    }

    private fun toast(res: Int) {
        Toast.makeText(this, getString(res), Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "ScreenReaderService"
        private const val HIDE_DELAY_MS = 150L
        /** Lets the notification shade finish collapsing before the selection layer appears. */
        private const val SHADE_DELAY_MS = 350L
        private const val SHADE_POLL_MS = 100L
        /** Extra wait before a screenshot so the removed selection layer is really gone. */
        private const val OCR_EXTRA_DELAY_MS = 250L
        private const val COLLECT_ATTEMPTS = 3
        private const val COLLECT_RETRY_MS = 400L
        /** Fewer blocks than this on screen usually means a browser tree that isn't built yet. */
        private const val SPARSE_BLOCKS = 4
        /** Total tree text below this (chars) means the app hides its content: OCR is allowed. */
        private const val SPARSE_TREE_CHARS = 240
        /** Never wait longer than this for the shade; show the selection anyway. */
        private const val SHADE_MAX_WAIT_MS = 2_000L
        private const val START_REQUEST_TTL_MS = 10_000L

        /** The running service, if enabled (same process as the tile). Main thread only. */
        @Volatile var instance: ScreenReaderService? = null
            private set

        /** Set by the tile when it turns the service on; the service then starts a selection. */
        @Volatile var startRequestedAt = 0L
    }
}
