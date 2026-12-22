package com.brahmadeo.supertonic.tts

import android.os.SystemClock
import android.util.Log

/** The one native engine of the process. Loading a model and synthesizing hold this object's monitor, nothing else does. */
object SupertonicTTS {
    const val MIN_SPEED = 0.5f
    /**
     * Maximum speed supported directly by the neural duration predictor (1.4x).
     * Speeds exceeding this limit are clamped to prevent duration degradation.
     */
    const val MAX_NEURAL_SPEED = 1.4f

    /** Logcat tag for timing logs (TTFA, per-item RTF, init). */
    const val PERF_TAG = "SupertonicPerf"

    /** Only used under the monitor. */
    private var nativePtr = 0L

    /** Set after a model is loaded and cleared before it is closed, so this alone tells which model is ready. */
    @Volatile private var currentModelPath: String? = null

    /** Kept while the model changes, so the playback consumer never blocks on the synthesis monitor. */
    @Volatile private var sampleRate = 44100

    /** Keeps [currentToken] and the native flag in step when a stop and the start of an item race. */
    private val cancelLock = Any()
    private var currentToken: CancelToken? = null

    init {
        try {
            System.loadLibrary("onnxruntime")
            System.loadLibrary("supertonic_tts")
        } catch (e: UnsatisfiedLinkError) {
            Log.e("SupertonicTTS", "Failed to load native library: ${e.message}")
        }
    }

    private external fun init(modelPath: String): Long
    private external fun synthesize(ptr: Long, text: String, lang: String, stylePath: String, speed: Float, steps: Int, gain: Float, sibilanceMode: Int): ByteArray?
    private external fun getSampleRate(ptr: Long): Int
    private external fun close(ptr: Long)
    private external fun nativeChunkText(text: String, lang: String): String?
    private external fun nativeChunkTextMax(text: String, lang: String, maxLen: Int): String?
    private external fun nativeSetCancelled(cancelled: Boolean)

    /** One per reading, request or export. [cancel] is thread safe, never waits for synthesis and cannot be undone: make a new token. */
    class CancelToken {
        @Volatile var isCancelled = false
            private set

        fun cancel() {
            synchronized(cancelLock) {
                isCancelled = true
                // Also stops the item that is running now, between two denoise steps.
                if (currentToken === this) nativeSetCancelled(true)
            }
        }
    }

    /** Lock-free, so it is safe on the main thread. */
    fun isInitialized(modelPath: String): Boolean = currentModelPath == modelPath

    /** No-op when that model is loaded. [libPath] is not needed: the init block has loaded ONNX Runtime by name. */
    @Synchronized
    fun initialize(modelPath: String, @Suppress("UNUSED_PARAMETER") libPath: String = ""): Boolean {
        if (isInitialized(modelPath)) return true

        unload() // first, because two models at once would need twice the memory

        val start = SystemClock.elapsedRealtime()
        nativePtr = init(modelPath)
        val success = nativePtr != 0L
        if (success) {
            sampleRate = getSampleRate(nativePtr)
            currentModelPath = modelPath
        } else {
            Log.e("SupertonicTTS", "Engine initialization FAILED: $modelPath")
        }
        val end = SystemClock.elapsedRealtime()
        Log.i(PERF_TAG, "init_end ms=${end - start} ok=$success t=$end")
        return success
    }

    /** The next reading loads its model again, for example because the files have changed. */
    @Synchronized
    fun unload() {
        currentModelPath = null
        if (nativePtr != 0L) close(nativePtr)
        nativePtr = 0L
    }

    @Volatile
    var sibilanceMode: Int = 1 // 0: Off, 1: De-esser, 2: High-shelf, 3: Low-pass

    /** 16-bit mono PCM. Loads [modelPath] first if another model is loaded. Null on error or cancel. */
    @Synchronized
    fun generateAudio(
        modelPath: String,
        text: String,
        lang: String,
        stylePath: String,
        speed: Float = 1.0f,
        steps: Int = 5,
        gain: Float = 1.0f,
        sibilanceMode: Int = this.sibilanceMode,
        token: CancelToken? = null
    ): ByteArray? {
        // Waiting for the monitor can take seconds: don't load a model for a reading that was stopped meanwhile.
        if (token?.isCancelled == true || !initialize(modelPath)) return null
        synchronized(cancelLock) {
            currentToken = token
            nativeSetCancelled(token?.isCancelled == true)
        }
        val safeSpeed = speed.coerceIn(MIN_SPEED, MAX_NEURAL_SPEED)
        return synthesize(nativePtr, text, lang, stylePath, safeSpeed, steps, gain, sibilanceMode)?.takeIf { it.isNotEmpty() }
    }

    /** Speed class of the CPU: 0 low-end, 1 mid-range, 2 high-end, 3 flagship. Reads sysfs, so call it once per reading. */
    external fun getSoC(): Int

    fun getAudioSampleRate(): Int = sampleRate

    /** Model identity for cache keys (the model directory includes the version). */
    fun currentModelKey(): String? = currentModelPath

    /** Groups whole sentences into items of at most the language's maximum; only a longer sentence is split. */
    fun chunkText(text: String, lang: String): List<String> = speakable(text) { nativeChunkText(text, lang) }

    /**
     * Splits one item into whole-sentence pieces of at most ~maxLen bytes with the Rust splitter
     * (never inside a sentence). Used for the progressive first item. Falls back to the whole text.
     */
    fun chunkTextMax(text: String, lang: String, maxLen: Int): List<String> =
        speakable(text) { nativeChunkTextMax(text, lang, maxLen) }.ifEmpty { listOf(text) }

    /** The pieces with something to say. Without the native library (JVM tests) the whole text is one piece. */
    private inline fun speakable(text: String, split: () -> String?): List<String> {
        val joined = try { split() } catch (_: UnsatisfiedLinkError) { null } ?: text.trim()
        return joined.split('\u001E').filter { piece -> piece.any { it.isLetterOrDigit() } }
    }
}
