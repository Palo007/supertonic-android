package com.brahmadeo.supertonic.tts.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityButtonController
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import com.brahmadeo.supertonic.tts.R

/** Select-to-speak style reader: floating bubble, pick text on screen, read with the app's TTS. */
class ScreenReaderService : AccessibilityService(), ReaderOverlay.Callbacks {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private var speaker: ScreenSpeaker? = null
    private var overlay: ReaderOverlay? = null
    private var buttonCallback: AccessibilityButtonController.AccessibilityButtonCallback? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (overlay != null) return
        val sp = ScreenSpeaker(this)
        val ov = ReaderOverlay(this, this)
        sp.onStateChanged = { playing, active -> ov.setPlaybackState(playing, active) }
        speaker = sp
        overlay = ov
        ov.showBubble()

        if (Build.VERSION.SDK_INT >= 26) {
            try {
                val cb = object : AccessibilityButtonController.AccessibilityButtonCallback() {
                    override fun onClicked(controller: AccessibilityButtonController) {
                        onBubbleTap()
                    }
                }
                accessibilityButtonController.registerAccessibilityButtonCallback(cb)
                buttonCallback = cb
            } catch (e: Exception) {
                Log.w(TAG, "accessibility button registration failed", e)
            }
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
        if (Build.VERSION.SDK_INT >= 26) {
            buttonCallback?.let {
                try { accessibilityButtonController.unregisterAccessibilityButtonCallback(it) } catch (_: Exception) {}
            }
        }
        buttonCallback = null
        overlay?.removeAll()
        overlay = null
        speaker?.onStateChanged = null
        speaker?.release()
        speaker = null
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

    private fun startSelection() {
        overlay?.showSelection()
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
                    val text = try {
                        ScreenTextLayout.join(select(ScreenTextCollector.collect(this)))
                    } catch (e: Exception) {
                        Log.w(TAG, "collect failed", e)
                        ""
                    }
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

    private fun speakText(text: String) {
        if (text.isBlank()) {
            toast(R.string.screen_reader_nothing)
            return
        }
        val sp = speaker ?: return
        if (!sp.speak(text)) toast(R.string.screen_reader_no_model)
    }

    private fun toast(res: Int) {
        Toast.makeText(this, getString(res), Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TAG = "ScreenReaderService"
        const val HIDE_DELAY_MS = 150L
    }
}
