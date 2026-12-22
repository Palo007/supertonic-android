package com.brahmadeo.supertonic.tts.service

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.PcmCache
import com.brahmadeo.supertonic.tts.utils.PlaybackSpeedUtils
import com.brahmadeo.supertonic.tts.utils.SpeechSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Turns a [SpeechScript] into sound: one coroutine synthesizes ahead while another feeds the audio
 * track. Speech is made at 1.0x and sped up by the track, so the speed can change while it plays.
 */
internal class SpeechPlayer(private val context: Context) {

    private val playing = MutableStateFlow(false)
    @Volatile private var output: AudioOutput? = null
    private val cost = SynthCost()
    private val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** False pauses both the sound and the synthesis. */
    var isPlaying: Boolean
        get() = playing.value
        set(value) {
            playing.value = value
            output?.follow()
        }

    @Volatile
    var speed: Float = PlaybackSpeedUtils.DEFAULT_PLAYBACK_SPEED
        set(value) {
            field = value
            output?.setSpeed(value)
        }

    @Volatile private var volume = 1f

    fun setVolume(gain: Float) {
        volume = gain
        output?.setVolume(gain)
    }

    /**
     * Speaks [script] from sentence [startIndex] and returns when the last word was heard. To stop it,
     * cancel the coroutine and then the script's token. [onStart] (the first sound is ready) and
     * [onSentence] are called on the main thread, [onSynthesized] on a background thread as soon as all
     * is synthesized. [since] is when the user asked for it, for the log.
     */
    suspend fun speak(
        script: SpeechScript,
        startIndex: Int,
        since: Long,
        onStart: () -> Unit,
        onSentence: (Int) -> Unit,
        onSynthesized: suspend () -> Unit
    ) = withContext(Dispatchers.IO) {
        check(SupertonicTTS.initialize(script.modelPath)) { "The voice model could not be loaded" }
        val rate = SupertonicTTS.getAudioSampleRate()
        val producer = Producer(script, rate)
        val synthesis = launch {
            try {
                producer.run(startIndex)
            } finally {
                producer.finish()
            }
            try {
                onSynthesized()
            } catch (e: Exception) {
                ensureActive()
                Log.w(TAG, "Preparing the next item failed", e)
            }
        }

        AudioOutput(context, rate, speed, playing).use { out ->
            // Start with the first piece. A low-end CPU keeps a second one ready, against gaps between pieces.
            val needed = if (SupertonicTTS.getSoC() == 0) 2 else 1
            producer.count.first { it >= needed }
            if (producer.holdMs > 0) {
                Log.i(SupertonicTTS.PERF_TAG, "start_hold ms=${producer.holdMs}")
                withTimeoutOrNull(producer.holdMs) { producer.count.first { it >= 2 } }
            }
            withContext(Dispatchers.Main) { onStart() }
            output = out
            try {
                out.setSpeed(speed) // all three may have changed before `output` was set
                out.setVolume(volume)
                out.follow()
                launch { logFirstSound("start idx=$startIndex", since) }
                var current = -1
                for (item in producer.items) {
                    if (item.index != current) {
                        current = item.index
                        launch(Dispatchers.Main) { onSentence(item.index) }
                    }
                    out.write(item.pcm)
                }
                synthesis.join() // a running prefetch holds the engine; let it finish while the tail plays
                out.awaitHeard()
            } finally {
                output = null
            }
        }
    }

    /** Synthesizes the first piece of [script] into the cache, so that it starts at once when its turn comes. */
    suspend fun prefetch(script: SpeechScript, startIndex: Int) {
        // Same model only: a jump back in the current text would have to load the old one again.
        if (script.size == 0 || !SupertonicTTS.isInitialized(script.modelPath)) return
        val spans = script.spans(script.validIndex(startIndex))
        val first = spans.firstOrNull() ?: return
        val piece = if (spans.size == 1) script.split(first).first() else first
        val key = script.cacheKey(listOf(piece))
        if (PcmCache.get(key) != null) return
        val start = SystemClock.elapsedRealtime()
        PcmCache.put(key, script.synthesize(piece) ?: return)
        Log.i(SupertonicTTS.PERF_TAG, "prefetch queue_next chars=${piece.text.length} synth_ms=${SystemClock.elapsedRealtime() - start}")
    }

