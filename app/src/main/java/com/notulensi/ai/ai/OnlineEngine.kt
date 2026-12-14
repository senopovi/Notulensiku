package com.notulensi.ai.ai

import android.content.Context
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.notulensi.ai.audio.Wav
import com.notulensi.ai.data.OnlineProvider
import com.notulensi.ai.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

private const val GEMINI_MODEL = "gemini-2.5-flash"
private const val OPENAI_STT_MODEL = "whisper-1"
private const val OPENAI_CHAT_MODEL = "gpt-4o-mini"

private fun obj(vararg props: Pair<String, Any>): JsonObject = JsonObject().also { o ->
    props.forEach { (k, v) ->
        when (v) {
            is JsonElement -> o.add(k, v)
            is String -> o.addProperty(k, v)
            is Number -> o.addProperty(k, v)
            is Boolean -> o.addProperty(k, v)
            else -> error("Tipe tidak didukung: ${v::class}")
        }
    }
}

private fun arr(vararg items: JsonElement): JsonArray = JsonArray().also { a -> items.forEach(a::add) }

/** Mesin Online: OpenAI (whisper-1 + gpt-4o-mini) atau Gemini (gemini-2.5-flash), sesuai pengaturan. */
class OnlineEngine(private val context: Context, private val settings: SettingsStore) : SttEngine, SummaryEngine {

    override val label = "Online"

    private fun key(): String = settings.activeApiKey().ifBlank {
        throw IllegalStateException("API key ${settings.provider.value.label} belum diisi di Pengaturan")
    }

    // ---------------------------------------------------------------- STT

    override suspend fun open(glossary: List<String>): SttSession {
        key()
        return object : SttSession {
            override suspend fun transcribe(wav: File, startSample: Long, count: Int, onProgress: (Int) -> Unit): List<SegmentDraft> =
                withContext(Dispatchers.IO) {
                    val tmp = File(context.cacheDir, "chunk_${System.nanoTime()}.wav")
                    try {
                        Wav.writeRange(wav, startSample, count, tmp)
                        onProgress(10)
                        val result = when (settings.provider.value) {
                            OnlineProvider.OPENAI -> openAiTranscribe(tmp, glossary)
                            OnlineProvider.GEMINI -> geminiTranscribe(tmp, glossary)
                        }
                        onProgress(100)
                        result
                    } finally {
                        tmp.delete()
                    }
                }

            override fun close() {}
        }
    }

    private suspend fun openAiTranscribe(file: File, glossary: List<String>): List<SegmentDraft> {
        val text = "text/plain".toMediaType()
        val resp = OnlineClients.openAi.transcribe(
            auth = "Bearer ${key()}",
            file = MultipartBody.Part.createFormData("file", "chunk.wav", file.asRequestBody("audio/wav".toMediaType())),
            model = OPENAI_STT_MODEL.toRequestBody(text),
            language = "id".toRequestBody(text),
            format = "verbose_json".toRequestBody(text),
            prompt = Prompts.whisperPrompt(glossary).toRequestBody(text),
            temperature = "0".toRequestBody(text)
        )
        val segs = resp.getAsJsonArray("segments")
        if (segs == null || segs.size() == 0) {
            val t = resp.get("text")?.asString?.trim().orEmpty()
            return if (t.isEmpty()) emptyList() else listOf(SegmentDraft(0, 0, null, t))
        }
        return segs.map { it.asJsonObject }.mapNotNull { s ->
            val t = s.get("text").asString.trim()
            if (t.isEmpty()) null
            else SegmentDraft((s.get("start").asDouble * 1000).toLong(), (s.get("end").asDouble * 1000).toLong(), null, t)
        }
    }

