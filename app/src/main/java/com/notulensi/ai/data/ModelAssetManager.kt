package com.notulensi.ai.data

import android.content.Context
import android.os.Environment
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

data class ModelSpec(
    val assetPath: String,
    val fileName: String,
    /** 4 byte pertama file yang valid (magic number) untuk cek integritas dasar. */
    val magic: String
)

object Models {
    // ggml whisper menyimpan magic 0x67676d6c little-endian => "lmgg"
    val WHISPER = ModelSpec("models/ggml-small-q5_1.bin", "ggml-small-q5_1.bin", "lmgg")
    val LLAMA = ModelSpec("models/qwen2.5-1.5b-instruct-q4_k_m.gguf", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "GGUF")
    val ALL = listOf(WHISPER, LLAMA)
}

data class ExtractProgress(
    val fileName: String,
    val fileIndex: Int,
    val fileCount: Int,
    val copiedBytes: Long,
    val totalBytes: Long
) {
    val fraction: Float get() = if (totalBytes == 0L) 0f else copiedBytes.toFloat() / totalBytes
}

/**
 * Menyalin model AI dari assets/models ke context.filesDir/models agar bisa dibaca
 * oleh whisper.cpp / llama.cpp lewat path POSIX biasa.
 */
class ModelAssetManager(private val context: Context) {

    private val dir = File(context.filesDir, "models")

    fun file(spec: ModelSpec) = File(dir, spec.fileName)

    private fun shaFile(spec: ModelSpec) = File(dir, spec.fileName + ".sha256")

    private fun assetLength(spec: ModelSpec): Long = try {
        context.assets.openFd(spec.assetPath).use { it.length }
    } catch (e: FileNotFoundException) {
        throw FileNotFoundException(
            "Model ${spec.assetPath} tidak ada di APK. Jalankan scripts/download_models.sh lalu build ulang."
        )
    }

    /** Pengecekan cepat (ukuran + magic + checksum hasil salin) — aman dipanggil di setiap launch. */
    fun isReady(spec: ModelSpec): Boolean {
        val f = file(spec)
        if (!f.isFile || !shaFile(spec).isFile) return false
        val expected = try { assetLength(spec) } catch (e: Exception) { return f.length() > 0 }
        return f.length() == expected && hasMagic(f, spec.magic)
    }

    fun isReady(): Boolean = Models.ALL.all { isReady(it) }

    private fun hasMagic(f: File, magic: String): Boolean = try {
        f.inputStream().use { ins ->
            val b = ByteArray(4)
            ins.read(b) == 4 && String(b, Charsets.ISO_8859_1) == magic
        }
    } catch (e: IOException) {
        false
    }

    /** Verifikasi mendalam SHA-256 (lambat untuk file besar; panggil hanya jika diperlukan). */
    fun verifyDeep(spec: ModelSpec): Boolean {
        val stored = shaFile(spec).takeIf { it.isFile }?.readText()?.trim() ?: return false
        return sha256(file(spec)) == stored
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 20).use { ins ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Menyalin semua model yang belum siap; emit progres byte. Dibatalkan otomatis bila collector dibatalkan. */
    fun extractAll(): Flow<ExtractProgress> = flow {
        dir.mkdirs()
        val pending = Models.ALL.filterNot { isReady(it) }
        val sizes = pending.map { assetLength(it) }
        val total = sizes.sum()
        val free = dir.usableSpace
        if (free < total + (64L shl 20)) {
            throw IOException("Ruang penyimpanan kurang: butuh ${total shr 20} MB, tersedia ${free shr 20} MB")
        }

        var done = 0L
        pending.forEachIndexed { index, spec ->
            val size = sizes[index]
            val target = file(spec)
            val part = File(dir, spec.fileName + ".part")
            target.delete()
            shaFile(spec).delete()
            val md = MessageDigest.getInstance("SHA-256")
            var lastEmit = 0L
            context.assets.open(spec.assetPath, android.content.res.AssetManager.ACCESS_STREAMING).use { input ->
                part.outputStream().buffered(1 shl 20).use { out ->
                    val buf = ByteArray(1 shl 20)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        copied += n
                        if (copied - lastEmit >= (4L shl 20) || copied == size) {
                            lastEmit = copied
                            emit(ExtractProgress(spec.fileName, index + 1, pending.size, done + copied, total))
                        }
                    }
                }
            }
            if (part.length() != size) {
                part.delete()
                throw IOException("Ukuran ${spec.fileName} tidak cocok setelah disalin")
            }
            if (!hasMagic(part, spec.magic)) {
                part.delete()
                throw IOException("${spec.fileName} bukan file model yang valid (magic number salah)")
            }
            if (!part.renameTo(target)) throw IOException("Gagal menyimpan ${spec.fileName}")
            shaFile(spec).writeText(md.digest().joinToString("") { "%02x".format(it) })
            done += size
        }
        emit(ExtractProgress("", pending.size, pending.size, total, total))
    }.flowOn(Dispatchers.IO)
}
