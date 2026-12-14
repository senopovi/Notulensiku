package com.notulensi.ai.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Utilitas WAV 16 kHz / 16-bit / mono dengan header PCM standar 44 byte. */
object Wav {
    const val SAMPLE_RATE = 16000
    const val HEADER_SIZE = 44L

    fun header(dataLen: Long): ByteArray {
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt((36 + dataLen).toInt())
        bb.put("WAVE".toByteArray()).put("fmt ".toByteArray())
        bb.putInt(16).putShort(1).putShort(1)
        bb.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
        bb.put("data".toByteArray()).putInt(dataLen.toInt())
        return bb.array()
    }

    fun sampleCount(file: File): Long = maxOf(0L, (file.length() - HEADER_SIZE) / 2)

    fun durationMs(file: File): Long = sampleCount(file) * 1000L / SAMPLE_RATE

    fun readSamples(file: File, startSample: Long, count: Int): ShortArray {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(HEADER_SIZE + startSample * 2)
            val bytes = ByteArray(count * 2)
            raf.readFully(bytes)
            val out = ShortArray(count)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
            return out
        }
    }

    fun toFloat(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }

    /** Menyalin rentang sampel ke file WAV baru (untuk chunk upload online). */
    fun writeRange(src: File, startSample: Long, count: Int, dest: File) {
        WavWriter(dest).use { it.write(readSamples(src, startSample, count), count) }
    }
}

class WavWriter(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "rw").apply {
        setLength(0)
        write(Wav.header(0))
    }
    private var dataBytes = 0L

    val samplesWritten: Long get() = dataBytes / 2

    fun write(pcm: ShortArray, length: Int) {
        val bb = ByteBuffer.allocate(length * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.asShortBuffer().put(pcm, 0, length)
        raf.write(bb.array())
        dataBytes += length * 2L
    }

    override fun close() {
        raf.seek(0)
        raf.write(Wav.header(dataBytes))
        raf.close()
    }
}
