package com.notulensi.ai.ai

import com.notulensi.ai.audio.Wav
import com.notulensi.ai.data.ModelAssetManager
import com.notulensi.ai.data.Models
import com.notulensi.llama.LlamaLib
import com.notulensi.llama.LlamaProgress
import com.notulensi.whisper.WhisperLib
import com.notulensi.whisper.WhisperProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Menjalankan blok native yang memblokir sambil memastikan pembatalan coroutine menghentikan native-nya. */
private suspend fun <T> cancellableNative(onCancel: () -> Unit, block: () -> T): T =
    withContext(Dispatchers.IO) {
        coroutineScope {
            val watcher = launch {
                try { awaitCancellation() } finally { onCancel() }
            }
            try { block() } finally { watcher.cancel() }
        }
    }

private fun nativeThreads(): Int = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)

/** Mesin Offline: whisper.cpp (STT) + llama.cpp (rangkuman), semua berjalan di perangkat. */
class OfflineEngine(private val models: ModelAssetManager) : SttEngine, SummaryEngine {

    override val label = "Offline"

    // ---------------------------------------------------------------- STT

    override suspend fun open(glossary: List<String>): SttSession {
        val path = models.file(Models.WHISPER).absolutePath
        val lib = withContext(Dispatchers.IO) { WhisperLib.load(path) }
        val prompt = Prompts.whisperPrompt(glossary)
        return object : SttSession {
            override suspend fun transcribe(wav: File, startSample: Long, count: Int, onProgress: (Int) -> Unit): List<SegmentDraft> =
                cancellableNative({ lib.cancel() }) {
                    val samples = Wav.toFloat(Wav.readSamples(wav, startSample, count))
                    lib.transcribe(samples, "id", prompt, nativeThreads(), WhisperProgress { onProgress(it) })
                        .map { SegmentDraft(it.startMs, it.endMs, null, it.text) }
                }

            override fun close() = lib.close()
        }
    }

    // ------------------------------------------------------------ Summary

    override suspend fun summarize(title: String, transcript: String, onStatus: (String) -> Unit): String {
        val path = models.file(Models.LLAMA).absolutePath
        onStatus("Memuat model rangkuman…")
        val lib = withContext(Dispatchers.IO) { LlamaLib.load(path, CONTEXT, nativeThreads()) }
        try {
            return cancellableNative({ lib.cancel() }) {
                var notes = transcript
                var round = 0
                // Map-reduce: transkrip panjang diringkas bertahap agar muat di konteks 4096 token.
                while (notes.length > MAX_CHARS && round < 4) {
                    val parts = splitTranscript(notes, MAX_CHARS)
                    notes = parts.mapIndexed { i, p ->
                        onStatus("Meringkas bagian ${i + 1}/${parts.size}…")
                        lib.generate(Prompts.PARTIAL_SYSTEM, Prompts.partialUser(i + 1, parts.size, p), maxTokens = 400)
                    }.joinToString("\n")
                    round++
                }
                onStatus("Menyusun notulensi akhir…")
                val raw = lib.generate(
                    Prompts.SUMMARY_SYSTEM,
                    if (round == 0) Prompts.summaryUser(title, notes) else Prompts.mergeUser(title, notes),
                    maxTokens = 900,
                    progress = LlamaProgress { onStatus("Menyusun notulensi akhir… ($it token)") }
                )
                Prompts.normalizeSummary(raw)
            }
        } finally {
            lib.close()
        }
    }

    private companion object {
        const val CONTEXT = 4096
        const val MAX_CHARS = 4500 // ≈1500-1800 token Bahasa Indonesia; sisanya untuk system prompt + output
    }
}
