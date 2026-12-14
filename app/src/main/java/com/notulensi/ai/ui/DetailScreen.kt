package com.notulensi.ai.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.notulensi.ai.NotulensiApp
import com.notulensi.ai.data.Notulensi
import com.notulensi.ai.data.NotulensiRepository
import com.notulensi.ai.data.Segment
import com.notulensi.ai.data.Status
import com.notulensi.ai.export.DocumentBuilder
import com.notulensi.ai.export.DocxExporter
import com.notulensi.ai.export.EmailShareHelper
import com.notulensi.ai.export.ExportFormat
import com.notulensi.ai.export.ExportScope
import com.notulensi.ai.export.MediaStoreSaver
import com.notulensi.ai.export.TxtExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class DetailViewModel(private val app: NotulensiApp, val id: Long) : ViewModel() {
    private val repo = app.repository
    val note: StateFlow<Notulensi?> = repo.observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val segments: StateFlow<List<Segment>> = repo.segments(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun rename(title: String) = viewModelScope.launch { repo.rename(id, title) }
    fun saveSummary(text: String) = viewModelScope.launch { repo.saveSummary(id, text) }
    fun saveSegment(segmentId: Long, text: String) = viewModelScope.launch { repo.saveSegmentText(segmentId, text) }
    fun summarize() = repo.summarizeAsync(id)
    fun retranscribe() = repo.retranscribe(id)
    fun delete() = app.appScope.launch { repo.delete(id) }

    companion object {
        fun factory(app: NotulensiApp, id: Long) = viewModelFactory { initializer { DetailViewModel(app, id) } }
    }
}

/** Pembungkus ExoPlayer dengan state yang dapat diobservasi Compose. */
class PlayerController(context: Context, file: File) {
    val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        prepare()
    }
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var speed by mutableFloatStateOf(1f)

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
        override fun onPlaybackStateChanged(state: Int) {
            if (player.duration > 0) durationMs = player.duration
            if (state == Player.STATE_ENDED) { player.pause(); player.seekTo(0); positionMs = 0 }
        }
    }

    init { player.addListener(listener) }

    fun tick() { positionMs = player.currentPosition }
    fun toggle() { if (player.isPlaying) player.pause() else player.play() }
    fun seekTo(ms: Long) { player.seekTo(ms); positionMs = ms }
    fun playFrom(ms: Long) { seekTo(ms); player.play() }
    fun changeSpeed(s: Float) { speed = s; player.playbackParameters = PlaybackParameters(s) }
    fun release() { player.removeListener(listener); player.release() }
}

private enum class ExportAction { SAVE, EMAIL, SHARE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(id: Long, onBack: () -> Unit) {
    val app = LocalContext.current.app
    val vm: DetailViewModel = viewModel(key = "detail$id", factory = DetailViewModel.factory(app, id))
    val note by vm.note.collectAsStateWithLifecycle()
    val segments by vm.segments.collectAsStateWithLifecycle()
    val processing by app.repository.processing.collectAsStateWithLifecycle()

