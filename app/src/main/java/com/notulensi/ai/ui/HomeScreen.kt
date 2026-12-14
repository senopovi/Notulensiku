package com.notulensi.ai.ui

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.notulensi.ai.NotulensiApp
import com.notulensi.ai.audio.RecStatus
import com.notulensi.ai.audio.RecorderState
import com.notulensi.ai.data.EngineMode
import com.notulensi.ai.data.Notulensi
import com.notulensi.ai.data.NotulensiRepository
import com.notulensi.ai.data.Status
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val app: NotulensiApp) : ViewModel() {
    private val repo = app.repository

    val query = MutableStateFlow("")
    val items: StateFlow<List<Notulensi>> = query.flatMapLatest { repo.search(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _importProgress = MutableStateFlow<Float?>(null)
    val importProgress: StateFlow<Float?> = _importProgress

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    fun rename(id: Long, title: String) = viewModelScope.launch { repo.rename(id, title) }
    fun delete(id: Long) = app.appScope.launch { repo.delete(id) }

    fun importAudio(uri: Uri, name: String?, onDone: (Long) -> Unit) {
        if (_importProgress.value != null) return
        _importProgress.value = 0f
        // appScope: konversi tetap berjalan walau layar berpindah.
        app.appScope.launch {
            try {
                val id = repo.importAudio(uri, name) { _importProgress.value = it }
                _importProgress.value = null
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(id) }
            } catch (e: Exception) {
                _importProgress.value = null
                _messages.tryEmit("Gagal mengimpor audio: ${e.message}")
            }
        }
    }

    companion object {
        fun factory(app: NotulensiApp) = viewModelFactory { initializer { HomeViewModel(app) } }
    }
}

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (Long) -> Unit, onRecord: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val vm: HomeViewModel = viewModel(factory = HomeViewModel.factory(app))

    val list by vm.items.collectAsStateWithLifecycle()
    val query by vm.query.collectAsState()
    val mode by app.settings.engineMode.collectAsState()
    val online by app.connectivity.online.collectAsState()
    val processing by app.repository.processing.collectAsStateWithLifecycle()
    val importProgress by vm.importProgress.collectAsStateWithLifecycle()
    val rec by RecorderState.state.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { app.repository.events.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    var renaming by remember { mutableStateOf<Notulensi?>(null) }
    var deleting by remember { mutableStateOf<Notulensi?>(null) }

    val scope = rememberCoroutineScope()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.RECORD_AUDIO] == true) onRecord()
        else scope.launch { snackbar.showSnackbar("Izin mikrofon diperlukan untuk merekam") }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.importAudio(uri, displayName(context, uri), onOpen)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notulensi AI") },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Pengaturan") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FloatingActionButton(onClick = { picker.launch("audio/*") }) {
                    Icon(Icons.Default.FileUpload, "Unggah audio")
                }
                ExtendedFloatingActionButton(
                    onClick = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        permissionLauncher.launch(perms.toTypedArray())
                    },
                    icon = { Icon(Icons.Default.Mic, null) },
                    text = { Text("Rekam") }
                )
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp).fillMaxSize()) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val modes = EngineMode.entries
                modes.forEachIndexed { i, m ->
                    SegmentedButton(
                        selected = mode == m,
                        onClick = { app.settings.setEngineMode(m) },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size)
                    ) {
                        Text(
                            when (m) {
                                EngineMode.AUTO -> "Auto"
                                EngineMode.ONLINE -> "Paksa Online"
                                EngineMode.OFFLINE -> "Paksa Offline"
                            },
                            maxLines = 1
                        )
                    }
                }
            }
            Text(
                when (mode) {
                    EngineMode.AUTO -> when {
                        online && app.settings.activeApiKey().isNotBlank() -> "Auto: memakai mesin Online"
                        !online -> "Auto: memakai mesin Offline (tidak ada internet)"
                        else -> "Auto: memakai mesin Offline (API key belum diisi)"
                    }
                    EngineMode.ONLINE -> if (online) "Selalu memakai mesin Online" else "Mode Online dipaksa, tetapi tidak ada internet!"
                    EngineMode.OFFLINE -> "Selalu memakai mesin Offline (tanpa internet)"
                },
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(vertical = 6.dp)
            )

            if (rec.status != RecStatus.IDLE) {
                Card(Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable(onClick = onRecord)) {
                    Text(
                        "● Sedang merekam ${NotulensiRepository.formatTime(rec.elapsedMs)} — ketuk untuk membuka",
                        Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error
                    )
                }
            }
            importProgress?.let {
                Text("Mengonversi audio… ${(it * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
            }

            OutlinedTextField(
                value = query, onValueChange = { vm.query.value = it },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Cari judul, transkrip, rangkuman…") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.padding(4.dp))

            if (list.isEmpty()) {
                Text(
                    if (query.isEmpty()) "Belum ada notulensi. Tekan Rekam atau unggah file audio." else "Tidak ada hasil.",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp)
                )
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                items(list, key = { it.id }) { n ->
                    NotulensiCard(
                        n, processing[n.id],
                        onClick = { onOpen(n.id) },
                        onRename = { renaming = n },
                        onDelete = { deleting = n }
                    )
                }
                item { Spacer(Modifier.padding(80.dp)) }
            }
        }
    }

    renaming?.let { n ->
        TextInputDialog("Ubah judul", n.title, onDismiss = { renaming = null }) {
            vm.rename(n.id, it); renaming = null
        }
    }
    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus notulensi?") },
            text = { Text("\"${n.title}\" beserta rekaman audionya akan dihapus permanen.") },
            confirmButton = { TextButton(onClick = { vm.delete(n.id); deleting = null }) { Text("Hapus") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun NotulensiCard(
    n: Notulensi,
    info: com.notulensi.ai.data.ProcessInfo?,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2)
                IconButton(onClick = onRename) { Icon(Icons.Default.Edit, "Ubah judul") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Hapus") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val date = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("id", "ID")).format(Date(n.createdAt))
                Text("$date • ${NotulensiRepository.formatTime(n.durationMs)}", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(8.dp))
                EngineBadge(n.engine)
            }
            when {
                info != null -> {
                    Text(info.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                    if (info.fraction != null) LinearProgressIndicator(progress = { info.fraction }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                n.status == Status.FAILED -> Text(
                    "Gagal: ${n.error}", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp)
                )
                n.status == Status.RECORDED -> Text("Belum ditranskripsi", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                n.summary.isNotBlank() -> Text("Rangkuman tersedia", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
