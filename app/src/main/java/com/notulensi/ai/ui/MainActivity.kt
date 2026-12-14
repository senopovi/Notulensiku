package com.notulensi.ai.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.notulensi.ai.NotulensiApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as NotulensiApp
        setContent {
            val theme by app.settings.theme.collectAsState()
            NotulensiTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(app)
                }
            }
        }
    }
}

@Composable
private fun AppRoot(app: NotulensiApp) {
    var ready by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { ready = withContext(Dispatchers.IO) { app.modelManager.isReady() } }

    when (ready) {
        null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        false -> SetupScreen(app, onDone = { ready = true })
        true -> {
            val nav = rememberNavController()
            NavHost(nav, startDestination = "home") {
                composable("home") {
                    HomeScreen(
                        onOpen = { nav.navigate("detail/$it") },
                        onRecord = { nav.navigate("recording") },
                        onSettings = { nav.navigate("settings") }
                    )
                }
                composable("recording") {
                    RecordingScreen(
                        onBack = { nav.popBackStack() },
                        onFinished = { id ->
                            nav.navigate("detail/$id") { popUpTo("recording") { inclusive = true } }
                        }
                    )
                }
                composable("detail/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    DetailScreen(it.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
                }
                composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
            }
        }
    }
}
