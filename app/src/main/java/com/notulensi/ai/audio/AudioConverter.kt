package com.notulensi.ai.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/** Resampler linear streaming (float mono -> PCM16 mono 16 kHz) dengan state antar blok. */
class LinearResampler(private val inRate: Int, private val outRate: Int = Wav.SAMPLE_RATE) {
    private val step = inRate.toDouble() / outRate
    private var pos = 0.0
    private var last = 0f
    private var first = true

    fun process(input: FloatArray, n: Int): ShortArray {
        if (n == 0) return ShortArray(0)
        if (first) { last = input[0]; first = false }
        val out = ShortArray((n / step).toInt() + 2)
        var o = 0
        while (pos < n) {
            val i = pos.toInt()
            val f = (pos - i).toFloat()
            val a = if (i == 0) last else input[i - 1]
            val b = input[i]
            val s = (a + (b - a) * f).coerceIn(-1f, 1f)
            out[o++] = (s * 32767f).toInt().toShort()
            pos += step
        }
        pos -= n
        last = input[n - 1]
        return out.copyOf(o)
    }
}

/**
 * Mengonversi mp3/wav/m4a/aac/ogg menjadi WAV 16 kHz mono 16-bit memakai MediaCodec bawaan Android.
 * Dekode dan penulisan berjalan streaming (memori konstan) sehingga aman untuk rekaman rapat berjam-jam.
 */
class AudioConverter(private val context: Context) {

    suspend fun convert(uri: Uri, dest: File, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val writer = WavWriter(dest)
        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("File tidak berisi trek audio")
            extractor.selectTrack(trackIndex)
            val inFormat = extractor.getTrackFormat(trackIndex)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else 0L

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(inFormat, null, null, 0)
                start()
            }

            var sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmFloat = false
            var resampler = LinearResampler(sampleRate)
            var mono = FloatArray(0)

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        resampler = LinearResampler(sampleRate)
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val buf = codec.getOutputBuffer(outIdx)!!
                            buf.position(info.offset).limit(info.offset + info.size)
                            buf.order(ByteOrder.nativeOrder())
                            val frames = info.size / ((if (pcmFloat) 4 else 2) * channels)
                            if (mono.size < frames) mono = FloatArray(frames)
                            if (pcmFloat) {
                                val fb = buf.asFloatBuffer()
                                for (i in 0 until frames) {
                                    var s = 0f
                                    for (c in 0 until channels) s += fb.get()
                                    mono[i] = s / channels
                                }
                            } else {
                                val sb = buf.asShortBuffer()
                                for (i in 0 until frames) {
                                    var s = 0f
                                    for (c in 0 until channels) s += sb.get() / 32768f
                                    mono[i] = s / channels
                                }
                            }
                            val pcm = resampler.process(mono, frames)
                            writer.write(pcm, pcm.size)
                            if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            onProgress(1f)
        } catch (e: Exception) {
            writer.close()
            dest.delete()
            throw e
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
        writer.close()
    }
}
