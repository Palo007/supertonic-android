package com.brahmadeo.supertonic.tts.a11y

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.brahmadeo.supertonic.tts.service.PlaybackListener
import com.brahmadeo.supertonic.tts.service.PlaybackService
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.HistoryManager
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import com.brahmadeo.supertonic.tts.utils.SpeechPlanner
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel

/**
 * Plays screen text through the app's own PlaybackService, with the app's settings:
 * language (plus sk/en detection), voice or voice mix, speed, steps and sentence gap.
 * Unlike the system TTS route, the speed comes from the app's slider only.
 * Main thread only.
 */
class ScreenSpeaker(context: Context) {

    private class Read(val text: String, val lang: String, val stylePath: String, val speed: Float, val steps: Int)

    private val ctx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var service: PlaybackService? = null
    private var bound = false
    /** Waits for the connection to the service. */
    private var pending: Read? = null
    private val unbindLater = Runnable { if (!isActive) unbind() }

    var onStateChanged: ((playing: Boolean, active: Boolean) -> Unit)? = null

    /** A read we started is starting, playing or paused. */
    var isActive = false
        private set
    private var playing = false

    private val listener = object : PlaybackListener {
        override fun onStateChanged(isPlaying: Boolean, hasContent: Boolean, isSynthesizing: Boolean) {
            // A book or the queue started in the app replaces our read; that one is not ours to control.
            update(isPlaying, hasContent && PlaybackService.oneShotActive)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val connected = (binder as PlaybackService.LocalBinder).service
            service = connected
            // Before setListener: that reports the current state at once, and an idle player would end our read.
            pending?.let { play(connected, it) }
            pending = null
            connected.setListener(listener)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            update(isPlaying = false, active = false)
        }
    }

    private fun bind() {
        if (bound) return
        bound = try {
            ctx.bindService(Intent(ctx, PlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.w(TAG, "bindService failed", e)
            false
        }
    }

    private fun unbind() {
        if (!bound) return
        service?.removeListener(listener)
        ctx.unbindService(connection)
        bound = false
        service = null
    }

    private fun update(isPlaying: Boolean, active: Boolean) {
        if (!isActive) return
        isActive = active
        playing = isPlaying && active
        if (!active) unbindSoon() // releases the player
        onStateChanged?.invoke(playing, active)
    }

    private fun unbindSoon() {
        main.removeCallbacks(unbindLater)
        main.postDelayed(unbindLater, IDLE_UNBIND_MS)
    }

    /** [text] with the settings of the app; null when the model for them is not downloaded. */
    private fun readFor(text: String): Read? {
        val prefs = ctx.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)
        val savedLang = prefs.getString("selected_lang", null) ?: MainViewModel.DEFAULT_LANG
        val version = AssetManager.versionFor(ctx, prefs.getString("preferred_model_engine", "default") ?: "default", savedLang)
        if (!AssetManager.isVersionReady(ctx, version)) return null
        val lang = AssetManager.sanitizeLanguageForModel(version, savedLang)
        val mixVoice = prefs.getString("selected_voice_2", null) ?: MainViewModel.DEFAULT_VOICE_2
        return Read(
            text = SpeechPlanner.withEndGuard(text, lang),
            lang = lang,
            stylePath = AssetManager.stylePath(
                ctx, version,
                voice = prefs.getString("selected_voice", null) ?: MainViewModel.DEFAULT_VOICE,
                mixVoice = if (prefs.getBoolean("is_mixing_enabled", false)) mixVoice else null,
                alpha = prefs.getFloat("mix_alpha", 0.5f)
            ),
            speed = PlaybackSpeedUtils.readSaved(prefs, "speed", MainViewModel.DEFAULT_SPEED),
            steps = prefs.getInt("diffusion_steps", MainViewModel.DEFAULT_STEPS)
        )
    }

    /**
     * Returns false when the voice model is not downloaded yet.
     * [historySource] (e.g. "Summary") saves the text to History under that label; null skips History.
     */
    fun speak(text: String, historySource: String? = null): Boolean {
        val read = readFor(text) ?: return false
        if (read.text.isEmpty()) return true
        if (historySource != null) {
            HistoryManager.saveItemAsync(ctx, text.trim(), HistoryManager.currentVoiceLabel(ctx), historySource)
        }
        isActive = true
        main.removeCallbacks(unbindLater)
        val connected = service
        if (connected != null) {
            play(connected, read)
        } else {
            pending = read
            bind()
            if (!bound) stop()
        }
        return true
    }

    private fun play(service: PlaybackService, read: Read) =
        service.speakOnce(read.text, read.lang, read.stylePath, read.speed, read.steps)

    fun togglePause() {
        if (!isActive) return
        if (playing) service?.pause() else service?.play()
    }

    fun stop() {
        pending = null
        if (!isActive) return
        // The service reports the end of the read. Without it, nothing has started yet.
        service?.stop() ?: update(isPlaying = false, active = false)
    }

    fun release() {
        pending = null
        main.removeCallbacks(unbindLater)
        if (isActive) service?.stop()
        isActive = false
        playing = false
        unbind()
        onStateChanged = null
    }

    private companion object {
        const val TAG = "ScreenSpeaker"
        const val IDLE_UNBIND_MS = 60_000L
    }
}
