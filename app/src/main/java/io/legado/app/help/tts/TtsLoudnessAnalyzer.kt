package io.legado.app.help.tts

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Read-only local measurement of existing synthesized audio, off the playback/UI thread. */
internal object TtsLoudnessAnalyzer {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_DURATION_US = 120_000_000L
    private const val TIMEOUT_NS = 2_000_000_000L
    private val cache = object : LinkedHashMap<String, Double>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Double>?): Boolean =
            size > 1024
    }

    fun measure(file: File): Double? {
        if (!file.isFile || file.length() !in 1..MAX_BYTES) return null
        // The audio cache modifies mtime on use; use content identity instead.
        val key = runCatching {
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
        }.getOrNull() ?: return null
        synchronized(cache) { cache[key]?.let { return it.takeIf(Double::isFinite) } }
        val value = runCatching { decode(file) }.getOrNull()
        synchronized(cache) { cache[key] = value ?: Double.NaN }
        return value
    }

    private fun decode(file: File): Double? {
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
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val deadline = System.nanoTime() + TIMEOUT_NS
            val info = MediaCodec.BufferInfo()
            var sentEnd = false
            var meter: TtsIntegratedLoudness? = null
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
                    if (meter == null) meter = TtsIntegratedLoudness(rate, channels)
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
                    if (eos) return meter?.integratedLufs()
                }
            }
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun consume(buffer: ByteBuffer, encoding: Int, meter: TtsIntegratedLoudness): Boolean {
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
