package com.notulensi.ai.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.notulensi.ai.NotulensiApp
import com.notulensi.ai.data.ThemeMode

val Context.app: NotulensiApp get() = applicationContext as NotulensiApp

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E5BD8), onPrimary = Color.White,
    primaryContainer = Color(0xFFDAE2FF), secondary = Color(0xFF575E71),
    tertiary = Color(0xFF745470), error = Color(0xFFBA1A1A)
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFB1C5FF), onPrimary = Color(0xFF002C71),
    primaryContainer = Color(0xFF00419E), secondary = Color(0xFFBFC6DC),
    tertiary = Color(0xFFE3BADB), error = Color(0xFFFFB4AB)
)

@Composable
fun NotulensiTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
