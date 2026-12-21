package com.brahmadeo.supertonic.tts.a11y

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.brahmadeo.supertonic.tts.service.IPlaybackListener
import com.brahmadeo.supertonic.tts.service.IPlaybackService
import com.brahmadeo.supertonic.tts.service.PlaybackService
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.HistoryManager
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import com.brahmadeo.supertonic.tts.utils.SpeechPlanner
import com.brahmadeo.supertonic.tts.utils.TextNormalizer
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import java.io.File

/**
 * Plays screen text through the app's own PlaybackService, with the app's settings:
 * language (plus sk/en detection), voice or voice mix, speed, steps and sentence gap.
 * Unlike the system TTS route, the speed comes from the app's slider only.
 */
class ScreenSpeaker(context: Context) {

    private val ctx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var service: IPlaybackService? = null
    private var bound = false
    private var pendingText: Pair<String, Params>? = null

    /** Called on the main thread. */
    var onStateChanged: ((playing: Boolean, active: Boolean) -> Unit)? = null

    private var playing = false
    private var active = false
    /** One of our reads is running (playing or paused). */
    val isActive: Boolean get() = active
    /** A read we started is running (ignores the app's own book/queue playback). */
    private var session = false
    /** The service has reported activity for our read (the first (false,false) is its own stop-before-start). */
    private var sessionStarted = false
    /** Bumped on every speak(); events queued before it belong to the previous read. */
    @Volatile private var generation = 0
    private val unbindLater = Runnable { if (!session) unbind() }

    private val listener = object : IPlaybackListener.Stub() {
        override fun onStateChanged(isPlaying: Boolean, hasContent: Boolean, isSynthesizing: Boolean) {
            post(isPlaying, hasContent || isSynthesizing || isPlaying)
        }
        override fun onProgress(current: Int, total: Int) {}
        override fun onPlaybackStopped() { post(false, false, ended = true) }
        override fun onExportComplete(success: Boolean, path: String?) {}
        override fun onChapterChanged(newText: String?, chapterHref: String?, pageIndex: Int) {}
        override fun onTransitioningChanged(isTransitioning: Boolean) {}
        override fun onSleepTimerUpdated(secondsRemaining: Int) {}
        override fun onSpeedChanged(speed: Float) {}
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = IPlaybackService.Stub.asInterface(binder)
            service = s
            try { s.setListener(listener) } catch (e: Exception) { Log.w(TAG, "setListener", e) }
            pendingText?.let { (text, p) ->
                pendingText = null
                play(s, text, p)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            post(false, false, ended = true)
        }
    }

