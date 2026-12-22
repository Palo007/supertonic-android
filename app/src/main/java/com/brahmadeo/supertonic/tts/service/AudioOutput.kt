package com.brahmadeo.supertonic.tts.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.io.Closeable

/**
 * The audio track of one reading. [write], [awaitHeard] and [close] belong to the coroutine that reads,
 * so the track is never released during a write. Everything else may be called from any thread and does
 * nothing once the track is closed.
 */
internal class AudioOutput(
    context: Context,
    private val rate: Int,
    speed: Float,
    private val playing: StateFlow<Boolean>
) : Closeable {

    // Four times the minimum, because the track plays up to three times faster than it was made for.
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
        )
        .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 4)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setContext(context) }
        .build()

    @Volatile private var currentSpeed = speed
    private var closed = false
    private var writtenFrames = 0L

    init {
        // By default the sound starts only when the whole buffer is full, so a short first sentence would never start.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) track.setStartThresholdInFrames(rate / 20)
        setSpeed(speed)
    }

    /** Frames that have left the track, so about what was heard; 0 once closed. */
    val head: Long
        @Synchronized get() = if (closed) 0L else track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    val underruns: Int
        @Synchronized get() = if (closed) 0 else track.underrunCount

    /** Starts or pauses the track to match [playing]. Call it after every change; the last call always wins. */
    @Synchronized
    fun follow() {
        if (closed) return
        if (playing.value) track.play() else track.pause()
    }

    @Synchronized
    fun setSpeed(value: Float) {
        currentSpeed = value
        if (closed) return
        try {
            track.playbackParams = PlaybackParams().setSpeed(value)
        } catch (e: RuntimeException) { // IllegalArgument or IllegalState, depending on the device
            Log.e(TAG, "Speed $value refused", e)
        }
    }

    @Synchronized
    fun setVolume(gain: Float) {
        if (!closed) track.setVolume(gain)
    }

    /**
     * Returns shortly before [pcm] has been heard: the next item then follows without a gap, and the
     * sentence shown as current still matches the sound.
     */
    suspend fun write(pcm: ByteArray) {
        var offset = 0
        while (offset < pcm.size) {
            playing.first { it }
            val count = track.write(pcm, offset, minOf(CHUNK_BYTES, pcm.size - offset), AudioTrack.WRITE_BLOCKING)
            check(count >= 0) { "AudioTrack write error $count" }
            offset += count
            if (count == 0) delay(POLL_MS) // a pause interrupts a blocking write; the rest follows on resume
        }
        writtenFrames += pcm.size / 2
        // The margin is in source frames, so it grows with the speed: at 2.5x, 100 ms of source is only
        // 40 ms of real time, and the poll would overshoot it (gaps between items).
        val margin = maxOf(rate / 10, (rate * 0.3f * currentSpeed).toInt())
        var last = head
        var stalledPolls = 0
        while (last < writtenFrames - margin && stalledPolls < START_POLLS) {
            playing.first { it }
            delay(POLL_MS)
            val now = head
            stalledPolls = if (now == last) stalledPolls + 1 else 0 // before Android 12 a short item may wait for the next
            last = now
        }
    }

    /** Waits until the last item was really heard; closing earlier would cut off the last word. */
    suspend fun awaitHeard() {
        var last = head
        var stalledPolls = 0
        var maxStalledPolls = START_POLLS
        while (last < writtenFrames) {
            if (!playing.value) {
                playing.first { it }
                stalledPolls = 0
                maxStalledPolls = START_POLLS
            }
            delay(POLL_MS)
            val now = head
            if (now != last) {
                last = now
                stalledPolls = 0
                maxStalledPolls = MOVING_POLLS
            } else if (++stalledPolls >= maxStalledPolls) {
                return // nothing left to hear
            }
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        track.release()
    }

    private companion object {
        const val TAG = "AudioOutput"
        const val CHUNK_BYTES = 8192
        const val POLL_MS = 20L
        /** About 2 s for a slow output (Bluetooth) to start or resume. */
        const val START_POLLS = 100
        /** Once the sound moves, 0.5 s without progress is the end. */
        const val MOVING_POLLS = 25
    }
}
