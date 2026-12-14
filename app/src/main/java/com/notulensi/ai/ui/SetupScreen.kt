package com.notulensi.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.notulensi.ai.NotulensiApp
import com.notulensi.ai.data.ExtractProgress
import kotlinx.coroutines.CancellationException

/** Layar first-launch: menyalin model AI dari assets ke penyimpanan internal dengan indikator progres. */
@Composable
fun SetupScreen(app: NotulensiApp, onDone: () -> Unit) {
    var progress by remember { mutableStateOf<ExtractProgress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        error = null
        try {
            app.modelManager.extractAll().collect { progress = it }
            onDone()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Menyiapkan model AI offline", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Hanya dilakukan sekali saat pertama kali dibuka. Model disalin dari paket aplikasi ke penyimpanan internal.",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(24.dp))

        val err = error
        if (err == null) {
            val p = progress
            LinearProgressIndicator(progress = { p?.fraction ?: 0f }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            if (p != null && p.fileName.isNotEmpty()) {
                Text("File ${p.fileIndex}/${p.fileCount}: ${p.fileName}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "${p.copiedBytes shr 20} MB / ${p.totalBytes shr 20} MB (${(p.fraction * 100).toInt()}%)",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text("Memeriksa file…", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { attempt++ }) { Text("Coba lagi") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onDone) { Text("Lewati (hanya mode Online)") }
        }
    }
}
