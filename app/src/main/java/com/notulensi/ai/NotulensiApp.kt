package com.notulensi.ai

import android.app.Application
import com.notulensi.ai.data.AppDatabase
import com.notulensi.ai.data.ConnectivityObserver
import com.notulensi.ai.data.ModelAssetManager
import com.notulensi.ai.data.NotulensiRepository
import com.notulensi.ai.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Container dependensi sederhana (service locator) untuk seluruh aplikasi. */
class NotulensiApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database by lazy { AppDatabase.create(this) }
    val settings by lazy { SettingsStore(this) }
    val connectivity by lazy { ConnectivityObserver(this) }
    val modelManager by lazy { ModelAssetManager(this) }
    val repository by lazy {
        NotulensiRepository(this, database.dao(), settings, connectivity, modelManager, appScope)
    }

    override fun onCreate() {
        super.onCreate()
        // Proses yang terputus karena aplikasi dimatikan ditandai gagal agar bisa diulang.
        appScope.launch(Dispatchers.IO) { database.dao().failInterrupted() }
    }
}
