package io.legado.app.help.video

import android.annotation.SuppressLint
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import io.legado.features.adskip.AdAudioSignature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@SuppressLint("UnsafeOptInUsageError")
internal class AdPcmTap(
    private val generation: () -> Long,
    private val onBlock: (Block) -> Unit,
) {
    data class Block(val generation: Long, val epoch: Long, val startUs: Long, val samples: DoubleArray, val size: Int)

    private var sampleRate = 0
    private var channels = 0
    private var raw16 = false
    private var offsetUs = 0L
    private var lastBuffer: ByteBuffer? = null
    private var lastBufferUs = C.TIME_UNSET
    private var nextSampleUs = C.TIME_UNSET
    private var currentGeneration = 0L
    private var epoch = 0L
    private var sum = 0
    private var count = 0

    fun wrap(output: AudioSink, forcePcm: Boolean = false): AudioSink = object : ForwardingAudioSink(output) {
        override fun supportsFormat(format: Format): Boolean =
            (!forcePcm || format.sampleMimeType == MimeTypes.AUDIO_RAW) && super.supportsFormat(format)

        override fun getFormatSupport(format: Format): Int =
            if (forcePcm && format.sampleMimeType != MimeTypes.AUDIO_RAW) AudioSink.SINK_FORMAT_UNSUPPORTED
            else super.getFormatSupport(format)

        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
            val format = audioSinkConfig.format
            sampleRate = format.sampleRate
            channels = format.channelCount
            raw16 = format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding == C.ENCODING_PCM_16BIT
            resetProbe()
            super.configure(audioSinkConfig)
        }

        override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
            if (offsetUs != outputStreamOffsetUs) resetProbe()
            offsetUs = outputStreamOffsetUs
            super.setOutputStreamOffsetUs(outputStreamOffsetUs)
        }

        override fun flush() {
            resetProbe()
            super.flush()
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val active = generation()
            val retry = lastBuffer === buffer && lastBufferUs == presentationTimeUs
            if (active != currentGeneration) {
                currentGeneration = active
                resetProbe()
            }
            lastBuffer = buffer
            lastBufferUs = presentationTimeUs
            if (!retry && raw16 && active != 0L && sampleRate >= 4_000 && channels in 1..32 && buffer.hasRemaining() &&
                presentationTimeUs != C.TIME_UNSET) {
                readPcm(buffer, presentationTimeUs - offsetUs, maxSecondsDenominator = if (forcePcm) 1 else 4)
            }
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount).also { consumed ->
                if (consumed) lastBuffer = null
            }
        }
    }

    private fun resetProbe() {
        lastBuffer = null
        lastBufferUs = C.TIME_UNSET
        nextSampleUs = C.TIME_UNSET
        sum = 0
        count = 0
        epoch++
    }

    private fun readPcm(source: ByteBuffer, positionUs: Long, maxSecondsDenominator: Int) {
        val stride = channels * 2
        val frames = source.remaining() / stride
        // Do not copy or walk an unexpectedly large decoder buffer on the renderer thread.
        if (frames == 0 || frames > sampleRate / maxSecondsDenominator) return
        if (nextSampleUs == C.TIME_UNSET || abs(positionUs - nextSampleUs) > 5_000) {
            nextSampleUs = (positionUs + 249) / 250 * 250
            sum = 0
            count = 0
            epoch++
        }
        val buffer = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val samples = DoubleArray((frames * 4_000L / sampleRate).toInt() + 2)
        var size = 0
        var startUs = 0L
        fun nextFrame(): Long = ((nextSampleUs - positionUs) * sampleRate + 999_999) / 1_000_000
        var boundary = nextFrame()
        for (frame in 0 until frames) {
            if (frame >= boundary) {
                if (count > 0 && size < samples.size) {
                    if (size == 0) startUs = nextSampleUs - 250
                    samples[size++] = sum / (count * 32768.0)
                }
                nextSampleUs += 250
                boundary = nextFrame()
                sum = 0
                count = 0
            }
            repeat(channels) { sum += buffer.short }
            count += channels
        }
        if (size != 0) onBlock(Block(currentGeneration, epoch, startUs, samples, size))
    }

    class Fingerprinter {
        private val signature = AdAudioSignature()
        private var epoch = Long.MIN_VALUE
        private var generation = 0L

        fun read(block: Block, emit: (Long, Int) -> Unit) {
            if (block.epoch != epoch || block.generation != generation) {
                signature.reset()
                epoch = block.epoch
                generation = block.generation
            }
            repeat(block.size) { signature.add(block.startUs + it * 250, block.samples[it], emit) }
        }
    }
}

internal class PlaybackAdAudio {
    @Volatile private var generation = 0L
    private var sequence = 0L
    private val blocks = Channel<AdPcmTap.Block>(capacity = 8)
    private val samples = LinkedHashMap<Long, Int>()
    private var version = 0L
    private val worker by lazy {
        CoroutineScope(Dispatchers.Default).launch {
            val reader = AdPcmTap.Fingerprinter()
            for (block in blocks) {
                if (block.generation != generation) continue
                reader.read(block) { at, bits ->
                    synchronized(samples) {
                        if (block.generation == generation) {
                            samples.remove(at)
                            samples[at] = bits
                            if (samples.size > 2_400) samples.remove(samples.keys.first())
                            version++
                        }
                    }
                }
            }
        }
    }
    val tap = AdPcmTap({ generation }) { blocks.trySend(it) }

    fun enable(enabled: Boolean, reset: Boolean = false) {
        if ((generation != 0L) == enabled && !reset) return
        synchronized(samples) {
            generation = if (enabled) ++sequence else 0L
            samples.clear()
            version++
        }
        if (enabled) worker.start()
    }

    fun snapshot(afterVersion: Long = -1): Pair<Long, Map<Long, Int>>? = synchronized(samples) {
        if (version == afterVersion) null else version to samples.toMap()
    }

    fun close() {
        enable(false)
        blocks.cancel()
    }
}
