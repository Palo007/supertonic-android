package com.brahmadeo.supertonic.tts.utils

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavUtils {
    private const val HEADER_SIZE = 44

    /**
     * Streams 16-bit mono PCM to a WAV file, so a long export never sits in memory. The file is only
     * valid after [close]: write to a temporary name without ".wav" and rename it when all went well.
     */
    class WavWriter(file: File, private val sampleRate: Int) : Closeable {
        private val out = RandomAccessFile(file, "rw").apply {
            setLength(0)
            seek(HEADER_SIZE.toLong())
        }

        fun write(pcm: ByteArray) = out.write(pcm)

        /** Writes the header, which needs the final size. */
        override fun close() = out.use {
            val dataSize = (it.length() - HEADER_SIZE).coerceAtLeast(0).toInt()
            it.seek(0)
            it.write(header(dataSize, sampleRate))
        }
    }

    private fun header(dataSize: Int, sampleRate: Int): ByteArray =
        ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray())
            .putInt(HEADER_SIZE - 8 + dataSize) // ChunkSize
            .put("WAVE".toByteArray())
            .put("fmt ".toByteArray())
            .putInt(16) // Subchunk1Size
            .putShort(1) // AudioFormat (PCM)
            .putShort(1) // Channels
            .putInt(sampleRate)
            .putInt(sampleRate * 2) // Bytes per second
            .putShort(2) // Bytes per frame
            .putShort(16) // Bits per sample
            .put("data".toByteArray())
            .putInt(dataSize)
            .array()
}