    /** Logs how long it took from the tap ([since]) until sound really comes out. Read by bench.sh. */
    suspend fun logFirstSound(kind: String, since: Long) = withContext(Dispatchers.Default) {
        val out = output ?: return@withContext
        val base = out.head
        while (output === out && SystemClock.elapsedRealtime() < since + 60_000) {
            if (out.head > base) {
                Log.i(SupertonicTTS.PERF_TAG, "TTFA kind=$kind ms=${SystemClock.elapsedRealtime() - since} speed=$speed")
                return@withContext
            }
            delay(5)
        }
        Log.w(SupertonicTTS.PERF_TAG, "TTFA kind=$kind timeout")
    }

    private class Item(val index: Int, val pcm: ByteArray)

    /** The synthesis side of one [speak]. */
    private inner class Producer(private val script: SpeechScript, private val rate: Int) {
        /** Room for ten items, so synthesis can get well ahead of the sound. */
        val items = Channel<Item>(10)
        /** Speech items handed over so far; MAX_VALUE when there are no more. */
        val count = MutableStateFlow(0)
        /** How long to wait after the first item, see [holdFor]. Set before [count] becomes 1. */
        var holdMs = 0L
            private set
        private var producedFrames = 0L
        private val pieceSilence = ByteArray((rate * PIECE_SILENCE_SEC).toInt() * 2)

        suspend fun run(startIndex: Int) {
            var failed = false
            for (index in startIndex until script.size) {
                playing.first { it }
                val spans = script.spans(index)
                if (spans.isEmpty()) continue
                if (isDebuggable) Log.d(TAG, "speak[$index] " + spans.joinToString(" | ") { "${it.lang}: ${it.text}" })
                if (!sentence(index, spans)) failed = true
            }
            // Otherwise auto-play would run silently through the whole book.
            check(!failed || count.value > 0) { "Nothing could be synthesized" }
        }

        fun finish() {
            items.close()
            count.value = Int.MAX_VALUE
        }

        /** False if nothing came out. */
        private suspend fun sentence(index: Int, spans: List<SpeechSpan>): Boolean {
            val key = script.cacheKey(spans)
            val cached = PcmCache.get(key)
            if (cached != null) {
                Log.i(SupertonicTTS.PERF_TAG, "item idx=$index cache_hit audio_ms=${cached.size / 2 * 1000L / rate}")
                emit(index, cached)
                pause(index)
                return true
            }
            // A mixed-language sentence has one piece per span, each in its own language. Otherwise
            // whole-sentence pieces, but only when the sound would start late or run dry.
            val pieces = if (spans.size == 1 && (count.value == 0 || wouldRunDry(spans[0].text.length))) script.split(spans[0]) else spans
            val whole = ByteArrayOutputStream()
            var complete = true
            for ((i, piece) in pieces.withIndex()) {
                playing.first { it }
                val pcm = pieceAudio(index, if (pieces.size == 1) 0 else i + 1, piece)
                if (pcm == null) {
                    complete = false
                    continue
                }
                val audio = if (whole.size() > 0) pieceSilence + pcm else pcm
                whole.write(audio)
                emit(index, audio, pieces.getOrNull(i + 1))
            }
            if (whole.size() == 0) return false
            pause(index)
            if (complete) PcmCache.put(key, whole.toByteArray())
            return true
        }

        private fun pieceAudio(index: Int, number: Int, piece: SpeechSpan): ByteArray? {
            PcmCache.get(script.cacheKey(listOf(piece)))?.let {
                Log.i(SupertonicTTS.PERF_TAG, "item idx=$index piece=$number cache_hit (prefetched)")
                return it
            }
            val start = SystemClock.elapsedRealtime()
            val pcm = script.synthesize(piece)
            val synthMs = SystemClock.elapsedRealtime() - start
            val audioMs = (pcm?.size ?: 0) / 2 * 1000L / rate
            if (pcm != null) cost.record(script.modelPath, synthMs, piece.text.length)
            Log.i(
                SupertonicTTS.PERF_TAG,
                "item idx=$index piece=$number chars=${piece.text.length} steps=${script.steps} synth_ms=$synthMs audio_ms=$audioMs " +
                    "rtf=${"%.2f".format(Locale.US, audioMs.toFloat() / synthMs.coerceAtLeast(1))} " +
                    "buffer_s=${"%.2f".format(Locale.US, bufferedFrames().toFloat() / rate)} " +
                    "speed=$speed underruns=${output?.underruns ?: 0}"
            )
            return pcm
        }

        private suspend fun emit(index: Int, pcm: ByteArray, nextPiece: SpeechSpan? = null) {
            if (count.value == 0) {
                // A short first item (e.g. a title) can be followed by a long sentence, which is never cut.
                holdMs = holdFor(nextPiece?.text?.length ?: script.firstPieceLength(index + 1), pcm.size / 2)
            }
            send(index, pcm)
            count.value += 1
        }

        /** Silence after a sentence. Not counted as an item to start with, and never cached with the speech. */
        private suspend fun pause(index: Int) {
            val silence = script.pause(index, speed)
            if (silence.isNotEmpty()) send(index, silence)
        }

        private suspend fun send(index: Int, pcm: ByteArray) {
            producedFrames += pcm.size / 2
            items.send(Item(index, pcm))
        }

        /** Audio made but not yet heard. */
        private fun bufferedFrames(): Long = (producedFrames - (output?.head ?: 0L)).coerceAtLeast(0L)

        /** True if the audio made so far would probably run out while a text of [chars] is synthesized in one go. */
        private fun wouldRunDry(chars: Int): Boolean {
            val estimateMs = cost.estimate(script.modelPath, chars) ?: return true
            return bufferedFrames() * 1000.0 / rate / speed < estimateMs * 1.3
        }

        /**
         * How long to hold the start after the first item, so that it does not run dry while the next one
         * of [nextLength] characters is synthesized. An item that comes earlier ends the hold.
         */
        private fun holdFor(nextLength: Int, firstFrames: Int): Long {
            if (nextLength == 0) return 0
            val nextMs = (cost.estimate(script.modelPath, nextLength) ?: return 0) * 1.05
            val playsMs = (firstFrames * 1000L / rate + PIECE_SILENCE_SEC * 1000) / speed
            return (nextMs - playsMs).toLong().coerceIn(0L, MAX_START_HOLD_MS)
        }
    }