    val n = note
    if (n == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    DetailContent(n, segments, processing[id], vm, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailContent(
    n: Notulensi,
    segments: List<Segment>,
    info: com.notulensi.ai.data.ProcessInfo?,
    vm: DetailViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val player = remember(n.audioPath) { PlayerController(context, File(n.audioPath)) }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player.isPlaying) { while (player.isPlaying) { player.tick(); delay(200) } }
    LaunchedEffect(Unit) { app.repository.events.collect { snackbar.showSnackbar(it) } }

    var tab by remember { mutableStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var confirmRetranscribe by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editingSegment by remember { mutableStateOf<Segment?>(null) }

    fun export(scopeSel: ExportScope, format: ExportFormat, action: ExportAction) {
        exporting = false
        scope.launch {
            try {
                val blocks = DocumentBuilder.build(n, segments, scopeSel)
                val suffix = when (scopeSel) { ExportScope.TRANSCRIPT -> "Transkrip"; ExportScope.SUMMARY -> "Rangkuman"; ExportScope.BOTH -> "Lengkap" }
                val fileName = n.title.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(60) + "_$suffix.${format.ext}"
                val writer: (java.io.OutputStream) -> Unit = { out ->
                    if (format == ExportFormat.DOCX) DocxExporter.write(blocks, out)
                    else out.write(TxtExporter.render(blocks).toByteArray(Charsets.UTF_8))
                }
                if (action == ExportAction.SAVE) {
                    withContext(Dispatchers.IO) { MediaStoreSaver.save(context, fileName, format.mime, writer) }
                    snackbar.showSnackbar("Tersimpan di Documents/NotulensiAI/$fileName")
                } else {
                    val uri = withContext(Dispatchers.IO) { EmailShareHelper.cacheUri(context, fileName, writer) }
                    val bodyScope = if (scopeSel != ExportScope.TRANSCRIPT && n.summary.isNotBlank()) ExportScope.SUMMARY else ExportScope.TRANSCRIPT
                    val body = TxtExporter.render(DocumentBuilder.build(n, segments, bodyScope))
                    if (action == ExportAction.EMAIL) EmailShareHelper.sendEmail(context, n, body, uri, format.mime)
                    else EmailShareHelper.share(context, n, body, uri, format.mime)
                }
            } catch (e: Exception) {
                snackbar.showSnackbar("Ekspor gagal: ${e.message}")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(n.title, maxLines = 1, modifier = Modifier.clickable { renaming = true }) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Kembali") } },
                actions = {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "Ubah judul") }
                    IconButton(onClick = { exporting = true }) { Icon(Icons.Default.Share, "Ekspor & bagikan") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Transkripsi ulang") }, onClick = { menu = false; confirmRetranscribe = true })
                            DropdownMenuItem(text = { Text("Hapus") }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PlayerCard(player, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

            info?.let {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(it.label, style = MaterialTheme.typography.labelMedium)
                    if (it.fraction != null) LinearProgressIndicator(progress = { it.fraction }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }

            TabRow(selectedTabIndex = tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Transkrip") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Rangkuman") })
            }

            when (tab) {
                0 -> TranscriptTab(n, segments, player, info != null, vm, onEdit = { editingSegment = it })
                else -> SummaryTab(n, segments.isNotEmpty(), info != null, vm)
            }
        }
    }

    if (renaming) TextInputDialog("Ubah judul", n.title, onDismiss = { renaming = false }) { vm.rename(it); renaming = false }
    editingSegment?.let { seg ->
        TextInputDialog("Koreksi teks", seg.text, singleLine = false, onDismiss = { editingSegment = null }) {
            vm.saveSegment(seg.id, it.trim()); editingSegment = null
        }
    }
    if (exporting) ExportDialog(onDismiss = { exporting = false }) { s, f, a -> export(s, f, a) }
    if (confirmRetranscribe) AlertDialog(
        onDismissRequest = { confirmRetranscribe = false },
        title = { Text("Transkripsi ulang?") },
        text = { Text("Transkrip saat ini (termasuk koreksi manual) akan diganti.") },
        confirmButton = { TextButton(onClick = { confirmRetranscribe = false; vm.retranscribe() }) { Text("Ulangi") } },
        dismissButton = { TextButton(onClick = { confirmRetranscribe = false }) { Text("Batal") } }
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Hapus notulensi?") },
        text = { Text("Rekaman audio, transkrip, dan rangkuman akan dihapus permanen.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(); onBack() }) { Text("Hapus") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Batal") } }
    )
}

@Composable
private fun PlayerCard(p: PlayerController, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { p.toggle() }) {
                    Icon(if (p.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (p.isPlaying) "Jeda" else "Putar")
                }
                Slider(
                    value = p.positionMs.toFloat(),
                    onValueChange = { p.seekTo(it.toLong()) },
                    valueRange = 0f..maxOf(p.durationMs, 1L).toFloat(),
                    modifier = Modifier.weight(1f)
                )
                Text("${NotulensiRepository.formatTime(p.positionMs)} / ${NotulensiRepository.formatTime(p.durationMs)}", style = MaterialTheme.typography.labelSmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1.0f, 1.25f, 1.5f, 2.0f).forEach { s ->
                    FilterChip(selected = p.speed == s, onClick = { p.changeSpeed(s) }, label = { Text("${s}x") })
                }
            }
        }
    }
}

@Composable
private fun TranscriptTab(
    n: Notulensi, segments: List<Segment>, player: PlayerController,
    busy: Boolean, vm: DetailViewModel, onEdit: (Segment) -> Unit
) {
    val current = segments.indexOfLast { it.startMs <= player.positionMs }.takeIf { player.isPlaying || player.positionMs > 0 } ?: -1
    val listState = rememberLazyListState()
    LaunchedEffect(current) { if (player.isPlaying && current >= 0) listState.animateScrollToItem(current) }

    Column(Modifier.fillMaxSize()) {
        if (!busy && (n.status == Status.FAILED || n.status == Status.RECORDED)) {
            Column(Modifier.padding(16.dp)) {
                if (n.error.isNotBlank()) Text("Gagal: ${n.error}", color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.padding(4.dp))
                Button(onClick = { vm.retranscribe() }) { Text("Transkripsi sekarang") }
            }
        }
        if (segments.isEmpty() && !busy && n.status == Status.TRANSCRIBED) {
            Text("Tidak ada ucapan terdeteksi.", Modifier.padding(16.dp))
        }
        LazyColumn(state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(segments, key = { _, s -> s.id }) { i, s ->
                val bg = if (i == current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                Row(Modifier.fillMaxWidth().background(bg).padding(vertical = 6.dp)) {
                    Text(
                        NotulensiRepository.formatTime(s.startMs),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable { player.playFrom(s.startMs) }.padding(end = 12.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        s.speaker?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary) }
                        Text(s.text)
                    }
                    IconButton(onClick = { onEdit(s) }) { Icon(Icons.Default.Edit, "Koreksi") }
                }
            }
        }
    }
}

@Composable
private fun SummaryTab(n: Notulensi, hasTranscript: Boolean, busy: Boolean, vm: DetailViewModel) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(n.summary, editing) { mutableStateOf(n.summary) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.summarize() }, enabled = hasTranscript && !busy) {
                Icon(Icons.Default.AutoAwesome, null)
                Spacer(Modifier.padding(4.dp))
                Text(if (n.summary.isBlank()) "Buat Rangkuman AI" else "Buat Ulang Rangkuman")
            }
            if (n.summary.isNotBlank() && !editing) {
                OutlinedButton(onClick = { editing = true }) { Icon(Icons.Default.Edit, null); Spacer(Modifier.padding(4.dp)); Text("Edit") }
            }
        }
        if (!hasTranscript) Text("Transkrip belum tersedia.", style = MaterialTheme.typography.bodySmall)

        when {
            editing -> {
                OutlinedTextField(draft, { draft = it }, modifier = Modifier.fillMaxWidth(), minLines = 10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.saveSummary(draft.trim()); editing = false }) { Icon(Icons.Default.Save, null); Spacer(Modifier.padding(4.dp)); Text("Simpan") }
                    OutlinedButton(onClick = { editing = false }) { Text("Batal") }
                }
            }
            n.summary.isNotBlank() -> SummaryView(n.summary)
        }
    }
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, onAction: (ExportScope, ExportFormat, ExportAction) -> Unit) {
    var scopeSel by remember { mutableStateOf(ExportScope.BOTH) }
    var format by remember { mutableStateOf(ExportFormat.DOCX) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ekspor & Bagikan") },
        text = {
            Column {
                Text("Isi dokumen", style = MaterialTheme.typography.labelLarge)
                ExportScope.entries.forEach { RadioRow(it.label, scopeSel == it, it) { v -> scopeSel = v } }
                Spacer(Modifier.padding(4.dp))
                Text("Format", style = MaterialTheme.typography.labelLarge)
                ExportFormat.entries.forEach { RadioRow(it.label, format == it, it) { v -> format = v } }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                Row {
                    TextButton(onClick = { onAction(scopeSel, format, ExportAction.SAVE) }) { Text("Simpan") }
                    TextButton(onClick = { onAction(scopeSel, format, ExportAction.EMAIL) }) { Text("Email") }
                    TextButton(onClick = { onAction(scopeSel, format, ExportAction.SHARE) }) { Text("Bagikan") }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}
