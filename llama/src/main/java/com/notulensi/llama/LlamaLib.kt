package com.notulensi.llama

import java.io.Closeable

fun interface LlamaProgress {
    fun onProgress(generatedTokens: Int)
}

/** Pembungkus JNI llama.cpp. Satu instance = satu model + konteks termuat. */
class LlamaLib private constructor(private var handle: Long) : Closeable {

    val contextSize: Int get() = nCtx

    private var nCtx: Int = 0

    @Synchronized
    fun generate(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 768,
        temperature: Float = 0.3f,
        progress: LlamaProgress? = null
    ): String {
        check(handle != 0L) { "Llama sudah ditutup" }
        val bytes = nativeGenerate(handle, systemPrompt, userPrompt, maxTokens, temperature, progress)
        return String(bytes, Charsets.UTF_8).trim()
    }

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
    private external fun nativeGenerate(
        handle: Long, system: String, user: String, maxTokens: Int,
        temperature: Float, listener: LlamaProgress?
    ): ByteArray

    private external fun nativeInit(modelPath: String, nCtx: Int, threads: Int): Long

    companion object {
        init {
            System.loadLibrary("llama_jni")
        }

        fun load(modelPath: String, contextSize: Int = 4096, threads: Int = 4): LlamaLib {
            val h = LlamaLib(0L).nativeInit(modelPath, contextSize, threads)
            require(h != 0L) { "Gagal memuat model llama: $modelPath" }
            return LlamaLib(h).also { it.nCtx = contextSize }
        }
    }
}
