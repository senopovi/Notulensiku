package com.notulensi.whisper

import java.io.Closeable

data class WhisperSegment(val startMs: Long, val endMs: Long, val text: String)

fun interface WhisperProgress {
    fun onProgress(percent: Int)
}

/** Pembungkus JNI whisper.cpp. Satu instance = satu model termuat di memori. */
class WhisperLib private constructor(private var handle: Long) : Closeable {

    @Synchronized
    fun transcribe(
        samples: FloatArray,
        language: String,
        prompt: String,
        threads: Int,
        progress: WhisperProgress?
    ): List<WhisperSegment> {
        check(handle != 0L) { "Whisper sudah ditutup" }
        val rc = nativeTranscribe(handle, samples, language, prompt, threads, progress)
        if (rc != 0) throw IllegalStateException("whisper_full gagal (kode $rc)")
        return List(nativeSegmentCount(handle)) { i ->
            WhisperSegment(
                nativeSegmentStartMs(handle, i),
                nativeSegmentEndMs(handle, i),
                String(nativeSegmentText(handle, i), Charsets.UTF_8).trim()
            )
        }.filter { it.text.isNotBlank() }
    }

    /** Aman dipanggil dari thread lain untuk membatalkan transkripsi yang sedang berjalan. */
    fun cancel() {
        val h = handle
        if (h != 0L) nativeCancel(h)
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            nativeFree(handle)
            handle = 0L
        }
    }

    private external fun nativeFree(handle: Long)
    private external fun nativeCancel(handle: Long)
    private external fun nativeTranscribe(
        handle: Long, samples: FloatArray, language: String, prompt: String,
        threads: Int, listener: WhisperProgress?
    ): Int
    private external fun nativeSegmentCount(handle: Long): Int
    private external fun nativeSegmentText(handle: Long, index: Int): ByteArray
    private external fun nativeSegmentStartMs(handle: Long, index: Int): Long
    private external fun nativeSegmentEndMs(handle: Long, index: Int): Long

    companion object {
        init {
            System.loadLibrary("whisper_jni")
        }

        fun load(modelPath: String): WhisperLib {
            val h = WhisperLib(0L).nativeInit(modelPath)
            require(h != 0L) { "Gagal memuat model whisper: $modelPath" }
            return WhisperLib(h)
        }
    }

    private external fun nativeInit(modelPath: String): Long
}
