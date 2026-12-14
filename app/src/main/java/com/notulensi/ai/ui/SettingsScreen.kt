package com.notulensi.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.notulensi.ai.data.EngineMode
import com.notulensi.ai.data.OnlineProvider
import com.notulensi.ai.data.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.app
    val s = app.settings
    val mode by s.engineMode.collectAsState()
    val provider by s.provider.collectAsState()
    val theme by s.theme.collectAsState()

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Pengaturan") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Kembali") } }
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Section("Mesin AI")
            EngineMode.entries.forEach {
                RadioRow(
                    when (it) {
                        EngineMode.AUTO -> "Auto (Online prioritas, offline jika tanpa internet)"
                        EngineMode.ONLINE -> "Paksa Online"
                        EngineMode.OFFLINE -> "Paksa Offline (100% di perangkat)"
                    }, mode == it, it
                ) { v -> s.setEngineMode(v) }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section("Penyedia mesin Online")
            OnlineProvider.entries.forEach {
                RadioRow(
                    when (it) {
                        OnlineProvider.GEMINI -> "Google Gemini (gemini-2.5-flash) — transkrip + diarisasi + rangkuman"
                        OnlineProvider.OPENAI -> "OpenAI (whisper-1 + gpt-4o-mini)"
                    }, provider == it, it
                ) { v -> s.setProvider(v) }
            }
            ApiKeyField("Gemini API Key", s.geminiKey.value) { s.setGeminiKey(it) }
            ApiKeyField("OpenAI API Key", s.openAiKey.value) { s.setOpenAiKey(it) }
            Text(
                "API key disimpan terenkripsi (EncryptedSharedPreferences) dan hanya dikirim ke penyedia yang dipilih.",
                style = MaterialTheme.typography.bodySmall
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section("Custom Glosarium")
            var glossary by remember { mutableStateOf(s.glossary.value) }
            OutlinedTextField(
                glossary, { glossary = it; s.setGlossary(it) },
                label = { Text("Nama peserta, singkatan, istilah teknis") },
                supportingText = { Text("Pisahkan dengan koma atau baris baru. Disuntikkan ke prompt awal Whisper.") },
                minLines = 3, modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section("Tampilan")
            ThemeMode.entries.forEach { RadioRow(it.label, theme == it, it) { v -> s.setTheme(v) } }
        }
    }
}

@Composable
private fun Section(title: String) =
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun ApiKeyField(label: String, initial: String, onChange: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, { value = it; onChange(it) },
        label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Tampilkan/sembunyikan")
            }
        }
    )
}
