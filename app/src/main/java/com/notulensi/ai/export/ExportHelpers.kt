package com.notulensi.ai.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.notulensi.ai.data.Notulensi
import java.io.File
import java.io.OutputStream

/** Menyimpan file ke Documents/NotulensiAI via MediaStore (tanpa izin penyimpanan, Android 10+). */
object MediaStoreSaver {
    fun save(context: Context, fileName: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/NotulensiAI")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("Gagal membuat file di Documents/NotulensiAI")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Tidak bisa menulis ke $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}

object EmailShareHelper {

    /** Menulis dokumen ke cache lalu mengembalikan content:// Uri via FileProvider. */
    fun cacheUri(context: Context, fileName: String, write: (OutputStream) -> Unit): Uri {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, fileName)
        f.outputStream().use(write)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    }

    /** Membuka aplikasi email dengan subjek, isi ringkasan, dan lampiran. */
    fun sendEmail(context: Context, n: Notulensi, body: String, attachment: Uri, mime: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, "Notulensi Rapat: ${n.title}")
            putExtra(Intent.EXTRA_TEXT, body.take(MAX_BODY))
            putExtra(Intent.EXTRA_STREAM, attachment)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        launch(context, intent, attachment, "Kirim ke Email")
    }

    /** Berbagi umum (WhatsApp, Telegram, Google Drive, dll.). */
    fun share(context: Context, n: Notulensi, body: String, attachment: Uri, mime: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, "Notulensi Rapat: ${n.title}")
            putExtra(Intent.EXTRA_TEXT, body.take(MAX_BODY))
            putExtra(Intent.EXTRA_STREAM, attachment)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        launch(context, intent, attachment, "Bagikan notulensi")
    }

    private fun launch(context: Context, intent: Intent, attachment: Uri, title: String) {
        val chooser = Intent.createChooser(intent, title).apply {
            clipData = android.content.ClipData.newRawUri("", attachment)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private const val MAX_BODY = 20_000
}