    /**
     * Recent synthesis cost, as a decayed average of ms per "weighted char" (chars plus a fixed overhead
     * per call). Long pieces dominate, which keeps the estimate stable. Used by one producer at a time.
     */
    private class SynthCost {
        private var ms = 0.0
        private var weight = 0.0
        private var model: String? = null

        fun record(model: String, synthMs: Long, chars: Int) {
            if (model != this.model) {
                // v3 is about three times slower than v1, so never mix their costs.
                this.model = model
                ms = 0.0
                weight = 0.0
            }
            // Short pieces have a noisy, high per-char cost; use them only until a longer one is seen.
            if (chars < 30 && weight > 0) return
            ms = ms * 0.8 + synthMs
            weight = weight * 0.8 + (OVERHEAD_CHARS + chars)
        }

        /** Milliseconds for a text of [chars] characters, or null without history for this model. */
        fun estimate(model: String, chars: Int): Double? =
            if (weight <= 0 || model != this.model) null else ms / weight * (OVERHEAD_CHARS + chars)
    }

    private companion object {
        const val TAG = "SpeechPlayer"
        /** Silence between pieces of one sentence item, matching the native call() (0.1 s). */
        const val PIECE_SILENCE_SEC = 0.1f
        const val MAX_START_HOLD_MS = 3000L
        /** Measured on v3: ~0.4 s fixed cost per call at ~22 ms per char. */
        const val OVERHEAD_CHARS = 20.0
    }
}
