package com.notulensi.ai.ai

import com.notulensi.ai.audio.Wav
import java.io.Closeable
import java.io.File

data class SegmentDraft(val startMs: Long, val endMs: Long, val speaker: String?, val text: String)

/** Satu sesi transkripsi (offline: model termuat sekali untuk seluruh chunk). */
interface SttSession : Closeable {
    /** Transkripsi rentang sampel [startSample, startSample+count) dari WAV 16 kHz mono; waktu relatif terhadap awal chunk. */
    suspend fun transcribe(wav: File, startSample: Long, count: Int, onProgress: (Int) -> Unit): List<SegmentDraft>
}

interface SttEngine {
    val label: String
    suspend fun open(glossary: List<String>): SttSession
}

interface SummaryEngine {
    val label: String
    suspend fun summarize(title: String, transcript: String, onStatus: (String) -> Unit): String
}

object Prompts {
    const val CHUNK_SAMPLES = 5 * 60 * Wav.SAMPLE_RATE // 5 menit per chunk

    val SUMMARY_SYSTEM = """
Kamu adalah notulis rapat profesional berbahasa Indonesia. Tulis notulensi yang ringkas, akurat, dan HANYA berdasarkan transkrip; jangan mengarang fakta, nama, angka, atau tanggal. Gunakan Bahasa Indonesia baku. Gunakan format persis seperti berikut (judul bagian diawali "## "):

## Ringkasan Eksekutif
Satu paragraf 3-5 kalimat.

## Poin-Poin Utama Diskusi
- poin
- poin

## Keputusan yang Disepakati
- keputusan (tulis "- Tidak ada keputusan yang tercatat." jika tidak ada)

## Tindak Lanjut (Action Items)
- [Penanggung jawab] tugas — tenggat (jika disebut) (tulis "- Tidak ada tindak lanjut yang tercatat." jika tidak ada)
""".trim()

    fun summaryUser(title: String, transcript: String) =
        "Judul rapat: $title\n\nTranskrip rapat:\n$transcript\n\nBuat notulensi sesuai format."

    const val PARTIAL_SYSTEM =
        "Kamu adalah notulis rapat berbahasa Indonesia. Ringkas bagian transkrip berikut menjadi poin-poin padat " +
            "(maksimal 12 poin). Sertakan setiap keputusan dan tindak lanjut beserta penanggung jawab dan tenggat bila disebut. " +
            "Jangan menambah fakta di luar transkrip. Keluarkan hanya daftar poin berawalan \"- \"."

    fun partialUser(part: Int, total: Int, text: String) = "Bagian $part dari $total:\n$text"

    fun mergeUser(title: String, notes: String) =
        "Judul rapat: $title\n\nBerikut catatan ringkas dari seluruh bagian rapat secara berurutan:\n$notes\n\nBuat notulensi final sesuai format."

    /** Prompt awal Whisper: menyuntikkan glosarium agar ejaan nama/istilah lebih akurat. */
    fun whisperPrompt(glossary: List<String>): String {
        if (glossary.isEmpty()) return "Transkrip rapat berbahasa Indonesia dengan tanda baca lengkap."
        val terms = glossary.joinToString(", ").take(400)
        return "Transkrip rapat berbahasa Indonesia. Istilah dan nama penting: $terms."
    }

    /** Pastikan keempat bagian ada sehingga ekspor selalu konsisten. */
    fun normalizeSummary(raw: String): String {
        val text = raw.trim()
        val required = listOf(
            "Ringkasan Eksekutif",
            "Poin-Poin Utama Diskusi",
            "Keputusan yang Disepakati",
            "Tindak Lanjut (Action Items)"
        )
        if (required.all { text.contains(it, ignoreCase = true) }) return text
        return buildString {
            append("## Ringkasan Eksekutif\n").append(text).append("\n\n")
            required.drop(1).forEach { append("## ").append(it).append("\n- (tidak tersedia)\n\n") }
        }.trim()
    }
}

/** Memecah transkrip per baris menjadi kelompok ≤ maxChars. */
fun splitTranscript(transcript: String, maxChars: Int): List<String> {
    val parts = mutableListOf<String>()
    val sb = StringBuilder()
    for (line in transcript.lines()) {
        val pieces = if (line.length > maxChars) line.chunked(maxChars) else listOf(line)
        for (p in pieces) {
            if (sb.length + p.length + 1 > maxChars && sb.isNotEmpty()) {
                parts += sb.toString(); sb.clear()
            }
            sb.append(p).append('\n')
        }
    }
    if (sb.isNotBlank()) parts += sb.toString()
    return parts
}
