package com.notulensi.ai.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notulensi.ai.audio.AudioRecordingService
import com.notulensi.ai.audio.RecStatus
import com.notulensi.ai.audio.RecorderState
import com.notulensi.ai.data.NotulensiRepository
import kotlin.math.sqrt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingScreen(onBack: () -> Unit, onFinished: (Long) -> Unit) {
    val ctx = LocalContext.current
    val st by RecorderState.state.collectAsStateWithLifecycle()
    var stopping by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (RecorderState.state.value.status == RecStatus.IDLE) {
            AudioRecordingService.send(ctx, AudioRecordingService.ACTION_START)
        }
    }
    LaunchedEffect(st.finishedId) {
        st.finishedId?.let {
            RecorderState.consumeFinished()
            onFinished(it)
        }
    }
    // Rekaman tetap berjalan di service saat layar ditinggalkan.
    BackHandler { onBack() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Perekaman") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Kembali") } }
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val error = st.error
            if (error != null && st.status == RecStatus.IDLE) {
                Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = { RecorderState.consumeFinished(); onBack() }) { Text("Kembali") }
                return@Column
            }

            Text(
                NotulensiRepository.formatTime(st.elapsedMs),
                fontSize = 56.sp, fontWeight = FontWeight.Light
            )
            Text(
                when {
                    stopping -> "Menyimpan rekaman…"
                    st.status == RecStatus.PAUSED -> "Dijeda"
                    st.status == RecStatus.RECORDING -> "Merekam (tetap aktif saat layar terkunci)"
                    else -> "Menyiapkan…"
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(32.dp))
            Waveform(st.amplitudes, Modifier.fillMaxWidth().height(120.dp))
            Spacer(Modifier.height(48.dp))

            if (stopping) {
                CircularProgressIndicator()
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    val paused = st.status == RecStatus.PAUSED
                    FilledTonalIconButton(
                        onClick = {
                            AudioRecordingService.send(
                                ctx, if (paused) AudioRecordingService.ACTION_RESUME else AudioRecordingService.ACTION_PAUSE
                            )
                        },
                        enabled = st.status != RecStatus.IDLE,
                        modifier = Modifier.size(64.dp)
                    ) {
                        Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (paused) "Lanjutkan" else "Jeda", Modifier.size(32.dp))
                    }
                    FilledIconButton(
                        onClick = {
                            stopping = true
                            AudioRecordingService.send(ctx, AudioRecordingService.ACTION_STOP)
                        },
                        enabled = st.status != RecStatus.IDLE,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.size(80.dp)
                    ) {
                        Icon(Icons.Default.Stop, "Stop", Modifier.size(40.dp))
                    }
                }
            }
        }
    }
}

/** Visualisasi gelombang suara: batang amplitudo terbaru bergulir dari kanan ke kiri. */
@Composable
fun Waveform(amplitudes: List<Float>, modifier: Modifier = Modifier, maxBars: Int = 60) {
    val color = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier) {
        val barWidth = size.width / maxBars
        val gap = barWidth * 0.3f
        val shown = amplitudes.takeLast(maxBars)
        for (i in 0 until maxBars) {
            val idx = i - (maxBars - shown.size)
            val a = if (idx >= 0) shown[idx] else 0f
            val h = (sqrt(a) * size.height).coerceAtLeast(6f)
            drawRoundRect(
                color = if (idx >= 0) color else track,
                topLeft = Offset(i * barWidth + gap / 2, (size.height - h) / 2),
                size = Size(barWidth - gap, h),
                cornerRadius = CornerRadius(barWidth / 2)
            )
        }
    }
}
