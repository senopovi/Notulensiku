package com.notulensi.ai.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class EngineMode(val label: String) {
    AUTO("Auto"), ONLINE("Online"), OFFLINE("Offline")
}

enum class OnlineProvider(val label: String) {
    GEMINI("Google Gemini"), OPENAI("OpenAI")
}

enum class ThemeMode(val label: String) {
    SYSTEM("Ikuti sistem"), LIGHT("Terang"), DARK("Gelap")
}

class SettingsStore(context: Context) {
    private val plain = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secure: SharedPreferences = createSecure(context)

    private val _engineMode = MutableStateFlow(enumOf(plain.getString("engine_mode", null), EngineMode.AUTO))
    private val _provider = MutableStateFlow(enumOf(plain.getString("provider", null), OnlineProvider.GEMINI))
    private val _theme = MutableStateFlow(enumOf(plain.getString("theme", null), ThemeMode.SYSTEM))
    private val _glossary = MutableStateFlow(plain.getString("glossary", "") ?: "")
    private val _openAiKey = MutableStateFlow(secure.getString("openai_key", "") ?: "")
    private val _geminiKey = MutableStateFlow(secure.getString("gemini_key", "") ?: "")

    val engineMode: StateFlow<EngineMode> = _engineMode.asStateFlow()
    val provider: StateFlow<OnlineProvider> = _provider.asStateFlow()
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()
    val glossary: StateFlow<String> = _glossary.asStateFlow()
    val openAiKey: StateFlow<String> = _openAiKey.asStateFlow()
    val geminiKey: StateFlow<String> = _geminiKey.asStateFlow()

    fun setEngineMode(v: EngineMode) { plain.edit().putString("engine_mode", v.name).apply(); _engineMode.value = v }
    fun setProvider(v: OnlineProvider) { plain.edit().putString("provider", v.name).apply(); _provider.value = v }
    fun setTheme(v: ThemeMode) { plain.edit().putString("theme", v.name).apply(); _theme.value = v }
    fun setGlossary(v: String) { plain.edit().putString("glossary", v).apply(); _glossary.value = v }
    fun setOpenAiKey(v: String) { secure.edit().putString("openai_key", v.trim()).apply(); _openAiKey.value = v.trim() }
    fun setGeminiKey(v: String) { secure.edit().putString("gemini_key", v.trim()).apply(); _geminiKey.value = v.trim() }

    fun activeApiKey(): String = when (_provider.value) {
        OnlineProvider.GEMINI -> _geminiKey.value
        OnlineProvider.OPENAI -> _openAiKey.value
    }

    /** Daftar kata glosarium (dipisah koma / baris baru). */
    fun glossaryTerms(): List<String> =
        _glossary.value.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }

    private inline fun <reified T : Enum<T>> enumOf(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    private fun createSecure(context: Context): SharedPreferences {
        fun build(): SharedPreferences {
            val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                context, "secure_prefs", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        return try {
            build()
        } catch (e: Exception) {
            // Keystore rusak (mis. setelah restore backup): reset penyimpanan kunci.
            context.deleteSharedPreferences("secure_prefs")
            build()
        }
    }
}
