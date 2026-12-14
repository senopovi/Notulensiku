package com.notulensi.ai.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.notulensi.ai.NotulensiApp
import com.notulensi.ai.R
import com.notulensi.ai.data.Notulensi
import com.notulensi.ai.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Foreground service (type microphone) yang merekam 16 kHz / 16-bit / mono ke file WAV
 * dan tetap berjalan saat layar terkunci atau aplikasi di latar belakang.
 */
class AudioRecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile private var paused = false
    @Volatile private var stopRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_PAUSE -> setPaused(true)
            ACTION_RESUME -> setPaused(false)
            ACTION_STOP -> stopRequested = true
        }
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (job?.isActive == true) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            RecorderState.update { it.copy(error = "Izin mikrofon belum diberikan") }
            stopSelf()
            return
        }
        createChannel()
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(0, false),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NotulensiAI:rec").apply { acquire(6 * 60 * 60 * 1000L) }

        paused = false
        stopRequested = false
        RecorderState.update { RecorderUiState(status = RecStatus.RECORDING) }
        job = scope.launch { recordLoop() }
    }

    private fun setPaused(value: Boolean) {
        if (job?.isActive != true) return
        paused = value
        RecorderState.update { it.copy(status = if (value) RecStatus.PAUSED else RecStatus.RECORDING) }
        updateNotification(RecorderState.state.value.elapsedMs, value)
    }

    @Suppress("MissingPermission")
    private suspend fun recordLoop() {
        val app = application as NotulensiApp
        val dir = File(filesDir, "recordings").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val file = File(dir, "rec_$now.wav")

        val minBuf = AudioRecord.getMinBufferSize(Wav.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val chunk = Wav.SAMPLE_RATE / 10 // 100 ms
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, Wav.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, chunk * 2 * 4)
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            RecorderState.update { RecorderUiState(error = "Mikrofon tidak dapat diinisialisasi") }
            finish()
            return
        }

        val writer = WavWriter(file)
        val buffer = ShortArray(chunk)
        var lastNotify = 0L
        try {
            recorder.startRecording()
            var recording = true
            while (!stopRequested) {
                if (paused) {
                    if (recording) { recorder.stop(); recording = false }
                    delay(100)
                    continue
                }
                if (!recording) { recorder.startRecording(); recording = true }

                val n = recorder.read(buffer, 0, buffer.size)
                if (n < 0) throw IllegalStateException("AudioRecord.read error $n")
                if (n == 0) continue
                writer.write(buffer, n)

                var peak = 0
                for (i in 0 until n) peak = maxOf(peak, abs(buffer[i].toInt()))
                val elapsed = writer.samplesWritten * 1000L / Wav.SAMPLE_RATE
                RecorderState.update {
                    it.copy(elapsedMs = elapsed, amplitudes = (it.amplitudes + peak / 32768f).takeLast(120))
                }
                if (elapsed - lastNotify >= 1000) { lastNotify = elapsed; updateNotification(elapsed, false) }
            }
        } catch (e: Exception) {
            RecorderState.update { it.copy(error = "Perekaman gagal: ${e.message}") }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            writer.close()
        }

        val duration = Wav.durationMs(file)
        if (duration < 500) {
            file.delete()
            RecorderState.update { RecorderUiState(error = it.error ?: "Rekaman terlalu pendek") }
        } else {
            val title = "Rapat " + SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(now))
            val id = app.database.dao().insert(
                Notulensi(title = title, createdAt = now, durationMs = duration, audioPath = file.absolutePath)
            )
            app.repository.processNew(id)
            RecorderState.update { RecorderUiState(finishedId = id) }
        }
        finish()
    }

    private fun finish() {
        wakeLock?.let { if (it.isHeld) it.release() }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, getString(R.string.rec_channel_name), NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    private fun updateNotification(elapsedMs: Long, isPaused: Boolean) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIF_ID, buildNotification(elapsedMs, isPaused))
    }

    private fun buildNotification(elapsedMs: Long, isPaused: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun action(label: String, act: String, code: Int) = NotificationCompat.Action(
            0, label, PendingIntent.getService(
                this, code, Intent(this, AudioRecordingService::class.java).setAction(act),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        val sec = elapsedMs / 1000
        val time = "%02d:%02d".format(sec / 60, sec % 60)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (isPaused) "Rekaman dijeda" else "Merekam rapat…")
            .setContentText(time)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(if (isPaused) action("Lanjut", ACTION_RESUME, 1) else action("Jeda", ACTION_PAUSE, 2))
            .addAction(action("Stop", ACTION_STOP, 3))
            .build()
    }

    companion object {
        const val ACTION_START = "com.notulensi.ai.START"
        const val ACTION_PAUSE = "com.notulensi.ai.PAUSE"
        const val ACTION_RESUME = "com.notulensi.ai.RESUME"
        const val ACTION_STOP = "com.notulensi.ai.STOP"
        private const val CHANNEL_ID = "recording"
        private const val NOTIF_ID = 1001

        fun send(context: Context, action: String) {
            val i = Intent(context, AudioRecordingService::class.java).setAction(action)
            if (action == ACTION_START) ContextCompat.startForegroundService(context, i) else context.startService(i)
        }
    }
}