    private fun bind() {
        if (bound) return
        bound = try {
            ctx.bindService(Intent(ctx, PlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.w(TAG, "bindService failed", e); false
        }
    }

    private fun unbind() {
        if (!bound) return
        try { service?.removeListener(listener) } catch (_: Exception) {}
        try { ctx.unbindService(connection) } catch (_: Exception) {}
        bound = false
        service = null
    }

    private fun post(isPlaying: Boolean, isActive: Boolean, ended: Boolean = false) {
        val gen = generation
        main.post {
            if (!session || gen != generation) return@post
            if (isActive) {
                sessionStarted = true
            } else if (sessionStarted || ended) {
                // Our read finished or was stopped: release the player (and its model) soon.
                session = false
                sessionStarted = false
                main.removeCallbacks(unbindLater)
                main.postDelayed(unbindLater, IDLE_UNBIND_MS)
            } else {
                return@post
            }
            playing = isPlaying && session
            active = session
            onStateChanged?.invoke(playing, active)
        }
    }

    private data class Params(val lang: String, val stylePath: String, val speed: Float, val steps: Int)

    /** Settings snapshot from the app; null when the model for them is not downloaded. */
    private fun resolveParams(): Params? {
        val prefs = ctx.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)
        val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"
        val rawLang = prefs.getString("selected_lang", MainViewModel.DEFAULT_LANG) ?: MainViewModel.DEFAULT_LANG
        val resolved = AssetManager.resolveModelVersion(preferredEngine, rawLang)
        val lang = AssetManager.sanitizeLanguageForModel(resolved, rawLang)
        // Same rule as the system TTS service: sk/en detection needs a model that speaks both.
        val auto = TextNormalizer.isAutoLangEnabled(ctx)
        val version = if (auto && SpeechPlanner.isAutoCapable(lang) &&
            !AssetManager.isLanguageSupported(resolved, if (lang == "en") "sk" else "en") &&
            AssetManager.isVersionReady(ctx, "v3")
        ) "v3" else resolved
        if (!AssetManager.isVersionReady(ctx, version)) return null

        val styleDir = File(ctx.filesDir, "$version/voice_styles")
        fun styleFile(name: String?, fallback: String): File {
            val f = File(styleDir, File(name ?: fallback).name)
            return if (f.exists()) f else File(styleDir, fallback)
        }
        var stylePath = styleFile(prefs.getString("selected_voice", MainViewModel.DEFAULT_VOICE), MainViewModel.DEFAULT_VOICE).absolutePath
        if (prefs.getBoolean("is_mixing_enabled", false)) {
            val second = styleFile(prefs.getString("selected_voice_2", MainViewModel.DEFAULT_VOICE_2), MainViewModel.DEFAULT_VOICE_2)
            if (File(stylePath).exists() && second.exists()) {
                stylePath = "$stylePath;${second.absolutePath};${prefs.getFloat("mix_alpha", 0.5f)}"
            }
        }
        val rawSpeed = prefs.getFloat("speed", MainViewModel.DEFAULT_SPEED)
        val speed = PlaybackSpeedUtils.clampPlaybackSpeed(if (rawSpeed.isNaN()) MainViewModel.DEFAULT_SPEED else rawSpeed)
        val steps = prefs.getInt("diffusion_steps", MainViewModel.DEFAULT_STEPS)
        return Params(lang, stylePath, speed, steps)
    }

    /**
     * Returns false when the voice model is not downloaded yet.
     * [historySource] (e.g. "Summary") saves the text to History under that label; null skips History.
     */
    fun speak(text: String, historySource: String? = null): Boolean {
        val p = resolveParams() ?: return false
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (historySource != null) {
            HistoryManager.saveItemAsync(ctx, trimmed, HistoryManager.currentVoiceLabel(ctx), historySource)
        }
        // Same end guard as shared text: keeps the model from cutting the last word short.
        val body = if (p.lang.startsWith("ko") || trimmed.endsWith(" .")) trimmed else "$trimmed ."
        generation++
        session = true
        sessionStarted = false
        main.removeCallbacks(unbindLater)
        val s = service
        if (s == null) {
            pendingText = body to p
            bind()
        } else {
            play(s, body, p)
        }
        return true
    }

    private fun play(s: IPlaybackService, text: String, p: Params) {
        try {
            s.speakOnce(text, p.lang, p.stylePath, p.speed, p.steps)
        } catch (e: Exception) {
            Log.e(TAG, "synthesizeAndPlay failed", e)
        }
    }

    fun togglePause() {
        if (!session) return
        val s = service ?: return
        try { if (playing) s.pause() else s.play() } catch (e: Exception) { Log.w(TAG, "togglePause", e) }
    }

    fun stop() {
        pendingText = null
        if (!session) return
        if (!sessionStarted) {
            // Nothing reached the player yet (or it never reported back): end the read here.
            generation++
            session = false
            playing = false
            active = false
            onStateChanged?.invoke(false, false)
            main.removeCallbacks(unbindLater)
            main.postDelayed(unbindLater, IDLE_UNBIND_MS)
        }
        try { service?.stop() } catch (e: Exception) { Log.w(TAG, "stop", e) }
    }

    fun release() {
        pendingText = null
        main.removeCallbacks(unbindLater)
        if (session) {
            try { service?.stop() } catch (_: Exception) {}
            session = false
        }
        unbind()
        onStateChanged = null
    }

    companion object {
        private const val TAG = "ScreenSpeaker"
        private const val IDLE_UNBIND_MS = 60_000L
    }
}
