package com.notulensi.ai.data

import android.content.Context
import android.net.Uri
import com.notulensi.ai.ai.OfflineEngine
import com.notulensi.ai.ai.OnlineEngine
import com.notulensi.ai.ai.Prompts
import com.notulensi.ai.ai.SttEngine
import com.notulensi.ai.ai.SummaryEngine
import com.notulensi.ai.ai.friendlyMessage
import com.notulensi.ai.audio.AudioConverter
import com.notulensi.ai.audio.Wav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProcessInfo(val label: String, val fraction: Float? = null)

/**
 * Offline-first repository: memilih mesin Online/Offline berdasarkan mode pengguna,
 * ketersediaan internet, dan API key; pada mode Auto, kegagalan online otomatis jatuh ke offline.
 */
class NotulensiRepository(
    private val context: Context,
    private val dao: NotulensiDao,
    private val settings: SettingsStore,
    private val connectivity: ConnectivityObserver,
    models: ModelAssetManager,
    private val scope: CoroutineScope
) {
    private val online = OnlineEngine(context, settings)
    private val offline = OfflineEngine(models)
    private val converter = AudioConverter(context)

    // Hanya satu pekerjaan berat dalam satu waktu (menjaga RAM di HP).
    private val heavy = Mutex()
    private val jobs = ConcurrentHashMap<Long, Job>()

    private val _processing = MutableStateFlow<Map<Long, ProcessInfo>>(emptyMap())
    val processing: StateFlow<Map<Long, ProcessInfo>> = _processing.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun search(q: String): Flow<List<Notulensi>> = dao.search(q.trim())
    fun observe(id: Long): Flow<Notulensi?> = dao.observe(id)
    fun segments(id: Long): Flow<List<Segment>> = dao.observeSegments(id)

    suspend fun get(id: Long) = dao.get(id)
    suspend fun getSegments(id: Long) = dao.getSegments(id)
    suspend fun rename(id: Long, title: String) = dao.updateTitle(id, title.trim().ifEmpty { "Tanpa judul" })
    suspend fun saveSummary(id: Long, summary: String) = dao.updateSummary(id, summary)
    suspend fun saveSegmentText(segmentId: Long, text: String) = dao.updateSegmentText(segmentId, text)

    suspend fun delete(id: Long) {
        jobs[id]?.cancel()
        dao.get(id)?.let { File(it.audioPath).delete() }
        dao.delete(id)
    }

    /** Konversi file audio eksternal ke WAV 16 kHz mono, simpan ke DB, lalu mulai transkripsi. */
    suspend fun importAudio(uri: Uri, displayName: String?, onProgress: (Float) -> Unit): Long {
        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val dest = File(dir, "import_$now.wav")
        converter.convert(uri, dest, onProgress)
        val duration = Wav.durationMs(dest)
        if (duration < 500) {
            dest.delete()
            throw IllegalStateException("Audio kosong atau terlalu pendek")
        }
        val title = displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: "Impor " + SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(now))
        val id = dao.insert(Notulensi(title = title, createdAt = now, durationMs = duration, audioPath = dest.absolutePath))
        processNew(id)
        return id
    }

    fun processNew(id: Long) = launchJob(id) { transcribe(id) }

    fun retranscribe(id: Long) = launchJob(id) { transcribe(id) }

    fun summarizeAsync(id: Long) = launchJob(id) { summarize(id) }

    fun cancel(id: Long) { jobs[id]?.cancel() }

    private fun launchJob(id: Long, block: suspend () -> Unit) {
        if (jobs[id]?.isActive == true) return
        setInfo(id, ProcessInfo("Menunggu antrean…"))
        jobs[id] = scope.launch {
            try {
                heavy.withLock { block() }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    when (dao.get(id)?.status) {
                        Status.TRANSCRIBING -> dao.updateStatus(id, Status.FAILED, "Dibatalkan")
                        Status.SUMMARIZING -> dao.updateStatus(id, Status.TRANSCRIBED)
                    }
                }
                throw e
            } finally {
                _processing.update { it - id }
                jobs.remove(id)
            }
        }
    }

    private fun setInfo(id: Long, info: ProcessInfo) = _processing.update { it + (id to info) }

    private fun useOnline(): Boolean = when (settings.engineMode.value) {
        EngineMode.ONLINE -> true
        EngineMode.OFFLINE -> false
        EngineMode.AUTO -> connectivity.checkNow() && settings.activeApiKey().isNotBlank()
    }

    // ------------------------------------------------------------ Transcription

    private suspend fun transcribe(id: Long) {
        val n = dao.get(id) ?: return
        var tryOnline = useOnline()
        while (true) {
            val engine: SttEngine = if (tryOnline) online else offline
            try {
                dao.updateStatus(id, Status.TRANSCRIBING)
                dao.deleteSegments(id)
                runTranscription(n, engine)
                dao.update((dao.get(id) ?: return).copy(engine = engine.label, status = Status.TRANSCRIBED, error = ""))
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tryOnline && settings.engineMode.value == EngineMode.AUTO) {
                    _events.tryEmit("Mesin online gagal (${e.friendlyMessage()}). Beralih ke offline.")
                    tryOnline = false
                    continue
                }
                dao.updateStatus(id, Status.FAILED, e.friendlyMessage())
                _events.tryEmit("Transkripsi gagal: ${e.friendlyMessage()}")
                return
            }
        }
    }

    private suspend fun runTranscription(n: Notulensi, engine: SttEngine) {
        val wav = File(n.audioPath)
        val total = Wav.sampleCount(wav)
        val chunks = ((total + Prompts.CHUNK_SAMPLES - 1) / Prompts.CHUNK_SAMPLES).toInt().coerceAtLeast(1)
        setInfo(n.id, ProcessInfo("Menyiapkan mesin ${engine.label}…"))
        engine.open(settings.glossaryTerms()).use { session ->
            var index = 0
            var start = 0L
            while (start < total) {
                val count = minOf(Prompts.CHUNK_SAMPLES.toLong(), total - start).toInt()
                if (count >= Wav.SAMPLE_RATE / 2) { // abaikan sisa < 0,5 detik
                    val i = index
                    val drafts = session.transcribe(wav, start, count) { pct ->
                        setInfo(n.id, ProcessInfo("Transkripsi ${engine.label} • bagian ${i + 1}/$chunks", (i + pct / 100f) / chunks))
                    }
                    val offsetMs = start * 1000L / Wav.SAMPLE_RATE
                    val chunkMs = count * 1000L / Wav.SAMPLE_RATE
                    dao.insertSegments(drafts.mapIndexed { k, d ->
                        val s = offsetMs + d.startMs.coerceIn(0, chunkMs)
                        val nextStart = drafts.getOrNull(k + 1)?.let { offsetMs + it.startMs }
                        val e = (offsetMs + d.endMs).takeIf { it > s } ?: nextStart ?: (offsetMs + chunkMs)
                        Segment(notulensiId = n.id, startMs = s, endMs = e, speaker = d.speaker, text = d.text)
                    })
                }
                start += count
                index++
            }
        }
    }

    // ------------------------------------------------------------ Summary

    private suspend fun summarize(id: Long) {
        val n = dao.get(id) ?: return
        val segs = dao.getSegments(id)
        if (segs.isEmpty()) {
            _events.tryEmit("Transkrip masih kosong, tidak ada yang dirangkum.")
            return
        }
        val transcript = buildTranscriptText(segs)
        dao.updateStatus(id, Status.SUMMARIZING)
        var tryOnline = useOnline()
        while (true) {
            val engine: SummaryEngine = if (tryOnline) online else offline
            try {
                setInfo(id, ProcessInfo("Merangkum (${engine.label})…"))
                val result = engine.summarize(n.title, transcript) { setInfo(id, ProcessInfo(it)) }
                dao.updateSummary(id, result)
                dao.updateStatus(id, Status.TRANSCRIBED)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tryOnline && settings.engineMode.value == EngineMode.AUTO) {
                    _events.tryEmit("Rangkuman online gagal (${e.friendlyMessage()}). Beralih ke offline.")
                    tryOnline = false
                    continue
                }
                dao.updateStatus(id, Status.TRANSCRIBED)
                _events.tryEmit("Rangkuman gagal: ${e.friendlyMessage()}")
                return
            }
        }
    }

    companion object {
        fun formatTime(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }

        fun buildTranscriptText(segs: List<Segment>): String = segs.joinToString("\n") {
            val who = it.speaker?.let { s -> "$s: " }.orEmpty()
            "[${formatTime(it.startMs)}] $who${it.text}"
        }
    }
}