    private suspend fun geminiTranscribe(file: File, glossary: List<String>): List<SegmentDraft> {
        val terms = if (glossary.isEmpty()) "" else " Ejaan nama/istilah yang benar: ${glossary.joinToString(", ").take(800)}."
        val prompt = "Transkripsikan audio rapat ini dalam Bahasa Indonesia secara akurat dan lengkap, dengan tanda baca dan huruf kapital yang benar. " +
            "Identifikasi pembicara yang berbeda sebagai \"Pembicara 1\", \"Pembicara 2\", dst. (pakai nama bila disebut jelas).$terms " +
            "Pecah per giliran bicara/paragraf. Kembalikan JSON array; tiap elemen berisi start dan end (detik sejak awal audio, angka), speaker, dan text. " +
            "Jangan menambahkan komentar atau ringkasan."
        val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        val schema = obj(
            "type" to "ARRAY",
            "items" to obj(
                "type" to "OBJECT",
                "properties" to obj(
                    "start" to obj("type" to "NUMBER"),
                    "end" to obj("type" to "NUMBER"),
                    "speaker" to obj("type" to "STRING"),
                    "text" to obj("type" to "STRING")
                ),
                "required" to arr(*listOf("start", "end", "speaker", "text").map { com.google.gson.JsonPrimitive(it) }.toTypedArray())
            )
        )
        val body = obj(
            "contents" to arr(obj("parts" to arr(
                obj("text" to prompt),
                obj("inline_data" to obj("mime_type" to "audio/wav", "data" to b64))
            ))),
            "generationConfig" to obj(
                "temperature" to 0,
                "responseMimeType" to "application/json",
                "responseSchema" to schema
            )
        )
        val raw = geminiText(OnlineClients.gemini.generate(key(), GEMINI_MODEL, body))
        val array = try {
            JsonParser.parseString(raw).asJsonArray
        } catch (e: Exception) {
            return listOf(SegmentDraft(0, 0, null, raw.trim()))
        }
        val drafts = array.map { it.asJsonObject }.mapNotNull { s ->
            val t = s.get("text")?.asString?.trim().orEmpty()
            if (t.isEmpty()) null else SegmentDraft(
                ((s.get("start")?.asDouble ?: 0.0) * 1000).toLong(),
                ((s.get("end")?.asDouble ?: 0.0) * 1000).toLong(),
                s.get("speaker")?.asString?.takeIf { it.isNotBlank() },
                t
            )
        }
        return drafts
    }

    private fun geminiText(resp: JsonObject): String {
        val cand = resp.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?: throw IllegalStateException("Gemini tidak mengembalikan hasil (mungkin diblokir)")
        val parts = cand.getAsJsonObject("content")?.getAsJsonArray("parts")
            ?: throw IllegalStateException("Respons Gemini kosong (finishReason=${cand.get("finishReason")?.asString})")
        return parts.joinToString("") { it.asJsonObject.get("text")?.asString.orEmpty() }
    }

    // ------------------------------------------------------------ Summary

    override suspend fun summarize(title: String, transcript: String, onStatus: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            onStatus("Merangkum via ${settings.provider.value.label}…")
            val user = Prompts.summaryUser(title, transcript)
            val raw = when (settings.provider.value) {
                OnlineProvider.OPENAI -> {
                    val body = obj(
                        "model" to OPENAI_CHAT_MODEL,
                        "temperature" to 0.3,
                        "messages" to arr(
                            obj("role" to "system", "content" to Prompts.SUMMARY_SYSTEM),
                            obj("role" to "user", "content" to user)
                        )
                    )
                    OnlineClients.openAi.chat("Bearer ${key()}", body)
                        .getAsJsonArray("choices").first().asJsonObject
                        .getAsJsonObject("message").get("content").asString
                }
                OnlineProvider.GEMINI -> {
                    val body = obj(
                        "systemInstruction" to obj("parts" to arr(obj("text" to Prompts.SUMMARY_SYSTEM))),
                        "contents" to arr(obj("role" to "user", "parts" to arr(obj("text" to user)))),
                        "generationConfig" to obj("temperature" to 0.3)
                    )
                    geminiText(OnlineClients.gemini.generate(key(), GEMINI_MODEL, body))
                }
            }
            Prompts.normalizeSummary(raw)
        }
}
