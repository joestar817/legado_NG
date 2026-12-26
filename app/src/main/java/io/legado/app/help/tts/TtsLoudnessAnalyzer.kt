package io.legado.app.help.tts

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

internal data class TtsAudioAnalysis(val lufs: Double?, val speech: TtsSpeechWindow?)

/** Read-only local measurement of existing synthesized audio, off the playback/UI thread. */
internal object TtsLoudnessAnalyzer {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_DURATION_US = 120_000_000L
    private const val TIMEOUT_NS = 2_000_000_000L
    private val cache = object : LinkedHashMap<String, TtsAudioAnalysis>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TtsAudioAnalysis>?): Boolean =
            size > 1024
    }

    fun measure(file: File): Double? = analyze(file)?.lufs

    // 播放列表、下一章预取和字幕校准共用同一次解码结果。文件的修改时间会被 LRU 更新。
    fun analyze(file: File, digest: String? = contentKey(file)): TtsAudioAnalysis? {
        val key = digest ?: return null
        synchronized(cache) { cache[key]?.let { return it } }
        val value = runCatching { decode(file) }.getOrNull() ?: TtsAudioAnalysis(null, null)
        synchronized(cache) { cache[key] = value }
        return value
    }

    fun contentKey(file: File): String? = runCatching {
        if (!file.isFile || file.length() !in 1..MAX_BYTES) return null
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun decode(file: File): TtsAudioAnalysis? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            if (format.containsKey(MediaFormat.KEY_DURATION) &&
                format.getLong(MediaFormat.KEY_DURATION) > MAX_DURATION_US) return null
            extractor.selectTrack(track)
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) return readPcm(extractor, format)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val deadline = System.nanoTime() + TIMEOUT_NS
            val info = MediaCodec.BufferInfo()
            var sentEnd = false
            var meter: PcmAnalysis? = null
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var lastRate = 0
            var lastChannels = 0
            while (System.nanoTime() < deadline) {
                if (!sentEnd) {
                    val index = decoder.dequeueInputBuffer(1000)
                    if (index >= 0) {
                        val input = decoder.getInputBuffer(index) ?: return null
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sentEnd = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, 1000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val pcm = decoder.outputFormat
                    val rate = pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val channels = pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (channels !in 1..2 || rate !in 8000..192000) return null
                    if (meter != null && (rate != lastRate || channels != lastChannels)) return null
                    if (meter == null) meter = PcmAnalysis(rate, channels)
                    lastRate = rate
                    lastChannels = channels
                    encoding = if (pcm.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcm.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    } else AudioFormat.ENCODING_PCM_16BIT
                } else if (index >= 0) {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    try {
                        if (info.size > 0) {
                            val buffer = decoder.getOutputBuffer(index) ?: return null
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val current = meter ?: return null
                            if (!consume(buffer, encoding, current)) return null
                        }
                    } finally {
                        decoder.releaseOutputBuffer(index, false)
                    }
                    if (eos) return meter?.finish()
                }
            }
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private class PcmAnalysis(rate: Int, channels: Int) {
        private val loudness = TtsIntegratedLoudness(rate, channels)
        private val speech = TtsSpeechMeter(rate, channels)
        fun sample(value: Double) {
            loudness.sample(value)
            speech.sample(value)
        }
        fun finish() = TtsAudioAnalysis(loudness.integratedLufs(), speech.finish())
    }

    // WAV 由 extractor 直接提供 PCM，部分设备没有 audio/raw 解码器。
    private fun readPcm(extractor: MediaExtractor, format: MediaFormat): TtsAudioAnalysis? {
        val meter = PcmAnalysis(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else AudioFormat.ENCODING_PCM_16BIT
        val buffer = ByteBuffer.allocateDirect(64 * 1024)
        val deadline = System.nanoTime() + TIMEOUT_NS
        while (System.nanoTime() < deadline) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) return meter.finish()
            buffer.position(0)
            buffer.limit(size)
            if (!consume(buffer, encoding, meter)) return null
            if (!extractor.advance()) return meter.finish()
        }
        return null
    }

    private fun consume(buffer: ByteBuffer, encoding: Int, meter: PcmAnalysis): Boolean {
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> while (buffer.remaining() >= 2) {
                meter.sample(buffer.short.toDouble() / 32768)
            }
            AudioFormat.ENCODING_PCM_FLOAT -> while (buffer.remaining() >= 4) {
                val value = buffer.float
                if (!value.isFinite()) return false
                meter.sample(value.toDouble().coerceIn(-1.0, 1.0))
            }
            else -> return false
        }
        return !buffer.hasRemaining()
    }
}
