package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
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
import com.brahmadeo.supertonic.tts.summary.GeminiSummarizer
import com.brahmadeo.supertonic.tts.summary.SourceKind
import com.brahmadeo.supertonic.tts.summary.SourceText
import com.brahmadeo.supertonic.tts.summary.SummaryPrefs
import com.brahmadeo.supertonic.tts.summary.asSummaryException
import com.brahmadeo.supertonic.tts.summary.failureMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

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
    private val longReader = LongTextReader(this)
    /** [longReader] is collecting a text. Main thread only. */
    private var readingLong = false
    private val scope = MainScope()
    /** Gemini is summarizing a collected text. Main thread only. */
    private var summaryJob: Job? = null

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
        publishShortcut(this)
        // The tile turned us on just now: go straight to the selection.
        val requested = startRequestedAt
        val selected = requestedSelection
        startRequestedAt = 0L
        requestedSelection = null
        val summarize = requestedSummary
        requestedSummary = false
        if (requested != 0L && SystemClock.elapsedRealtime() - requested < START_REQUEST_TTL_MS) {
            if (selected != null) readToEnd(selected, summarize)
            else handler.postDelayed({ startSelection() }, SHADE_DELAY_MS)
        }
    }

    /** Quick Settings tile tap: stop a running read, cancel a selection, or start a new one. */
    fun onTileClick() {
        val ov = overlay ?: return
        when {
            ov.isSelecting -> ov.hideSelection()
            readingLong -> longReader.cancel()
            summaryJob?.isActive == true -> summaryJob?.cancel()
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
        longReader.cancel()
        scope.cancel()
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

    override fun onTogglePause() { speaker?.togglePause() }

    override fun onStop() { speaker?.stop() }

    override fun onTap(x: Int, y: Int) {
        val toScreenEnd = { blocks: List<TextBlock> -> ScreenTextLayout.fromPoint(blocks, x, y) }
        val amount = overlay?.amount
        if (amount == null || amount == ReaderOverlay.Amount.SCREEN) {
            readAfterHide(toScreenEnd)
        } else {
            val section = amount == ReaderOverlay.Amount.SECTION
            readLong(HIDE_DELAY_MS, LongTextReader.Start.Tap(x, y), overlay?.summary == true, section) { collectWithRetry(toScreenEnd) }
        }
    }

    /** The text menu: from the start of the selection to the end of its text, read as it is or summarized. */
    fun readToEnd(selected: String, summarize: Boolean) {
        // The menu's activity has to close first, so that the app with the text is on top again.
        readLong(MENU_DELAY_MS, LongTextReader.Start.Selection(selected), summarize) { selected }
    }

    private fun readLong(delayMs: Long, start: LongTextReader.Start, summarize: Boolean, section: Boolean = false, fallback: () -> String) {
        if (busy.get()) return
        longReader.reset()
        readingLong = true
        readAfterHide(delayMs, summarize) {
            val text = if (longReader.isCancelled) null else longReader.read(start, section)
            if (longReader.isCancelled) null else text ?: fallback()
        }
    }

    override fun onArea(box: Box) {
        readAfterHide { ScreenTextLayout.inArea(it, box) }
    }

    override fun onWholeScreen() = readAfterHide { it }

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

    private fun readAfterHide(select: (List<TextBlock>) -> List<TextBlock>) =
        readAfterHide(HIDE_DELAY_MS, overlay?.summary == true) { collectWithRetry(select) }

    /** Hides the selection layer, waits for it to disappear, then reads the collected text or its summary; null reads nothing. */
    private fun readAfterHide(delayMs: Long, summarize: Boolean, collect: () -> String?) {
        if (!busy.compareAndSet(false, true)) return
        summaryJob?.cancel()
        overlay?.hideSelection()
        handler.postDelayed({
            try {
                executor.execute {
                    val text = try { collect() } catch (e: Exception) {
                        Log.w(TAG, "collect failed", e)
                        ""
                    }
                    handler.post {
                        busy.set(false)
                        readingLong = false
                        if (speaker != null && text != null) {
                            if (summarize && text.isNotBlank()) speakSummary(text) else speakText(text)
                        }
                    }
                }
            } catch (e: Exception) {
                busy.set(false)
                readingLong = false
            }
        }, delayMs)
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
            val blocks = ScreenTextCollector.collect(this)
            treeChars = blocks.sumOf { it.text.length }
            text = ScreenTextLayout.join(select(blocks))
            if (text.isNotBlank() && blocks.size >= SPARSE_BLOCKS) break
        }
        if (treeChars >= SPARSE_TREE_CHARS) {
            Log.i(TAG, "treeChars=$treeChars ocrRan=false")
            return text
        }
        // The app draws its text without exposing it (X/Twitter): read the screenshot instead.
        // Same selection (point / area / whole screen) is applied to the OCR lines.
        try { Thread.sleep(OCR_EXTRA_DELAY_MS) } catch (_: InterruptedException) { return text }
        val ocr = ScreenOcr.recognize(this)
        Log.i(TAG, "treeChars=$treeChars ocrRan=true ocrBlocks=${ocr.size}")
        return ScreenTextLayout.join(select(ocr)).ifBlank { text }
    }

    /** Wakes up the browser's accessibility tree while the user is still choosing what to read. */
    private fun primeTree() {
        try {
            executor.execute { ScreenTextCollector.collect(this) }
        } catch (_: Exception) { }
    }

    private fun speakSummary(text: String) {
        if (text.length < MIN_SUMMARY_CHARS) {
            toast(R.string.screen_reader_too_short)
            speakText(text)
            return
        }
        toast(R.string.summary_summarizing)
        summaryJob = scope.launch {
            try {
                val source = SourceText(text, SourceKind.PLAIN)
                val summary = GeminiSummarizer.summarize(this@ScreenReaderService, source, SummaryPrefs.defaultStyle(this@ScreenReaderService))
                speakText(summary, R.string.history_source_summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "summary failed", e)
                val message = failureMessage(this@ScreenReaderService, e.asSummaryException())
                Toast.makeText(this@ScreenReaderService, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun speakText(text: String, source: Int = R.string.history_source_screen_reader) {
        if (text.isBlank()) {
            toast(R.string.screen_reader_nothing)
            return
        }
        val sp = speaker ?: return
        if (!sp.speak(text, getString(source))) toast(R.string.screen_reader_no_model)
    }

    private fun toast(res: Int) {
        Toast.makeText(this, getString(res), Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "ScreenReaderService"
        private const val HIDE_DELAY_MS = 150L
        /** One or two sentences: there is nothing to leave out. */
        private const val MIN_SUMMARY_CHARS = 150
        private const val MENU_DELAY_MS = 600L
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

        /** Set together with [startRequestedAt]: read from this selected text instead. */
        @Volatile var requestedSelection: String? = null

        /** Set together with [requestedSelection]: read only a summary. */
        @Volatile var requestedSummary = false

        /**
         * "Read screen" in the app icon's long-press menu, also usable by launchers and KeyMapper.
         * Its job is to turn the service on, so MainActivity publishes it too.
         */
        fun publishShortcut(context: Context) {
            if (Build.VERSION.SDK_INT < 25) return
            try {
                val sm = context.getSystemService(ShortcutManager::class.java) ?: return
                val shortcut = ShortcutInfo.Builder(context, "read_screen")
                    .setShortLabel(context.getString(R.string.screen_reader_tile_label))
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_read_screen))
                    .setIntent(Intent(context, ReadScreenActivity::class.java).setAction(Intent.ACTION_VIEW))
                    .build()
                // pushDynamicShortcut is not rate-limited for background callers like the service.
                if (Build.VERSION.SDK_INT >= 30) sm.pushDynamicShortcut(shortcut)
                else sm.addDynamicShortcuts(listOf(shortcut))
            } catch (e: Exception) {
                Log.w(TAG, "publish shortcut failed", e)
            }
        }
    }
}
